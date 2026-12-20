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
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.ForgeGroup;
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
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Singleton
public class ForgeCatalogService {
    private static final long DAY = Duration.ofDays(1).toMillis();
    private final AerospikeForgeProjectStore projects;
    private final AerospikeForgeGroupStore groups;
    private final Provider<ForgeProjectResolver> resolver;
    private volatile boolean legacyIndexed;

    @Inject
    public ForgeCatalogService(AerospikeForgeProjectStore projects, AerospikeForgeGroupStore groups,
                               Provider<ForgeProjectResolver> resolver) {
        this.projects = projects;
        this.groups = groups;
        this.resolver = resolver;
    }

    public void observe(ChangeRequestRecord change) {
        observe(change, null);
    }

    public ForgeProject verified(ChangeRequestRecord change, String userId) {
        observe(change, userId);
        return verified(ForgeProject.observed(change, userId).id(), userId);
    }

    public ForgeProject verified(String key, String userId) {
        for (int attempt = 0; attempt < 8; attempt++) {
            final var current = projects.getWithVersion(key)
                    .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
            final var project = current.value();
            final long now = System.currentTimeMillis();
            ForgeProject next = null;
            if (project.status() == ForgeProject.Status.RESOLVED && project.resolvedAt() > now - DAY) {
                // A sibling's reconciliation can discover a group transfer before this project is due.
                try {
                    final var chain = lineage(project.ownerKey()).stream().map(ForgeGroup::id).toList();
                    if (chain.equals(project.ancestorKeys())) return project;
                    next = project.withAncestors(chain);
                } catch (ArnoldError missingParent) {
                    if (missingParent.getErrorCode() != ArnoldErrorCode.CATALOG_UNAVAILABLE) throw missingParent;
                }
            }
            try {
                if (next == null) next = resolve(project, userId, now);
            } catch (RuntimeException unavailable) {
                log.warn("Cannot verify catalog project {}", key, unavailable);
                throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
            }
            try {
                projects.checkAndUpdate(next, current.version());
                return next;
            } catch (ConcurrentUpdateException conflict) {
                // A concurrent observation may already identify a move.
            }
        }
        throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }

    public List<ForgeGroup> lineage(String first) {
        final var chain = new ArrayList<ForgeGroup>();
        final var seen = new HashSet<String>();
        for (var key = first; key != null;) {
            if (!seen.add(key)) throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
            final var group = groups.get(key).filter(ForgeGroup::namespace)
                    .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build());
            chain.add(group);
            key = group.parentKey();
        }
        return chain;
    }

    public List<ForgeProject> descendants(String namespace) {
        if (!legacyIndexed) indexLegacyProjects();
        if (!namespace.startsWith("gitlab:")) return projects.getByRefId(namespace);
        // A moved subgroup can have members whose project-side ancestor index still points at its former parent.
        final var children = groups.list().stream().filter(g -> g.namespace() && g.parentKey() != null)
                .collect(Collectors.groupingBy(ForgeGroup::parentKey));
        final var pending = new ArrayDeque<>(List.of(namespace));
        final var visited = new HashSet<String>();
        final var found = new LinkedHashMap<String, ForgeProject>();
        while (!pending.isEmpty()) {
            final var key = pending.remove();
            if (!visited.add(key)) throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
            for (final var project : projects.getByRefId(key)) found.put(project.id(), project);
            children.getOrDefault(key, List.of()).forEach(child -> pending.add(child.id()));
        }
        return List.copyOf(found.values());
    }

    // Catalogs written before subscriptions had owner links, but no ancestor index.
    private synchronized void indexLegacyProjects() {
        if (legacyIndexed) return;
        for (final var candidate : projects.list()) {
            if (candidate.ancestorKeys() != null) continue;
            for (;;) {
                final var current = projects.getWithVersion(candidate.id());
                if (current.isEmpty() || current.get().value().ancestorKeys() != null) break;
                final var project = current.get().value();
                final List<String> ancestors;
                try {
                    ancestors = lineage(project.ownerKey()).stream().map(ForgeGroup::id).toList();
                } catch (ArnoldError broken) {
                    // verified() repairs this project the next time it is reviewed; don't block the rest of the backfill.
                    log.warn("Skipping ancestor backfill for catalog project {}", project.id(), broken);
                    break;
                }
                try {
                    projects.checkAndUpdate(project.withAncestors(ancestors), current.get().version());
                    break;
                } catch (ConcurrentUpdateException conflict) {
                    // Retry against the latest owner.
                }
            }
        }
        legacyIndexed = true;
    }

    private ForgeProject resolve(ForgeProject project, String userId, long now) {
        final var details = resolver.get().resolve(project.provider(), project.externalId(), project.lookupPath(),
                userId == null ? project.observedUserId() : userId);
        details.groups().forEach(groups::create);
        return project.resolved(details, now);
    }

    public void observe(ChangeRequestRecord change, String observedUserId) {
        final var seed = ForgeProject.observed(change, observedUserId);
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
            final var next = stored.refresh(change, System.currentTimeMillis() - DAY, observedUserId);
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
                next = resolve(project, project.observedUserId(), now);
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
