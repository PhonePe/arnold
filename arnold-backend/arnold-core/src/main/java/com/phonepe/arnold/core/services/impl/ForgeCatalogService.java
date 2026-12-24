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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.ForgeGroup;
import com.phonepe.arnold.core.model.vcs.ForgeProject;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Singleton
public class ForgeCatalogService {
    private static final long DAY = Duration.ofDays(1).toMillis();
    private final AerospikeForgeProjectStore projects;
    private final AerospikeForgeGroupStore groups;
    private final Provider<ForgeProjectResolver> resolver;
    private final Cache<VerificationKey, Boolean> verificationFailures = CacheBuilder.newBuilder()
            .maximumSize(4096).expireAfterWrite(Duration.ofMinutes(1)).build();

    private record VerificationKey(String project, String user, String path, long observation) { }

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

    public ForgeProject verified(ChangeRequestRecord change, String userId, Map<String, ForgeGroup> namespaces) {
        observeWithUsers(change, change.provider() == VersionControlProviderType.GITLAB && userId != null
                ? List.of(userId) : change.catalogUserIds());
        return verified(ForgeProject.key(change), userId, namespaces);
    }

    public ForgeProject verified(String key, String userId) {
        return verified(key, userId, new HashMap<>());
    }

    ForgeProject verified(String key, String userId, Map<String, ForgeGroup> namespaces) {
        for (int attempt = 0; attempt < 8; attempt++) {
            final var current = projects.getWithVersion(key)
                    .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
            final var project = current.value();
            final long now = System.currentTimeMillis();
            ForgeProject next = null;
            if (project.status() == ForgeProject.Status.RESOLVED && project.resolvedAt() > now - DAY) {
                // A sibling's reconciliation can discover a group transfer before this project is due.
                try {
                    final var chain = lineage(project.ownerKey(), namespaces).stream().map(ForgeGroup::id).toList();
                    if (chain.equals(project.ancestorKeys())) return project;
                    next = project.withAncestors(chain);
                } catch (ArnoldError missingParent) {
                    if (missingParent.getErrorCode() != ArnoldErrorCode.CATALOG_UNAVAILABLE) throw missingParent;
                }
            }
            if (next == null) {
                final var github = project.provider() == VersionControlProviderType.GITHUB;
                final var failureKey = new VerificationKey(key, github ? null : userId, project.lookupPath(), project.observedAt());
                if ((project.status() != ForgeProject.Status.RESOLVED && project.retryAt() > now
                        && (github || userId == null || project.observedUserIds().contains(userId)))
                        || verificationFailures.getIfPresent(failureKey) != null) {
                    throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
                }
                try {
                    final var details = resolver.get().resolveAncestry(project.provider(), project.externalId(),
                            project.lookupPath(), userId == null ? project.observedUserIds() : List.of(userId));
                    details.groups().forEach(group -> {
                        groups.create(group);
                        if (group.namespace()) namespaces.put(group.id(), group);
                    });
                    next = project.resolved(details, now);
                } catch (RuntimeException unavailable) {
                    verificationFailures.put(failureKey, true);
                    log.warn("Cannot verify catalog project {}", key, unavailable);
                    throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
                }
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
        return lineage(first, new HashMap<>());
    }

    private List<ForgeGroup> lineage(String first, Map<String, ForgeGroup> namespaces) {
        final var chain = new ArrayList<ForgeGroup>();
        final var seen = new HashSet<String>();
        for (var key = first; key != null;) {
            if (!seen.add(key)) throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
            final var group = namespaces.computeIfAbsent(key, id -> groups.get(id).filter(ForgeGroup::namespace)
                    .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build()));
            chain.add(group);
            key = group.parentKey();
        }
        return chain;
    }

    public List<ForgeProject> descendants(String namespace) {
        final var gitlab = namespace.startsWith("gitlab:");
        final var children = (gitlab ? groups.legacyGroups() : List.<ForgeGroup>of()).stream()
                .filter(g -> g.namespace() && g.parentKey() != null)
                .collect(Collectors.groupingBy(ForgeGroup::parentKey));
        final var pending = new ArrayDeque<>(List.of(namespace));
        final var visited = new HashSet<String>();
        final var found = new LinkedHashMap<String, ForgeProject>();
        while (!pending.isEmpty()) {
            final var key = pending.remove();
            if (!visited.add(key)) throw ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build();
            for (final var project : projects.getByRefId(key)) {
                if (key.equals(project.ownerKey())) found.put(project.id(), project);
            }
            if (gitlab) java.util.stream.Stream.concat(groups.getByRefId(key).stream(),
                    children.getOrDefault(key, List.of()).stream()).filter(g -> key.equals(g.parentKey()))
                    .map(ForgeGroup::id).distinct().forEach(pending::add);
        }
        for (final var project : projects.legacyProjects()) {
            if (project.ownerKey() != null && (visited.contains(project.ownerKey())
                    || mightDescend(project, namespace))) found.put(project.id(), project);
        }
        return List.copyOf(found.values());
    }

    private boolean mightDescend(ForgeProject project, String namespace) {
        if (!namespace.startsWith(project.provider().name().toLowerCase(java.util.Locale.ROOT) + ":")) return false;
        try {
            return lineage(project.ownerKey()).stream().anyMatch(group -> namespace.equals(group.id()));
        } catch (ArnoldError broken) {
            if (broken.getErrorCode() != ArnoldErrorCode.CATALOG_UNAVAILABLE) throw broken;
            return true;
        }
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
                final var resolved = project.resolved(details, now);
                next = resolved.teamsComplete() ? resolved : resolved.withTeamRetry(now + DAY);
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
        return (project.status() != ForgeProject.Status.RESOLVED || !project.teamsComplete()) && project.retryAt() <= now;
    }
}
