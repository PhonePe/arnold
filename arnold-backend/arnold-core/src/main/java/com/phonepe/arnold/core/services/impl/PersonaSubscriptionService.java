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
import com.phonepe.arnold.core.config.PersonaSubscriptionConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.persona.PersonaSubscription;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.ForgeGroup;
import com.phonepe.arnold.core.model.vcs.ForgeProject;
import com.phonepe.arnold.core.services.LeaderElectionService;
import com.phonepe.arnold.core.storage.aerospike.AerospikeForgeGroupStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeForgeProjectStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikePersonaStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikePersonaSubscriptionStore;
import com.phonepe.arnold.models.persona.PersonaStatus;
import com.phonepe.arnold.models.persona.SharedSubscriptions;
import com.phonepe.arnold.models.persona.SubscriptionTarget;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.*;
import java.util.stream.Stream;

@Slf4j
@Singleton
@AllArgsConstructor(onConstructor_ = @Inject)
public class PersonaSubscriptionService {
    private static final String PERSONAL = "personal:";
    private final AerospikePersonaSubscriptionStore memberships;
    private final AerospikePersonaStore personas;
    private final AerospikeForgeGroupStore groups;
    private final AerospikeForgeProjectStore projects;
    private final ForgeCatalogService catalog;
    private final LeaderElectionService locks;
    private final PersonaSubscriptionConfiguration limits;

    public List<String> personal(String userId) {
        return ids(PERSONAL + userId);
    }

    public List<String> editPersonal(String actor, String persona, boolean add) {
        return edit(PERSONAL + actor, actor, persona, add, () -> {});
    }

    public Map<String, Map<String, List<String>>> sources(String userId, List<ChangeRequestRecord> changes,
                                                         List<String> warnings) {
        final var result = new LinkedHashMap<String, Map<String, List<String>>>();
        final var cache = new HashMap<String, List<String>>();
        final var repoSources = new HashMap<String, Map<String, List<String>>>();
        final var namespaces = new HashMap<String, ForgeGroup>();
        // A group can include an older MR snapshot that still carries the project's pre-transfer path.
        final var newestFirst = Comparator.comparingLong(ChangeRequestRecord::providerUpdatedAt)
                .thenComparingLong(ChangeRequestRecord::lastSyncedAt).reversed();
        for (final var change : changes.stream().sorted(newestFirst).toList()) {
            final var key = ForgeProject.observed(change, userId).id();
            result.put(change.id(), repoSources.computeIfAbsent(key, unused -> {
                final var sources = new LinkedHashMap<String, List<String>>();
                append(sources, cache.computeIfAbsent(PERSONAL + userId, this::ids), "personal");
                final ForgeProject project;
                try {
                    project = catalog.verified(change, userId, namespaces);
                } catch (ArnoldError error) {
                    if (error.getErrorCode() != ArnoldErrorCode.CATALOG_UNAVAILABLE) throw error;
                    warnings.add("Could not verify repository ancestry for " + key
                            + ". Only personal subscriptions and manual picks apply to this repository.");
                    return sources;
                }
                append(sources, cache.computeIfAbsent(key, this::ids), "project: " + project.path());
                for (String ancestor : project.ancestorKeys()) {
                    final var scopeIds = cache.computeIfAbsent(ancestor, this::ids);
                    if (!scopeIds.isEmpty()) {
                        final var group = namespaces.computeIfAbsent(ancestor, this::namespace);
                        append(sources, scopeIds, "namespace: " + group.path());
                    }
                }
                return sources;
            }));
        }
        return result;
    }

    public List<SubscriptionTarget> targets() {
        return Stream.concat(projects.list().stream().map(p -> new SubscriptionTarget(p.id(), p.path(), "project")),
                        groups.list().stream().filter(ForgeGroup::namespace)
                                .map(g -> new SubscriptionTarget(g.id(), g.path(), "namespace")))
                .sorted(Comparator.comparing(SubscriptionTarget::path, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(SubscriptionTarget::key)).toList();
    }

    public SharedSubscriptions shared(String key) {
        final var parents = new LinkedHashMap<String, List<String>>();
        for (final var group : lineage(key)) append(parents, ids(group.id()), "namespace: " + group.path());
        return new SharedSubscriptions(ids(key), parents);
    }

    public SharedSubscriptions editShared(String actor, String key, String persona, boolean add) {
        // Resolve and validate the target before constructing any storage or lock key from user input.
        final var project = projects.get(key);
        final var provider = project.isPresent() ? project.get().provider() : namespace(key).provider();
        final var lock = "persona-subscriptions:" + provider;
        final var holder = UUID.randomUUID().toString();
        final var lease = locks.acquireOrRenew(lock, holder, 120_000L);
        if (!lease.leader()) throw conflict();
        try {
            edit(key, actor, persona, add, () -> {
                if (add) preflight(actor, key, persona, project.isPresent());
                // Discard a slow preflight instead of writing from an expired provider-wide lease.
                if (System.currentTimeMillis() >= lease.leaseUntil() - 10_000) throw conflict();
            });
            return shared(key);
        } finally {
            locks.release(lock, holder);
        }
    }

    private void preflight(String actor, String key, String added, boolean isProject) {
        final var affected = new LinkedHashMap<String, Integer>();
        final var scopeCache = new HashMap<String, List<String>>();
        final var active = new HashMap<String, Boolean>();
        if (isProject) {
            final var project = catalog.verified(key, actor);
            checkProject(project, added, affected, scopeCache, active);
        } else {
            final var chain = catalog.lineage(key);
            check(chain.get(0).path(), chain.stream().map(ForgeGroup::id).toList(), added, affected, scopeCache, active);
            for (final var known : catalog.descendants(key)) {
                final var project = catalog.verified(known.id(), actor);
                if (project.ancestorKeys().contains(key)) checkProject(project, added, affected, scopeCache, active);
            }
        }
        if (!affected.isEmpty()) throw limit(limits.getMaxPerPass(), affected);
    }

    private void checkProject(ForgeProject project, String added, Map<String, Integer> affected,
                              Map<String, List<String>> scopes, Map<String, Boolean> active) {
        final var keys = new ArrayList<>(project.ancestorKeys());
        keys.add(project.id());
        check(project.path(), keys, added, affected, scopes, active);
    }

    private void check(String path, List<String> keys, String added, Map<String, Integer> affected,
                       Map<String, List<String>> scopes, Map<String, Boolean> active) {
        final var distinct = new HashSet<String>();
        distinct.add(added);
        for (String key : keys) {
            for (String id : scopes.computeIfAbsent(key, this::ids)) {
                if (active.computeIfAbsent(id, this::published)) distinct.add(id);
            }
        }
        if (distinct.size() > limits.getMaxPerPass()) affected.put(path, distinct.size());
    }

    private List<ForgeGroup> lineage(String key) {
        final var project = projects.get(key);
        return catalog.lineage(project.isPresent() ? project.get().ownerKey() : namespace(key).parentKey());
    }

    private ForgeGroup namespace(String key) {
        return groups.get(key).filter(ForgeGroup::namespace)
                .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
    }

    public Map<String, Long> counts(String persona) {
        final var counts = new LinkedHashMap<>(Map.of("personal", 0L, "project", 0L, "namespace", 0L));
        for (final var membership : memberships.getByRefId(persona)) {
            final var key = membership.id();
            final var kind = key.startsWith(PERSONAL) ? "personal"
                    : key.indexOf(':') == key.lastIndexOf(':') ? "project" : "namespace";
            counts.merge(kind, 1L, Long::sum);
        }
        return counts;
    }

    public void removeDeleted(String persona, String actor) {
        for (final var membership : memberships.getByRefId(persona)) {
            edit(membership.id(), actor, persona, false, () -> {});
        }
    }

    private List<String> edit(String key, String actor, String persona, boolean add, Runnable preflight) {
        for (int attempt = 0; attempt < 8; attempt++) {
            final var current = memberships.getWithVersion(key);
            final var ids = current.map(v -> v.value().personaIds()).orElse(List.of());
            if (ids.contains(persona) == add) return ids;
            // The latest audit entry lives atomically on the scope; archive it before a subsequent edit replaces it.
            if (!key.startsWith(PERSONAL)) current.ifPresent(v -> memberships.archiveEdit(v.value()));
            final var next = new ArrayList<>(ids);
            if (add) {
                if (!published(persona)) {
                    throw ArnoldError.raise(ArnoldErrorCode.INVALID_PERSONA)
                            .context(Map.of("reason", "Only published personas can be subscribed")).build();
                }
                if (ids.size() >= limits.getMaxPerScope()) {
                    throw limit(limits.getMaxPerScope(), Map.of(key.startsWith(PERSONAL) ? "personal" : key,
                            ids.size() + 1));
                }
                next.add(persona);
            } else {
                next.remove(persona);
            }
            preflight.run();
            final var record = new PersonaSubscription(key, List.copyOf(next), actor, System.currentTimeMillis(),
                    current.map(v -> v.value().version() + 1).orElse(1L), persona, add);
            try {
                if (current.isPresent()) memberships.checkAndUpdate(record, current.get().version());
                else memberships.create(record);
            } catch (ConcurrentUpdateException race) {
                continue;
            } catch (RuntimeException possibleCreateRace) {
                if (current.isEmpty() && memberships.get(key).isPresent()) continue;
                throw possibleCreateRace;
            }
            if (!key.startsWith(PERSONAL)) {
                try {
                    memberships.archiveEdit(record);
                } catch (RuntimeException error) {
                    log.warn("Audit archive deferred for scope={} version={}", key, record.version(), error);
                }
                log.info("audit=persona_subscription action={} scope={} persona={} actor={} time={} version={}",
                        add ? "add" : "remove", key, persona, actor, record.updatedAt(), record.version());
            }
            return record.personaIds();
        }
        throw conflict();
    }

    private List<String> ids(String key) {
        return memberships.get(key).map(PersonaSubscription::personaIds).orElse(List.of());
    }

    private boolean published(String id) {
        return personas.get(id).filter(p -> p.status() == PersonaStatus.PUBLISHED).isPresent();
    }

    private static void append(Map<String, List<String>> sources, List<String> ids, String label) {
        ids.forEach(id -> sources.computeIfAbsent(id, unused -> new ArrayList<>()).add(label));
    }

    private static ArnoldError conflict() {
        return ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }

    private static ArnoldError limit(int limit, Map<String, Integer> affected) {
        return ArnoldError.raise(ArnoldErrorCode.SUBSCRIPTION_LIMIT)
                .details(Map.of("limit", limit, "affected", affected)).build();
    }
}
