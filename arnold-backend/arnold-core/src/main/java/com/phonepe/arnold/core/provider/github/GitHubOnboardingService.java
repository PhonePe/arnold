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

import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.config.GitLabSyncConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.guice.bindings.BindingNames;
import com.phonepe.arnold.core.model.vcs.VersionControlCredential;
import com.phonepe.arnold.core.services.RepositorySyncProvider;
import com.phonepe.arnold.core.sync.RepositoryChangeRequestImporter;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

@Slf4j
@Singleton
public class GitHubOnboardingService {
    private static final int MAX_ATTEMPTS = 3;
    private final GitHubIntegration integration;
    private final RepositoryChangeRequestImporter importer;
    private final long historyWindowMs;
    private final ExecutorService executor;
    long retryDelayMs = TimeUnit.MINUTES.toMillis(1);

    @Inject
    public GitHubOnboardingService(final GitHubIntegration integration, final RepositoryChangeRequestImporter importer,
                                   final ArnoldCoreConfiguration configuration,
                                   final @Named(BindingNames.ASYNC_TASK_EXECUTOR) ExecutorService executor) {
        this.integration = integration;
        this.importer = importer;
        final var history = configuration.getGitlabSyncConfiguration();
        this.historyWindowMs = history == null ? GitLabSyncConfiguration.DEFAULT_HISTORY_WINDOW_MS : history.historyWindowMs();
        this.executor = executor;
    }

    void schedule(final String userId) {
        schedule(userId, 1);
    }

    private void schedule(final String userId, final int attempt) {
        executor.execute(() -> {
            try {
                integration.withUserToken(userId, credential -> {
                    importChanges(credential, Instant.now().minusMillis(historyWindowMs));
                    return null;
                });
            } catch (ArnoldError failure) {
                if (!RepositorySyncProvider.rateLimited(failure) || attempt >= MAX_ATTEMPTS) {
                    log.warn("GitHub onboarding import did not complete for {}", userId, failure);
                    return;
                }
                // Re-running is safe: upserts skip changes that are already current.
                final long delay = retryDelayMs << (attempt - 1);
                log.info("GitHub onboarding import for {} rate limited; retrying in {} ms", userId, delay);
                CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS, executor)
                        .execute(() -> schedule(userId, attempt + 1));
            } catch (RuntimeException failure) {
                log.warn("GitHub onboarding import did not complete for {}", userId, failure);
            }
        });
    }

    void importChanges(final VersionControlCredential credential, final Instant since) {
        final var token = credential.accessToken();
        final var providerUserId = Long.valueOf(credential.providerUserId());
        final var seenUrls = new HashSet<String>();
        final var importedIds = new HashSet<String>();
        final var installations = new HashMap<String, Boolean>();
        final var affected = new HashSet<String>();
        final var client = integration.client();
        try {
            // Search submitted reviews first: their association isn't necessarily present in the hydrated PR.
            for (final var role : List.of("reviewed-by", "author", "assignee", "review-requested")) {
                for (final var state : List.of("is:open", "is:closed updated:>=" + since.truncatedTo(ChronoUnit.SECONDS))) {
                    for (final var url : client.searchUserPullRequests(role, state, token)) {
                        if (!seenUrls.add(url)) {
                            continue;
                        }
                        try {
                            final var record = GitHubWebhookService.toRecord(client.resolvePullRequest(url, token));
                            final var reviewed = role.equals("reviewed-by");
                            if ((!record.isOpen() && record.providerUpdatedAt() < since.toEpochMilli())
                                    || (!reviewed && !providerUserId.equals(record.authorId())
                                        && !record.assigneeIds().contains(providerUserId)
                                        && !record.reviewerIds().contains(providerUserId))) {
                                continue;
                            }
                            // User-token searches can surface public repositories outside the installation.
                            if (installations.computeIfAbsent(record.repositoryPath(), this::installed)
                                    && importedIds.add(record.id())) {
                                importer.upsert(record, affected, reviewed ? providerUserId : null);
                            }
                        } catch (ArnoldError failure) {
                            if (!inaccessible(failure)) {
                                throw failure;
                            }
                        }
                    }
                }
            }
        } finally {
            importer.reconcileQueues(affected);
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
