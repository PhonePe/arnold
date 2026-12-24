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

import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.policy.ScanPolicy;
import com.aerospike.client.query.PartitionFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.function.Consumer;

@Singleton
public class AerospikeChangeRequestStore extends AerospikeStore<ChangeRequestRecord> {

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
                (key, record) -> consumer.accept(extractItemFromRecord(key.toString(), record).orElseThrow()),
                storeSetting.dataBin());
    }
}
