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

package com.phonepe.arnold.core.services.impl;

import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.ForgeProject;
import com.phonepe.arnold.core.services.RepositorySyncProvider;
import com.phonepe.arnold.core.storage.aerospike.AerospikeForgeGroupStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeForgeProjectStore;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

@Slf4j
@Singleton
public class ForgeCatalogService {
    private static final long DAY = Duration.ofDays(1).toMillis();
    private final AerospikeForgeProjectStore projects;
    private final AerospikeForgeGroupStore groups;
    private final Provider<ForgeProjectResolver> resolver;

    @Inject
    public ForgeCatalogService(AerospikeForgeProjectStore projects, AerospikeForgeGroupStore groups,
                               Provider<ForgeProjectResolver> resolver) {
        this.projects = projects;
        this.groups = groups;
        this.resolver = resolver;
    }

    public void observe(ChangeRequestRecord change) {
        observeWithUsers(change, change.catalogUserIds());
    }

    public void observeWithUsers(ChangeRequestRecord change, List<String> observedUserIds) {
        final var seed = ForgeProject.observed(change, observedUserIds);
        for (int attempt = 0; attempt < 8; attempt++) {
            final var current = projects.getWithVersion(seed.id());
            if (current.isEmpty()) {
                try {
                    projects.create(seed);
                    return;
                } catch (RuntimeException race) {
                    if (projects.get(seed.id()).isEmpty()) {
                        throw race;
                    }
                    continue;
                }
            }
            final var stored = current.get().value();
            final var next = stored.refresh(change, System.currentTimeMillis() - DAY, observedUserIds);
            if (stored == next) {
                return;
            }
            try {
                projects.checkAndUpdate(next, current.get().version());
                return;
            } catch (ConcurrentUpdateException conflict) {
                // Another MR can discover the same project concurrently.
            }
        }
        throw new ConcurrentUpdateException("Concurrent catalog observations for " + seed.id());
    }

    public void enrichPending() {
        final long now = System.currentTimeMillis();
        // ponytail: scan the project set until its size warrants a pending-work index.
        final var inventory = projects.list();
        final var pending = inventory.stream().filter(p -> due(p, now))
                .sorted(Comparator.comparingLong(ForgeProject::retryAt)).limit(50).toList();
        if (!pending.isEmpty()) {
            long resolved = inventory.stream().filter(p -> p.status() == ForgeProject.Status.RESOLVED).count();
            long inaccessible = inventory.stream().filter(p -> p.status() == ForgeProject.Status.INACCESSIBLE).count();
            log.info("Forge catalog: {} projects, {} resolved, {} pending, {} inaccessible",
                    inventory.size(), resolved, inventory.size() - resolved - inaccessible, inaccessible);
        }
        for (final var candidate : pending) {
            final var current = projects.getWithVersion(candidate.id());
            if (current.isEmpty() || !due(current.get().value(), now)) {
                continue;
            }
            final var project = current.get().value();
            ForgeProject next;
            boolean limited = false;
            try {
                final var details = resolver.get().resolveWithUsers(project.provider(), project.externalId(),
                        project.lookupPath(), project.observedUserIds());
                details.groups().forEach(groups::create);
                next = project.resolved(details, now);
            } catch (RuntimeException failure) {
                boolean inaccessible = failure instanceof ForgeProjectResolver.Inaccessible;
                if (failure instanceof ArnoldError error) {
                    limited = RepositorySyncProvider.rateLimited(error);
                    final var status = error.getContext().get("httpStatus");
                    inaccessible = !limited && (RepositorySyncProvider.notFound(error)
                            || status != null && Set.of(401, 403).contains(status));
                }
                long delay = inaccessible ? DAY : Math.min(DAY, 60_000L << project.failures());
                next = project.retry(inaccessible, now + delay);
                log.warn("Forge catalog lookup for {} deferred ({}), next attempt after {}",
                        project.id(), next.status(), next.retryAt(), failure);
            }
            try {
                projects.checkAndUpdate(next, current.get().version());
            } catch (ConcurrentUpdateException conflict) {
                // A concurrent observation remains eligible for the next worker pass.
            }
            if (limited) {
                break;
            }
        }
    }

    private static boolean due(ForgeProject project, long now) {
        return project.status() != ForgeProject.Status.RESOLVED && project.retryAt() <= now;
    }
}
