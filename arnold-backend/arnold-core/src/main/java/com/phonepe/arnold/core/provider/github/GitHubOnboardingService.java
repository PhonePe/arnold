/*
 * Copyright (c) 2026 Original Author(s), PhonePe Limited
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.phonepe.arnold.core.provider.github;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.config.GitLabSyncConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.model.vcs.VersionControlCredential;
import com.phonepe.arnold.core.services.RepositorySyncProvider;
import com.phonepe.arnold.core.sync.RepositoryChangeRequestImporter;
import io.dropwizard.lifecycle.ExecutorServiceManager;
import io.dropwizard.setup.Environment;
import io.dropwizard.util.Duration;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Singleton
public class GitHubOnboardingService {
    private static final int MAX_ATTEMPTS = 3;
    private static final List<String> ROLES = List.of("reviewed-by", "author", "assignee", "review-requested");
    private final GitHubIntegration integration;
    private final RepositoryChangeRequestImporter importer;
    private final long historyWindowMs;
    private final ScheduledExecutorService executor;
    long retryDelayMs = TimeUnit.MINUTES.toMillis(1);

    @Inject
    public GitHubOnboardingService(final Environment environment, final GitHubIntegration integration,
                                   final RepositoryChangeRequestImporter importer, final ArnoldCoreConfiguration configuration) {
        this(integration, importer, configuration, managedExecutor(environment));
    }

    GitHubOnboardingService(final GitHubIntegration integration, final RepositoryChangeRequestImporter importer,
                            final ArnoldCoreConfiguration configuration, final ScheduledExecutorService executor) {
        this.integration = integration;
        this.importer = importer;
        final var history = configuration.getGitlabSyncConfiguration();
        this.historyWindowMs = history == null ? GitLabSyncConfiguration.DEFAULT_HISTORY_WINDOW_MS : history.historyWindowMs();
        this.executor = executor;
    }

    void schedule(final String userId) {
        final var progress = new ImportProgress(Instant.now().minusMillis(historyWindowMs));
        submit(userId, 1, progress, 0);
    }

    private static ScheduledExecutorService managedExecutor(final Environment environment) {
        final var executor = new ScheduledThreadPoolExecutor(2, new ThreadFactoryBuilder()
                .setNameFormat("arnold-github-onboarding-%d").setDaemon(true).build());
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        environment.lifecycle().manage(new ExecutorServiceManager(executor, Duration.seconds(5), "github-onboarding"));
        return executor;
    }

    private void submit(final String userId, final int attempt, final ImportProgress progress, final long delay) {
        try {
            executor.schedule(() -> runImport(userId, attempt, progress), delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException failure) {
            log.debug("GitHub onboarding executor is shutting down; skipping import for {}", userId, failure);
        }
    }

    private void runImport(final String userId, final int attempt, final ImportProgress progress) {
        try {
            integration.withUserToken(userId, credential -> {
                importChanges(credential, progress);
                return null;
            });
        } catch (ArnoldError failure) {
            if (!RepositorySyncProvider.rateLimited(failure) || attempt >= MAX_ATTEMPTS) {
                log.warn("GitHub onboarding import did not complete for {}", userId, failure);
                return;
            }
            final long backoff = retryDelayMs << (attempt - 1);
            final var retryAt = failure.getContext().get(GitHubClient.RETRY_AT_MILLIS);
            final long delay = retryAt instanceof Number time
                    ? Math.max(backoff, time.longValue() - System.currentTimeMillis()) : backoff;
            log.info("GitHub onboarding import for {} rate limited; retrying in {} ms", userId, delay);
            submit(userId, attempt + 1, progress, delay);
        } catch (RuntimeException failure) {
            log.warn("GitHub onboarding import did not complete for {}", userId, failure);
        }
    }

    void importChanges(final VersionControlCredential credential, final Instant since) {
        importChanges(credential, new ImportProgress(since));
    }

    private void importChanges(final VersionControlCredential credential, final ImportProgress progress) {
        final var token = credential.accessToken();
        final var providerUserId = Long.valueOf(credential.providerUserId());
        final var affected = new HashSet<String>();
        final var client = integration.client();
        try {
            // Search submitted reviews first: their association isn't necessarily present in the hydrated PR.
            while (progress.slice < ROLES.size() * progress.states.size()) {
                final var role = ROLES.get(progress.slice / progress.states.size());
                if (progress.urls.isEmpty()) {
                    progress.urls.addAll(client.searchUserPullRequests(
                            role, progress.states.get(progress.slice % progress.states.size()), token));
                }
                while (!progress.urls.isEmpty()) {
                    final var url = progress.urls.getFirst();
                    if (!progress.seenUrls.contains(url)) {
                        importPullRequest(client, token, providerUserId, role.equals("reviewed-by"), url, progress, affected);
                        progress.seenUrls.add(url);
                    }
                    progress.urls.removeFirst();
                }
                progress.slice++;
            }
        } finally {
            importer.reconcileQueues(affected);
        }
    }

    private void importPullRequest(final GitHubClient client, final String token, final Long providerUserId,
                                   final boolean reviewed, final String url, final ImportProgress progress,
                                   final HashSet<String> affected) {
        try {
            final var record = GitHubWebhookService.toRecord(client.resolvePullRequest(url, token));
            if ((!record.isOpen() && record.providerUpdatedAt() < progress.since.toEpochMilli())
                    || (!reviewed && !providerUserId.equals(record.authorId())
                        && !record.assigneeIds().contains(providerUserId)
                        && !record.reviewerIds().contains(providerUserId))) {
                return;
            }
            // User-token searches can surface public repositories outside the installation.
            if (!progress.importedIds.contains(record.id())
                    && progress.installations.computeIfAbsent(record.repositoryPath(), this::installed)) {
                importer.upsert(record, affected, reviewed ? providerUserId : null);
                progress.importedIds.add(record.id());
            }
        } catch (ArnoldError failure) {
            if (!inaccessible(failure)) {
                throw failure;
            }
        }
    }

    private static final class ImportProgress {
        private final Instant since;
        private final List<String> states;
        private final ArrayDeque<String> urls = new ArrayDeque<>();
        private final HashSet<String> seenUrls = new HashSet<>();
        private final HashSet<String> importedIds = new HashSet<>();
        private final HashMap<String, Boolean> installations = new HashMap<>();
        private int slice;

        private ImportProgress(final Instant since) {
            this.since = since;
            this.states = List.of("is:open", "is:closed updated:>=" + since.truncatedTo(ChronoUnit.SECONDS));
        }
    }

    private boolean installed(final String path) {
        try {
            return integration.installedOn(path);
        } catch (ArnoldError failure) {
            if (inaccessible(failure)) {
                return false;
            }
            throw failure;
        }
    }

    private static boolean inaccessible(final ArnoldError failure) {
        return RepositorySyncProvider.notFound(failure) || (!RepositorySyncProvider.rateLimited(failure)
                && failure.getContext() != null && Integer.valueOf(403).equals(failure.getContext().get("httpStatus")));
    }
}
