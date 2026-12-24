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

package com.phonepe.arnold.core.storage.aerospike;

import com.aerospike.client.AerospikeException;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.Key;
import com.aerospike.client.Operation;
import com.aerospike.client.Record;
import com.aerospike.client.ResultCode;
import com.aerospike.client.ScanCallback;
import com.aerospike.client.policy.GenerationPolicy;
import com.aerospike.client.policy.ScanPolicy;
import com.aerospike.client.policy.WritePolicy;
import com.aerospike.client.query.PartitionFilter;
import com.aerospike.client.query.RecordSet;
import com.aerospike.client.query.Statement;
import com.aerospike.client.task.IndexTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AerospikeChangeRequestStoreTest {
    @Test
    void testCatalogHandoff_shouldRetryUnacknowledgedWorkAndFenceNewerMrWrites() throws Exception {
        final var client = mock(IAerospikeClient.class);
        when(client.getWritePolicyDefault()).thenReturn(new WritePolicy());
        when(client.createIndex(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(mock(IndexTask.class));
        final var mapper = new ObjectMapper();
        final var store = new AerospikeChangeRequestStore(client, new NamespaceSet("test", "changes"), mapper);
        final var change = mapper.readValue("""
                {"id":"gitlab:17:1","provider":"GITLAB","repositoryId":"17","catalogUserId":"connected"}
                """, ChangeRequestRecord.class);
        final var bins = store.recordDetails(change, List.of("another-reference")).bins();
        assertEquals(List.of("another-reference", "catalog:pending"), bins[1].value.getObject());
        final var rows = mock(RecordSet.class);
        final var failed = new Key("test", "changes", "failed");
        final var key = new Key("test", "changes", change.id());
        final var later = new Key("test", "changes", "later");
        when(client.queryPartitions(isNull(), any(Statement.class), any())).thenReturn(rows);
        when(rows.getKey()).thenReturn(failed, key, later);
        when(rows.getRecord()).thenReturn(new Record(Map.of("data", "{\"id\":\"failed\"}"), 8, 0),
                new Record(Map.of("data", bins[0].value.getObject()), 9, 0),
                new Record(Map.of("data", "{\"id\":\"later\"}"), 10, 0));
        when(rows.next()).thenReturn(true, true, true, false);
        when(client.operate(any(), eq(key), any(Operation.class)))
                .thenThrow(new AerospikeException(ResultCode.GENERATION_ERROR));
        final var observed = new java.util.ArrayList<String>();
        store.processCatalogPending(100, PartitionFilter.all(), mr -> {
            if ("failed".equals(mr.id())) {
                throw new IllegalStateException("catalog unavailable");
            }
            observed.add(mr.id());
        });
        assertEquals(List.of(change.id(), "later"), observed);
        verify(client, never()).operate(any(), eq(failed), any(Operation.class));
        verify(client).operate(argThat(p -> p.generationPolicy == GenerationPolicy.EXPECT_GEN_EQUAL
                && p.generation == 9), eq(key), any(Operation.class));
        verify(client).operate(argThat(p -> p.generation == 10), eq(later), any(Operation.class));
    }

    @Test
    void testCatalogReaders_shouldSkipAndAcknowledgeRecord_whenDataIsUnreadable() {
        final var client = mock(IAerospikeClient.class);
        when(client.getWritePolicyDefault()).thenReturn(new WritePolicy());
        when(client.getScanPolicyDefault()).thenReturn(new ScanPolicy());
        when(client.createIndex(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(mock(IndexTask.class));
        final var store = new AerospikeChangeRequestStore(client, new NamespaceSet("test", "changes"),
                new ObjectMapper());
        final var key = new Key("test", "changes", "corrupt");
        final var corrupt = new Record(Map.of("data", "{not json"), 4, 0);
        doAnswer(call -> {
            ((ScanCallback) call.getArgument(4)).scanCallback(key, corrupt);
            return null;
        }).when(client).scanPartitions(any(), any(), anyString(), anyString(), any(), anyString());
        final var rows = mock(RecordSet.class);
        when(client.queryPartitions(isNull(), any(Statement.class), any())).thenReturn(rows);
        when(rows.getKey()).thenReturn(key);
        when(rows.getRecord()).thenReturn(corrupt);
        when(rows.next()).thenReturn(true, false);
        final Consumer<ChangeRequestRecord> unexpected = mr -> fail("unreadable record was observed");

        assertDoesNotThrow(() -> store.scanPartitions(0, 32, unexpected));
        assertDoesNotThrow(() -> store.processCatalogPending(100, PartitionFilter.all(), unexpected));
        verify(client).operate(argThat(p -> p.generation == 4), eq(key), any(Operation.class));
    }
}
