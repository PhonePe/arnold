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

package com.phonepe.arnold.core.sync;

import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.Key;
import com.aerospike.client.Record;
import com.aerospike.client.ScanCallback;
import com.aerospike.client.policy.Policy;
import com.aerospike.client.policy.QueryPolicy;
import com.aerospike.client.policy.ScanPolicy;
import com.aerospike.client.policy.WritePolicy;
import com.aerospike.client.query.PartitionFilter;
import com.aerospike.client.task.IndexTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.cluster.ClusterNodeIdentity;
import com.phonepe.arnold.core.model.cluster.ClusterControlRecord;
import com.phonepe.arnold.core.model.vcs.UserChangeRequest;
import com.phonepe.arnold.core.services.LeaderElectionService;
import com.phonepe.arnold.core.services.impl.ForgeCatalogService;
import com.phonepe.arnold.core.storage.ClusterControlStore;
import com.phonepe.arnold.core.storage.UserChangeRequestStore;
import com.phonepe.arnold.core.storage.VersionedValue;
import com.phonepe.arnold.core.storage.aerospike.AerospikeChangeRequestStore;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.phonepe.arnold.core.sync.ManagedForgeCatalogWorker.BACKFILL;
import static com.phonepe.arnold.core.sync.ManagedForgeCatalogWorker.CHECKPOINT;
import static com.phonepe.arnold.core.sync.ManagedForgeCatalogWorker.ENRICH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ManagedForgeCatalogWorkerTest {
    private final ClusterControlStore control = mock(ClusterControlStore.class);
    private final UserChangeRequestStore associations = mock(UserChangeRequestStore.class);
    private final LeaderElectionService election = mock(LeaderElectionService.class);
    private final ForgeCatalogService catalog = mock(ForgeCatalogService.class);
    private final LeaderElectionService.Leadership leader = new LeaderElectionService.Leadership(true, "node",
            Long.MAX_VALUE);
    private final LeaderElectionService.Leadership follower = new LeaderElectionService.Leadership(false, "other",
            Long.MAX_VALUE);

    @Test
    void testBackfill_shouldReplayUnfinishedRangeAndFinish_whenReplacementTakesLease() {
        final var client = mock(IAerospikeClient.class);
        when(client.getWritePolicyDefault()).thenReturn(new WritePolicy());
        when(client.getReadPolicyDefault()).thenReturn(new Policy());
        when(client.getQueryPolicyDefault()).thenReturn(new QueryPolicy());
        when(client.getScanPolicyDefault()).thenReturn(new ScanPolicy());
        when(client.createIndex(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(mock(IndexTask.class));
        final var changes = new AerospikeChangeRequestStore(client, new NamespaceSet("ns", "changes"),
                new ObjectMapper());
        final var ranges = new ArrayList<Integer>();
        doAnswer(call -> {
            final PartitionFilter range = call.getArgument(1);
            ranges.add(range.getBegin());
            assertEquals(32, range.getCount());
            final ScanCallback callback = call.getArgument(4);
            final String bin = call.getArgument(5);
            for (final var state : List.of("closed", "merged", "open")) {
                final var provider = "open".equals(state) ? "GITHUB" : "GITLAB";
                final var json = "{\"id\":\"" + state + "\",\"provider\":\"" + provider + "\",\"repositoryId\":\"17\","
                        + "\"state\":\"" + state + "\",\"providerUpdatedAt\":1234}";
                callback.scanCallback(new Key("ns", "changes", state), new Record(Map.of(bin, json), 1, 0));
            }
            return null;
        }).when(client).scanPartitions(any(), any(), eq("ns"), eq("changes"), any(), anyString());
        when(election.acquireOrRenew(eq(BACKFILL), anyString(), anyLong())).thenReturn(leader);
        when(control.getVersioned(CHECKPOINT)).thenReturn(Optional.of(new VersionedValue<>(checkpoint("4064"), 7L)));
        when(associations.findByMergeRequest("closed")).thenReturn(List.of(
                new UserChangeRequest("user:closed", "user", "closed", null, true, false, 0, 0, 0)));
        doThrow(new IllegalStateException("write failed")).doNothing()
                .when(catalog).observe(argThat(change -> "merged".equals(change.state())));

        assertThrows(IllegalStateException.class, () -> worker(true, changes).backfill());
        verify(control, never()).update(any(), any());
        worker(true, changes).backfill();
        verify(control).update(argThat(row -> CHECKPOINT.equals(row.id()) && "4096".equals(row.value())), eq(7L));
        verify(catalog, times(2)).observeWithUsers(argThat(change -> "17".equals(change.repositoryId())
                && change.providerUpdatedAt() == 1234 && "closed".equals(change.state())), eq(List.of("user")));
        verify(associations, never()).findByMergeRequest("open");

        when(control.getVersioned(CHECKPOINT)).thenReturn(Optional.of(new VersionedValue<>(checkpoint("4096"), 8L)));
        worker(true, changes).backfill();
        assertEquals(List.of(4064, 4064), ranges);
    }

    @Test
    void testBackfill_shouldNeverScan_whenRolloutDisabledOrAnotherNodeOwnsLease() {
        final var changes = mock(AerospikeChangeRequestStore.class);
        when(election.acquireOrRenew(eq(ENRICH), anyString(), anyLong())).thenReturn(leader);
        final var disabled = worker(false, changes);
        disabled.backfill();
        verifyNoInteractions(control);
        when(election.acquireOrRenew(eq(BACKFILL), anyString(), anyLong())).thenReturn(follower);
        worker(true, changes).backfill();
        verify(changes, never()).scanPartitions(anyInt(), anyInt(), any());
    }

    @Test
    void testEnrich_shouldDrainMultiplePagesWithSameCursor_beforeEnrichment() {
        final var changes = mock(AerospikeChangeRequestStore.class);
        when(election.acquireOrRenew(eq(ENRICH), anyString(), anyLong())).thenReturn(leader);
        final var cursors = new ArrayList<PartitionFilter>();
        when(changes.processCatalogPending(eq(100), any(), any())).thenAnswer(call -> {
            cursors.add(call.getArgument(1));
            return cursors.size() >= 2;
        });
        final var worker = worker(false, changes);
        worker.enrich();
        final var ordered = org.mockito.Mockito.inOrder(changes, catalog);
        ordered.verify(changes, times(2)).processCatalogPending(eq(100), any(), any());
        ordered.verify(catalog).enrichPending();
        assertEquals(cursors.get(0), cursors.get(1));
    }

    private ManagedForgeCatalogWorker worker(final boolean enabled, final AerospikeChangeRequestStore changes) {
        final var config = new ArnoldCoreConfiguration();
        config.setForgeCatalogBackfillEnabled(enabled);
        return new ManagedForgeCatalogWorker(config, changes, associations, control, election, catalog,
                new ClusterNodeIdentity());
    }

    private ClusterControlRecord checkpoint(final String value) {
        return new ClusterControlRecord(CHECKPOINT, "MIGRATION", value, "previous-node", 0, 0);
    }
}
