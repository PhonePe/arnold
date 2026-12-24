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
