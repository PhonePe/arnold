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
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.vcs.*;
import com.phonepe.arnold.core.storage.aerospike.AerospikeForgeGroupStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeForgeProjectStore;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import static com.phonepe.arnold.core.model.vcs.VersionControlProviderType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ForgeCatalogServiceTest {
    private final AerospikeForgeProjectStore projects = mock(AerospikeForgeProjectStore.class);
    private final AerospikeForgeGroupStore groups = mock(AerospikeForgeGroupStore.class);
    private final ForgeProjectResolver resolver = mock(ForgeProjectResolver.class);
    private final ForgeCatalogService service = new ForgeCatalogService(projects, groups, () -> resolver);
    private final LinkedHashMap<String, ForgeProject> saved = new LinkedHashMap<>();

    ForgeCatalogServiceTest() {
        when(projects.list()).thenAnswer(call -> List.copyOf(saved.values()));
        when(projects.legacyProjects()).thenAnswer(call ->
                saved.values().stream().filter(p -> p.ancestorKeys() == null).toList());
        when(projects.getWithVersion(anyString())).thenAnswer(call ->
                Optional.ofNullable(saved.get(call.getArgument(0))).map(p -> Versioned.of(p, 1L)));
        doAnswer(call -> save(call.getArgument(0))).when(projects).create(any());
        doAnswer(call -> save(call.getArgument(0))).when(projects).checkAndUpdate(any(), anyLong());
    }

    private Void save(ForgeProject p) {
        saved.put(p.id(), p);
        return null;
    }

    @Test
    void testVerified_shouldRefreshImmediatelyAndFailClosed_whenProjectHasMoved() {
        final var initial = change(GITHUB, 1);
        final var org = new ForgeGroup("github:github_org:2", GITHUB, "GITHUB_ORG", "2", "old", "old", null);
        when(groups.get(org.id())).thenReturn(Optional.of(org));
        when(resolver.resolveAncestry(GITHUB, "17", "old/project", List.of("alice"))).thenReturn(
                new CatalogDetails("old/project", false, org.id(), List.of(org), List.of(), true));
        assertEquals(List.of(org.id()), service.verified(initial, "alice", new LinkedHashMap<>()).ancestorKeys());
        assertEquals(List.of(org.id()), service.verified(initial, "alice", new LinkedHashMap<>()).ancestorKeys());
        verify(resolver).resolveAncestry(GITHUB, "17", "old/project", List.of("alice"));
        final var moved = change(GITHUB, 2, "personal/project");
        when(resolver.resolveAncestry(GITHUB, "17", "personal/project", List.of("alice")))
                .thenThrow(new ForgeProjectResolver.Inaccessible())
                .thenReturn(new CatalogDetails("personal/project", false, null, List.of(), List.of(), true));
        assertEquals(ArnoldErrorCode.CATALOG_UNAVAILABLE,
                assertThrows(ArnoldError.class, () -> service.verified(moved, "alice", new LinkedHashMap<>())).getErrorCode());
        assertThrows(ArnoldError.class, () -> service.verified(moved, "bob", new LinkedHashMap<>()));
        verify(resolver).resolveAncestry(GITHUB, "17", "personal/project", List.of("alice"));
        verify(resolver, never()).resolveAncestry(GITHUB, "17", "personal/project", List.of("bob"));
    }

    @Test
    void testDescendants_shouldFindAndReindexMemberWhenAnotherProjectObservedSubgroupTransfer() {
        final var original = change(GITLAB, 1);
        final var old = new ForgeGroup("gitlab:gitlab_group:1", GITLAB, "GITLAB_GROUP", "1", "old", "old", null);
        final var moved = new ForgeGroup("gitlab:gitlab_group:2", GITLAB, "GITLAB_GROUP", "2", "new", "new", null);
        final var child = new ForgeGroup("gitlab:gitlab_group:3", GITLAB, "GITLAB_GROUP", "3", "sub", "new/sub", moved.id());
        final var repo = ForgeProject.observed(original, List.of()).resolved(new CatalogDetails("old/sub/repo", false,
                child.id(), List.of(child, old), List.of(), true), System.currentTimeMillis());
        save(repo);
        when(groups.getByRefId(moved.id())).thenReturn(List.of(child));
        when(groups.get(child.id())).thenReturn(Optional.of(child));
        when(groups.get(moved.id())).thenReturn(Optional.of(moved));
        when(projects.getByRefId(child.id())).thenReturn(List.of(repo));
        assertEquals(List.of(repo), service.descendants(moved.id()));
        assertEquals(List.of(child.id(), moved.id()), service.verified(repo.id(), null).ancestorKeys());
        assertEquals(List.of(child.id(), moved.id()), saved.get(repo.id()).ancestorKeys());
    }

    @Test
    void testDescendants_shouldReturnLegacyProjectsAcrossRepeatedEdits_evenWhenTheirLineageIsBroken() {
        final var root = new ForgeGroup("gitlab:gitlab_group:1", GITLAB, "GITLAB_GROUP", "1", "root", "root", null);
        final var healthy = ForgeProject.observed(change(GITLAB, 1), List.of()).resolved(new CatalogDetails("root/repo", false,
                root.id(), List.of(root), List.of(), true), System.currentTimeMillis()).withAncestors(null);
        final var broken = new ForgeProject("gitlab:99", GITLAB, "99", "gone/repo", false, "gitlab:gitlab_group:404",
                List.of(), true, 1, 1, ForgeProject.Status.RESOLVED, 0, 0, null, null, 1, List.of(), null);
        save(broken);
        save(healthy);
        when(groups.get(root.id())).thenReturn(Optional.of(root));
        assertEquals(java.util.Set.of(healthy, broken), java.util.Set.copyOf(service.descendants(root.id())));
        final var late = new ForgeProject("gitlab:101", GITLAB, "101", "root/late", false, root.id(),
                List.of(), true, 1, 1, ForgeProject.Status.RESOLVED, 0, 0, null, null, 1, List.of(), null);
        save(late);
        assertEquals(java.util.Set.of(healthy, broken, late), java.util.Set.copyOf(service.descendants(root.id())));
        verify(projects, never()).list();
    }

    @Test
    void testObserve_shouldCoalesceByTargetAndPreserveResolvedPath_whenHistoryIsReplayed() {
        service.observe(change(GITLAB, 1));
        service.observe(change(GITLAB, 2));
        service.observe(change(GITHUB, 1));
        assertEquals(2, saved.size());
        verifyNoInteractions(resolver);
        final var owner = new ForgeGroup("gitlab:gitlab_group:8", GITLAB, "GITLAB_GROUP", "8",
                "new", "new", null);
        when(resolver.resolveWithUsers(GITLAB, "17", "old/project", List.of())).thenReturn(
                new CatalogDetails("new/project", true, owner.id(), List.of(owner), List.of(), true));
        when(resolver.resolveWithUsers(GITHUB, "17", "old/project", List.of())).thenThrow(
                ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        service.enrichPending();
        service.observe(change(GITLAB, 1));
        service.enrichPending();
        verify(groups).create(owner);
        verify(resolver, times(1)).resolveWithUsers(GITLAB, "17", "old/project", List.of());
        assertEquals("new/project", saved.get("gitlab:17").path());
        assertEquals(owner.id(), saved.get("gitlab:17").ownerKey());
        assertEquals(ForgeProject.Status.INACCESSIBLE, saved.get("github:17").status());
    }

    @Test
    void testObserve_shouldRetryInaccessibleProject_whenConnectedUserProvidesAccess() {
        service.observe(change(GITLAB, 1));
        when(resolver.resolveWithUsers(GITLAB, "17", "old/project", List.of())).thenThrow(
                ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        service.enrichPending();
        service.observe(change(GITLAB, 1).withCatalogUserId("connected-user"));
        when(resolver.resolveWithUsers(GITLAB, "17", "old/project", List.of("connected-user"))).thenReturn(
                new CatalogDetails("person/repo", false, null, List.of(), List.of(), true));
        service.enrichPending();
        assertEquals(ForgeProject.Status.RESOLVED, saved.get("gitlab:17").status());
        assertNull(saved.get("gitlab:17").ownerKey());
    }

    @Test
    void testObserve_shouldVerifyNewPathAndKeepIdentity_whenGithubRepositoryMoves() {
        final var initial = change(GITHUB, 50, "old/project");
        service.observe(initial);
        when(resolver.resolveWithUsers(GITHUB, "17", "old/project", List.of())).thenReturn(
                new CatalogDetails("old/project", false, "old-org", List.of(), List.of("old-team"), true));
        service.enrichPending();
        final var key = "github:17";
        service.observe(change(GITHUB, 51, "old/project"));
        verify(projects, times(1)).checkAndUpdate(any(), anyLong()); // Only the resolution wrote.
        final var moved = change(GITHUB, 2, "new/project");
        service.observe(moved);
        service.observe(initial);
        assertEquals("old/project", saved.get(key).path());
        assertEquals("old-org", saved.get(key).ownerKey());
        assertEquals(ForgeProject.Status.PENDING, saved.get(key).status());
        when(resolver.resolveWithUsers(GITHUB, "17", "new/project", List.of()))
                .thenThrow(new ForgeProjectResolver.Inaccessible());
        service.enrichPending();
        assertEquals(ForgeProject.Status.INACCESSIBLE, saved.get(key).status());
        assertEquals("old/project", saved.get(key).path());

        service.observe(change(GITHUB, 3, "final/project"));
        when(resolver.resolveWithUsers(GITHUB, "17", "final/project", List.of())).thenReturn(
                new CatalogDetails("final/project", false, "final-org", List.of(), List.of(), false));
        service.enrichPending();
        assertEquals(1, saved.size());
        assertEquals("final/project", saved.get(key).path());
        assertEquals("final-org", saved.get(key).ownerKey());
        assertTrue(saved.get(key).teamKeys().isEmpty());
        assertEquals(ForgeProject.Status.RESOLVED, saved.get(key).status());
    }

    @Test
    void testResolved_shouldKeepPreviouslySeenTeams_whenRefreshHasLimitedVisibility() {
        final var seed = ForgeProject.observed(change(GITHUB, 1), List.of());
        final var known = seed.resolved(new CatalogDetails("org/repo", false, "org", List.of(),
                List.of("one", "two"), true), 1);
        final var partial = known.resolved(new CatalogDetails("org/repo", false, "org", List.of(),
                List.of("two", "three"), false), 2);
        assertEquals(List.of("one", "two", "three"), partial.teamKeys());
        assertFalse(partial.teamsComplete());
        assertTrue(partial.resolved(new CatalogDetails("person/repo", false, null, List.of(),
                List.of(), true), 3).teamKeys().isEmpty());
    }

    private static ChangeRequestRecord change(VersionControlProviderType provider, int number) {
        return change(provider, number, "old/project");
    }

    private static ChangeRequestRecord change(VersionControlProviderType provider, int number, String path) {
        return new ChangeRequestRecord(ChangeRequestRecord.key(provider, "17", number), provider, "17", "77",
                number, path, "title", "", "", "branch", "main", "sha", "merged", "", false, 1L,
                List.of(), List.of(), List.of(), number, "old/project".equals(path) ? 100 : 100 + number);
    }
}
