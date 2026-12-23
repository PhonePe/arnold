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

import com.aerospike.client.AerospikeException;
import com.aerospike.client.Bin;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.Key;
import com.aerospike.client.Record;
import com.aerospike.client.ResultCode;
import com.aerospike.client.ScanCallback;
import com.aerospike.client.policy.RecordExistsAction;
import com.aerospike.client.policy.WritePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.model.persona.PersonaRecord;
import com.phonepe.arnold.core.storage.aerospike.AerospikePersonaStore;
import com.phonepe.arnold.models.persona.PersonaResponse;
import com.phonepe.arnold.models.persona.PersonaStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManagedBuiltinPersonaSeederTest {
    private final Map<Key, Record> records = new HashMap<>();
    private final IAerospikeClient client = mock(IAerospikeClient.class);
    private AerospikePersonaStore store;

    @BeforeEach
    void setUp() {
        when(client.getWritePolicyDefault()).thenReturn(new WritePolicy());
        store = new AerospikePersonaStore(client, new NamespaceSet("arnold", "personas"), new ObjectMapper());
        when(client.exists(any(), any(Key.class))).thenAnswer(call -> records.containsKey(call.getArgument(1)));
        when(client.get(any(), any(Key.class))).thenAnswer(call -> records.get(call.getArgument(1)));
        doAnswer(call -> {
            final WritePolicy policy = call.getArgument(0);
            final Key key = call.getArgument(1);
            final Bin data = call.getArgument(2);
            final var record = new Record(Map.of(data.name, data.value.getObject()), 1, 0);
            if (policy.recordExistsAction == RecordExistsAction.CREATE_ONLY) {
                if (records.putIfAbsent(key, record) != null) {
                    throw new AerospikeException(ResultCode.KEY_EXISTS_ERROR);
                }
            } else {
                records.put(key, record);
            }
            return null;
        }).when(client).put(any(), any(Key.class), any(Bin.class));
        doAnswer(call -> {
            final ScanCallback callback = call.getArgument(3);
            records.forEach(callback::scanCallback);
            return null;
        }).when(client).scanAll(any(), eq("arnold"), eq("personas"), any());
    }

    @Test
    void testStart_shouldExposePublishedDefaults_whenStoreIsEmpty() {
        new ManagedBuiltinPersonaSeeder(store).start();

        final var service = new PersonaServiceImpl(store, mock(PersonaSubscriptionService.class));
        final var catalog = service.list("reader");
        assertEquals(4, catalog.size());
        assertEquals(Set.of("mamori", "hayai", "kozo", "shinrai"),
                Set.copyOf(catalog.stream().map(PersonaResponse::id).toList()));
        assertTrue(catalog.stream().allMatch(persona -> persona.systemOwned() && persona.version() == 1));
        final var reviewer = service.get("reader", "hayai");
        assertTrue(reviewer.instructions().contains("Prioritize algorithmic complexity"));
    }

    @Test
    void testStart_shouldKeepExistingRecordAndFillMissingIds_whenRetried() {
        final var existing = new PersonaRecord("mamori", "Internal Mamori", "Internal", "Custom guidance",
                null, List.of(), "maintainer", List.of("maintainer"), PersonaStatus.DRAFT, 7, 1, 2, true);
        store.create(existing);
        final var mamori = new Key("arnold", "personas", "mamori");
        when(client.exists(any(), eq(mamori))).thenReturn(false, true);

        new ManagedBuiltinPersonaSeeder(store).start();
        final var afterFirstStart = Map.copyOf(records);
        new ManagedBuiltinPersonaSeeder(store).start();

        assertEquals(4, records.size());
        assertEquals(afterFirstStart, records);
        assertEquals(existing, store.get("mamori").orElseThrow());
        final var catalog = new PersonaServiceImpl(store, mock(PersonaSubscriptionService.class)).list("reader");
        assertEquals(Set.of("hayai", "kozo", "shinrai"),
                Set.copyOf(catalog.stream().map(PersonaResponse::id).toList()));
    }
}
