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

import com.livetheoogway.crudstore.core.Versioned;
import com.phonepe.arnold.core.config.PersonaSubscriptionConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.persona.PersonaRecord;
import com.phonepe.arnold.core.model.persona.PersonaSubscription;
import com.phonepe.arnold.core.model.vcs.*;
import com.phonepe.arnold.core.services.LeaderElectionService;
import com.phonepe.arnold.core.storage.aerospike.*;
import com.phonepe.arnold.models.persona.PersonaStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITLAB;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PersonaSubscriptionServiceTest {
    private final AerospikePersonaSubscriptionStore store = mock(AerospikePersonaSubscriptionStore.class);
    private final AerospikePersonaStore personas = mock(AerospikePersonaStore.class);
    private final ForgeCatalogService catalog = mock(ForgeCatalogService.class);
    private final AerospikeForgeProjectStore projects = mock(AerospikeForgeProjectStore.class);
    private final AerospikeForgeGroupStore groups = mock(AerospikeForgeGroupStore.class);
    private final LeaderElectionService locks = mock(LeaderElectionService.class);
    private final PersonaSubscriptionConfiguration limits = new PersonaSubscriptionConfiguration();
    private final PersonaSubscriptionService service = new PersonaSubscriptionService(store, personas, groups,
            projects, catalog, locks, limits);
    private final Map<String, PersonaSubscription> saved = new ConcurrentHashMap<>();
    private final Map<String, PersonaSubscription> audit = new ConcurrentHashMap<>();
    private final ForgeGroup root = group("root", null);
    private final ForgeGroup child = group("child", root.id());
    private final ChangeRequestRecord change = new ChangeRequestRecord("change", GITLAB, "17", "77", 1, "repo",
            "title", "", "", "branch", "main", "sha", "open", "", false, 1L, List.of(), List.of(), List.of(), 1, 1);
    private final ForgeProject project = ForgeProject.observed(change, List.of()).resolved(new CatalogDetails("repo",
            false, child.id(), List.of(child, root), List.of(), true), System.currentTimeMillis());

    @BeforeEach
    void setup() {
        when(store.get(anyString())).thenAnswer(c -> Optional.ofNullable(saved.get(c.<String>getArgument(0))));
        when(store.getWithVersion(anyString())).thenAnswer(c -> Optional.ofNullable(saved.get(c.<String>getArgument(0)))
                .map(p -> Versioned.of(p, p.version())));
        doAnswer(c -> save(c.getArgument(0))).when(store).create(any());
        doAnswer(c -> save(c.getArgument(0))).when(store).checkAndUpdate(any(), anyLong());
        doAnswer(c -> {
            PersonaSubscription p = c.getArgument(0);
            audit.put(p.id() + ":" + p.version(), p);
            return null;
        }).when(store).archiveEdit(any());
        when(store.getByRefId(anyString())).thenAnswer(c -> saved.values().stream()
                .filter(p -> p.personaIds().contains(c.<String>getArgument(0))).toList());
        when(personas.get(anyString())).thenAnswer(c -> Optional.of(persona(c.getArgument(0), PersonaStatus.PUBLISHED)));
        when(projects.get(project.id())).thenReturn(Optional.of(project));
        when(catalog.verified(project.id(), "admin")).thenReturn(project);
        when(catalog.verified(eq(change), eq("alice"), anyMap())).thenReturn(project);
        when(groups.get(root.id())).thenReturn(Optional.of(root));
        when(groups.get(child.id())).thenReturn(Optional.of(child));
        when(catalog.lineage(root.id())).thenReturn(List.of(root));
        when(catalog.lineage(child.id())).thenReturn(List.of(child, root));
        when(catalog.descendants(root.id())).thenReturn(List.of(project));
        final var held = new AtomicBoolean();
        when(locks.acquireOrRenew(eq("persona-subscriptions:GITLAB"), anyString(), anyLong())).thenAnswer(c ->
                new LeaderElectionService.Leadership(held.compareAndSet(false, true), c.getArgument(1),
                        System.currentTimeMillis() + 120_000));
        doAnswer(c -> { held.set(false); return null; }).when(locks).release(anyString(), anyString());
    }

    @Test
    void testPersonal_shouldLimitIdempotentWritesAndRemovePausedOrMissingMemberships() {
        for (int i = 0; i < 12; i++) service.editPersonal("alice", "p" + i, true);
        assertEquals(12, service.editPersonal("alice", "p11", true).size());
        assertEquals(ArnoldErrorCode.SUBSCRIPTION_LIMIT,
                assertThrows(ArnoldError.class, () -> service.editPersonal("alice", "p12", true)).getErrorCode());
        when(personas.get("p0")).thenReturn(Optional.empty());
        assertEquals(11, service.editPersonal("alice", "p0", false).size());
        when(personas.get("draft")).thenReturn(Optional.of(persona("draft", PersonaStatus.DRAFT)));
        assertEquals(ArnoldErrorCode.INVALID_PERSONA,
                assertThrows(ArnoldError.class, () -> service.editPersonal("alice", "draft", true)).getErrorCode());
        assertTrue(service.personal("bob").isEmpty());
        assertTrue(audit.isEmpty());
    }

    @Test
    void testSources_shouldLimitCatalogFallbackToUnavailableRepository() {
        final var unavailable = new ChangeRequestRecord("other", GITLAB, "18", "78", 1, "other-repo",
                "title", "", "", "branch", "main", "sha", "open", "", false, 1L, List.of(), List.of(), List.of(), 1, 1);
        final var changes = List.of(unavailable, change);
        when(catalog.verified(eq(unavailable), eq("alice"), anyMap()))
                .thenThrow(ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build());
        service.editPersonal("alice", "personal-reviewer", true);
        put(project.id(), List.of("project-reviewer"));
        put(root.id(), List.of("namespace-reviewer"));
        final var warnings = new ArrayList<String>();
        final var sources = service.sources("alice", changes, warnings);
        assertEquals(Map.of("personal-reviewer", List.of("personal")), sources.get(unavailable.id()));
        assertEquals(Set.of("personal-reviewer", "project-reviewer", "namespace-reviewer"), sources.get(change.id()).keySet());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("gitlab:18"));

        doThrow(ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build()).when(catalog)
                .verified(eq(unavailable), eq("alice"), anyMap());
        assertEquals(ArnoldErrorCode.NOT_FOUND_ERROR, assertThrows(ArnoldError.class,
                () -> service.sources("alice", changes, warnings)).getErrorCode());
    }

    @Test
    void testSources_shouldAttributeEveryOverlapAndDeduplicateReadsAndAuditEdits() {
        service.editShared("admin", project.id(), "security", true);
        service.editShared("admin", root.id(), "security", true);
        service.editShared("admin", root.id(), "security", true);
        service.editPersonal("alice", "security", true);
        put(child.id(), List.of("another"));
        clearInvocations(store);
        final var member = service.sources("alice", List.of(change, change), new ArrayList<>()).get(change.id());
        assertEquals(List.of("personal", "project: repo", "namespace: root"), member.get("security"));
        assertEquals(List.of("namespace: child"), member.get("another"));
        verify(store).get(root.id());
        assertEquals(Map.of("personal", 1L, "namespace", 1L, "project", 1L), service.counts("security"));
        assertEquals(2, audit.size());
        final var edit = audit.get(root.id() + ":1");
        assertEquals("admin", edit.updatedBy());
        assertTrue(edit.added() && edit.updatedAt() > 0);
        service.removeDeleted("security", "contributor");
        assertTrue(service.personal("alice").isEmpty());
        assertEquals(4, audit.size());
        assertFalse(audit.get(project.id() + ":2").added());
    }

    @Test
    void testSharedEditShouldReturnCommittedMembershipAndRecoverTheAuditBeforeOverwritingIt() {
        doThrow(new IllegalStateException("archive unavailable")).doAnswer(c -> {
            PersonaSubscription p = c.getArgument(0);
            audit.put(p.id() + ":" + p.version(), p);
            return null;
        }).when(store).archiveEdit(any());
        service.editShared("admin", project.id(), "security", true);
        assertEquals(List.of("security"), saved.get(project.id()).personaIds());
        assertTrue(audit.isEmpty());

        service.editShared("admin", project.id(), "security", false);
        assertTrue(audit.get(project.id() + ":1").added());
        assertFalse(audit.get(project.id() + ":2").added());
    }

    @Test
    void testSharedAdd_shouldRejectAllWhenAnyDescendantWouldHaveThirteenDistinctActivePersonas() {
        put(project.id(), IntStream.range(0, 11).mapToObj(i -> "p" + i).toList());
        put(child.id(), List.of("p11", "p0", "paused"));
        when(personas.get("paused")).thenReturn(Optional.of(persona("paused", PersonaStatus.DRAFT)));
        service.editShared("admin", root.id(), "p11", true);
        final var error = assertThrows(ArnoldError.class, () -> service.editShared("admin", root.id(), "p12", true));
        assertEquals(Map.of("limit", 12, "affected", Map.of("repo", 13)), error.getDetails());
        assertEquals(List.of("p11"), saved.get(root.id()).personaIds());
        assertEquals(1, audit.size());
    }

    @Test
    void testSharedAdd_shouldCheckNamespaceAncestorsEvenWithoutKnownProjects() {
        limits.setMaxPerPass(1);
        put(root.id(), List.of("inherited"));
        final var error = assertThrows(ArnoldError.class, () -> service.editShared("admin", child.id(), "second", true));
        assertEquals(Map.of("limit", 1, "affected", Map.of("child", 2)), error.getDetails());
        assertFalse(saved.containsKey(child.id()));
    }

    @Test
    void testSharedAdd_shouldNotPassParentAndProjectPreflightsConcurrently() throws Exception {
        limits.setMaxPerPass(1);
        final var checking = new CountDownLatch(1);
        final var proceed = new CountDownLatch(1);
        when(catalog.descendants(root.id())).thenAnswer(c -> {
            checking.countDown();
            if (!proceed.await(5, TimeUnit.SECONDS)) throw new AssertionError("test timed out");
            return List.of(project);
        });
        final var executor = Executors.newSingleThreadExecutor();
        try {
            final var parent = executor.submit(() -> service.editShared("admin", root.id(), "first", true));
            assertTrue(checking.await(5, TimeUnit.SECONDS));
            assertEquals(ArnoldErrorCode.CONFLICT_ERROR, assertThrows(ArnoldError.class,
                    () -> service.editShared("admin", project.id(), "second", true)).getErrorCode());
            proceed.countDown();
            parent.get(5, TimeUnit.SECONDS);
            assertEquals(ArnoldErrorCode.SUBSCRIPTION_LIMIT, assertThrows(ArnoldError.class,
                    () -> service.editShared("admin", project.id(), "second", true)).getErrorCode());
            assertFalse(saved.containsKey(project.id()));
        } finally {
            proceed.countDown();
            executor.shutdownNow();
        }
    }

    private static ForgeGroup group(String path, String parent) {
        return new ForgeGroup("gitlab:gitlab_group:" + path, GITLAB, "GITLAB_GROUP", path, path, path, parent);
    }

    private static PersonaRecord persona(String id, PersonaStatus status) {
        return new PersonaRecord(id, id, "", "", null, List.of(), "alice", List.of(), status, 1, 1, 1);
    }

    private void put(String key, List<String> ids) {
        save(new PersonaSubscription(key, ids, "admin", 1, 1, ids.get(0), true));
    }

    private Void save(PersonaSubscription p) {
        saved.put(p.id(), p);
        return null;
    }
}
