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

import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.ChangeRequestSync;
import com.phonepe.arnold.core.model.vcs.MergeRequestRole;
import com.phonepe.arnold.core.model.vcs.UserChangeRequest;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.core.services.ChangeRequestService;
import com.phonepe.arnold.core.services.MergeQueueService;
import com.phonepe.arnold.core.services.ProviderIdentityService;
import com.phonepe.arnold.core.services.VersionControlSyncService;
import com.phonepe.arnold.core.storage.ReviewStateStore;
import com.phonepe.arnold.core.storage.UserChangeRequestStore;
import com.phonepe.arnold.core.storage.UserSyncStateStore;
import com.phonepe.arnold.core.storage.VersionedValue;
import com.phonepe.arnold.core.sync.RepositoryChangeRequestImporter;
import com.phonepe.arnold.models.mergerequest.MergeRequestResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserMergeRequestServiceImplTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-09-16T00:00:00Z"), ZoneOffset.UTC);
    private final List<UserChangeRequest> associations = new ArrayList<>();
    private final Map<String, ChangeRequestRecord> records = new HashMap<>();
    private UserMergeRequestServiceImpl service;
    private UserChangeRequestStore store;

    @BeforeEach
    void setUp() {
        store = mock(UserChangeRequestStore.class);
        final var changes = mock(ChangeRequestService.class);
        when(store.findByUser(any())).thenAnswer(invocation -> associations.stream()
                .filter(item -> item.userId().equals(invocation.getArgument(0))).toList());
        when(changes.records(any())).thenAnswer(invocation -> {
            final java.util.Collection<String> ids = invocation.getArgument(0);
            return ids.stream().filter(records::containsKey).collect(Collectors.toMap(id -> id, records::get));
        });
        when(changes.response(any())).thenAnswer(invocation -> {
            final ChangeRequestRecord record = invocation.getArgument(0);
            final var response = mock(MergeRequestResponse.class);
            final var id = record.id();
            when(response.id()).thenReturn(id);
            return response;
        });
        service = new UserMergeRequestServiceImpl(store, mock(ReviewStateStore.class),
                mock(UserSyncStateStore.class), changes, clock);
    }

    @Test
    void testList_shouldReturnOnlyOpenWork_whenStateIsOmitted() {
        add("open", "user", "opened", 0, MergeRequestRole.AUTHOR);
        add("merged", "user", "merged", clock.millis(), MergeRequestRole.AUTHOR);
        final var page = service.list("user", "all", 50, null);
        assertEquals(List.of("open"), page.items().stream().map(item -> item.mergeRequest().id()).toList());
    }

    @Test
    void testList_shouldPageRecentMergesInMergeOrder_whenStateIsMerged() {
        final var cutoff = clock.millis() - Duration.ofDays(30).toMillis();
        add("boundary", "user", "merged", cutoff, MergeRequestRole.ASSIGNEE);
        add("old", "user", "merged", cutoff - 1, MergeRequestRole.AUTHOR);
        add("newest", "user", "merged", clock.millis(), MergeRequestRole.REVIEWER);
        add("closed", "user", "closed", clock.millis(), MergeRequestRole.AUTHOR);
        add("open", "user", "opened", 0, MergeRequestRole.AUTHOR);
        add("private", "other-user", "merged", clock.millis(), MergeRequestRole.AUTHOR);
        final var first = service.list("user", "all", 1, null, "merged");
        assertEquals("newest", first.items().get(0).mergeRequest().id());
        assertNotNull(first.nextCursor());
        final var second = service.list("user", "all", 1, first.nextCursor(), "merged");
        assertEquals("boundary", second.items().get(0).mergeRequest().id());
        assertNull(second.nextCursor());
        assertEquals(Set.of("assignee"), second.items().get(0).roles());
        assertEquals(1, service.list("user", "reviewer", 50, null, "merged").items().size());
        assertTrue(service.list("unknown-user", "all", 50, null, "merged").items().isEmpty());
        verify(store, never()).findByUser("other-user");
    }

    @Test
    void testListAndSummaries_shouldExcludeArchivedProjectsIncludingGroupMembers() {
        add("archived-open", "user", "opened", 0, MergeRequestRole.AUTHOR);
        add("active-open", "user", "opened", 0, MergeRequestRole.REVIEWER);
        add("archived-merged", "user", "merged", clock.millis(), MergeRequestRole.AUTHOR);
        when(records.get("archived-open").projectArchived()).thenReturn(true);
        when(records.get("archived-merged").projectArchived()).thenReturn(true);

        final var page = service.list("user", "all", 1, null);
        assertEquals(List.of("active-open"), page.items().stream().map(item -> item.mergeRequest().id()).toList());
        assertNull(page.nextCursor());
        assertTrue(service.list("user", "all", 50, null, "merged").items().isEmpty());
        assertEquals(Set.of("active-open"), service.summaries("user", records.keySet()).keySet());
        assertFalse(service.upsert("user", records.get("archived-open"), Set.of(MergeRequestRole.AUTHOR), 1).active());
    }

    @Test
    void testUpsert_shouldKeepOnlySubmittedReview_whenRepositorySyncNoLongerListsReviewers() {
        final var record = mock(ChangeRequestRecord.class);
        when(record.id()).thenReturn("github:42:7");
        when(record.provider()).thenReturn(VersionControlProviderType.GITHUB);
        when(record.state()).thenReturn("opened");
        when(record.isOpen()).thenReturn(true);
        when(record.assigneeIds()).thenReturn(List.of(1L));
        final var identities = mock(ProviderIdentityService.class);
        when(identities.findUserId(VersionControlProviderType.GITHUB, "1")).thenReturn(Optional.of("submitted"));
        final var sync = mock(VersionControlSyncService.class);
        when(sync.synchronize(any(ChangeRequestSync.class))).thenReturn(true);
        final var importer = new RepositoryChangeRequestImporter(mock(ChangeRequestService.class), sync, service,
                identities, mock(MergeQueueService.class));
        final var submitted = service.upsert("submitted", record, Set.of(MergeRequestRole.REVIEWER), 1, true);
        final var requested = service.upsert("requested", record, Set.of(MergeRequestRole.REVIEWER), 1);
        when(store.findByMergeRequest(record.id())).thenReturn(List.of(submitted, requested));
        when(store.getVersioned(submitted.id())).thenReturn(Optional.of(new VersionedValue<>(submitted, 1L)));
        when(store.getVersioned(requested.id())).thenReturn(Optional.of(new VersionedValue<>(requested, 1L)));

        final var affected = new HashSet<String>();
        importer.upsert(record, affected);

        assertEquals(Set.of("requested", "submitted"), affected);
        verify(store).update(argThat(next -> next.userId().equals("submitted") && next.active()
                && next.roles().equals(Set.of(MergeRequestRole.REVIEWER, MergeRequestRole.ASSIGNEE))), eq(1L));
        verify(store).update(argThat(next -> next.userId().equals("requested") && !next.active()
                && next.roles().isEmpty()), eq(1L));
    }

    @Test
    void testList_shouldRejectInvalidInput_whenStateOrCursorIsInvalid() {
        assertThrows(RuntimeException.class, () -> service.list("user", "all", 50, null, "closed"));
        assertThrows(RuntimeException.class, () -> service.list("user", "all", 50, "LTE", "merged"));
        assertThrows(RuntimeException.class, () -> service.list("user", "all", 50, "!invalid", "merged"));
    }

    private void add(final String id, final String userId, final String state, final long mergedAt,
                     final MergeRequestRole role) {
        final var record = mock(ChangeRequestRecord.class);
        when(record.id()).thenReturn(id);
        when(record.state()).thenReturn(state);
        when(record.mergedAt()).thenReturn(mergedAt);
        when(record.providerUpdatedAt()).thenReturn(-mergedAt);
        records.put(id, record);
        associations.add(new UserChangeRequest(userId + ":" + id, userId, id, Set.of(role), true,
                "opened".equals(state), 0, 0, 0));
    }
}
