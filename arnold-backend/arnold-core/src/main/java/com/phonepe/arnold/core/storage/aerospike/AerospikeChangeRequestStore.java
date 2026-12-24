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
import com.aerospike.client.Record;
import com.aerospike.client.ResultCode;
import com.aerospike.client.Value;
import com.aerospike.client.cdt.ListOperation;
import com.aerospike.client.cdt.ListReturnType;
import com.aerospike.client.policy.GenerationPolicy;
import com.aerospike.client.policy.RecordExistsAction;
import com.aerospike.client.policy.ScanPolicy;
import com.aerospike.client.policy.WritePolicy;
import com.aerospike.client.query.Filter;
import com.aerospike.client.query.IndexCollectionType;
import com.aerospike.client.query.PartitionFilter;
import com.aerospike.client.query.Statement;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.livetheoogway.crudstore.aerospike.RecordDetails;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

@Slf4j
@Singleton
public class AerospikeChangeRequestStore extends AerospikeStore<ChangeRequestRecord> {
    private static final String PENDING = "catalog:pending";

    @Inject
    public AerospikeChangeRequestStore(final IAerospikeClient client,
                                       final @AerospikeSets.ChangeRequest NamespaceSet namespaceSet,
                                       final ObjectMapper mapper) {
        super(client, namespaceSet, mapper, ChangeRequestRecord.class, new DefaultErrorHandler<>());
    }

    public void scanPartitions(final int first, final int count, final Consumer<ChangeRequestRecord> consumer) {
        final var policy = new ScanPolicy(client.getScanPolicyDefault());
        policy.concurrentNodes = false;
        policy.maxRecords = 0; // A checkpoint covers the whole range, never a partial page.
        client.scanPartitions(policy, PartitionFilter.range(first, count), namespaceSet.namespace(), namespaceSet.set(),
                // Skipping unreadable records keeps one from pinning the checkpoint.
                (key, record) -> readable(key, record).ifPresent(consumer),
                storeSetting.dataBin());
    }

    private Optional<ChangeRequestRecord> readable(final Key key, final Record record) {
        try {
            return extractItemFromRecord(key.toString(), record);
        } catch (RuntimeException unreadable) {
            log.warn("Skipping unreadable change request {}", key, unreadable);
            return Optional.empty();
        }
    }

    @Override
    protected RecordDetails recordDetails(ChangeRequestRecord change, List<String> references)
            throws JsonProcessingException {
        // Mark work in the MR write itself, using the existing reference index.
        final var refs = new ArrayList<String>();
        if (references != null) {
            refs.addAll(references);
        }
        refs.add(PENDING);
        return super.recordDetails(change, refs);
    }

    public boolean processCatalogPending(int limit, PartitionFilter cursor, Consumer<ChangeRequestRecord> observe) {
        final String bin = storeSetting.refIdSetting().refIdBin();
        final var query = new Statement();
        query.setNamespace(namespaceSet.namespace());
        query.setSetName(namespaceSet.set());
        query.setFilter(Filter.contains(bin, IndexCollectionType.LIST, PENDING));
        query.setBinNames(storeSetting.dataBin());
        query.setMaxRecords(limit);
        try (final var rows = client.queryPartitions(null, query, cursor)) {
            while (rows.next()) {
                final var key = rows.getKey();
                final var record = rows.getRecord();
                // An unreadable record is still acknowledged so it cannot stall the queue; its next write re-marks it.
                try {
                    readable(key, record).ifPresent(observe);
                } catch (RuntimeException failure) {
                    log.warn("Catalog observation failed for {}; leaving it pending", key, failure);
                    continue;
                }
                final var ack = new WritePolicy(client.getWritePolicyDefault());
                ack.recordExistsAction = RecordExistsAction.UPDATE_ONLY;
                ack.generationPolicy = GenerationPolicy.EXPECT_GEN_EQUAL;
                ack.generation = record.generation;
                ack.expiration = -2;
                try {
                    client.operate(ack, key, ListOperation.removeByValue(bin, Value.get(PENDING), ListReturnType.NONE));
                } catch (AerospikeException race) {
                    if (race.getResultCode() != ResultCode.GENERATION_ERROR
                            && race.getResultCode() != ResultCode.KEY_NOT_FOUND_ERROR) {
                        throw race;
                    }
                    // A newer MR write has its own pending observation.
                }
            }
        }
        return cursor.isDone();
    }
}
