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

import com.aerospike.client.Bin;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.exp.Exp;
import com.aerospike.client.policy.ScanPolicy;
import com.aerospike.client.query.Filter;
import com.aerospike.client.query.IndexCollectionType;
import com.aerospike.client.query.Statement;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.*;
import com.livetheoogway.crudstore.core.Id;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

abstract class PolicyScopeStore<T extends Id> extends AerospikeStore<T> {
    PolicyScopeStore(IAerospikeClient client, NamespaceSet set, ObjectMapper mapper, Class<T> type, boolean indexed) {
        super(client, set, mapper, type, new DefaultErrorHandler<>(), indexed ? null : INDEX_DISABLED_STORE_SETTING);
        createPolicy.expiration = updateOnly.expiration = -1;
    }

    RecordDetails indexedRecord(T value, List<String> references) throws JsonProcessingException {
        // An empty list must replace the old reference bin on transfers and last-member removals.
        return new RecordDetails(-1, new Bin(storeSetting.dataBin(), mapper.writeValueAsString(value)),
                new Bin(storeSetting.refIdSetting().refIdBin(), references));
    }

    @Override
    public List<T> list() {
        return scan(null);
    }

    List<T> scan(Exp filter) {
        // Historical catalog records can have only the digest, not a stored user key.
        final List<T> found = Collections.synchronizedList(new ArrayList<>());
        final var policy = new ScanPolicy(client.getScanPolicyDefault());
        if (filter != null) policy.filterExp = Exp.build(filter);
        client.scanAll(policy, namespaceSet.namespace(), namespaceSet.set(),
                (key, record) -> extractItemFromRecord(key.toString(), record).ifPresent(found::add), storeSetting.dataBin());
        return found;
    }

    List<T> unindexed() {
        return scan(missingIndex());
    }

    Exp missingIndex() {
        return Exp.not(Exp.binExists(storeSetting.refIdSetting().refIdBin()));
    }

    @Override
    public List<T> getByRefId(String ref) {
        // The default crud-store handler treats a failed reference query as an empty result. Never do that for policy.
        final var query = new Statement();
        query.setNamespace(namespaceSet.namespace());
        query.setSetName(namespaceSet.set());
        query.setBinNames(storeSetting.dataBin());
        query.setFilter(Filter.contains(storeSetting.refIdSetting().refIdBin(), IndexCollectionType.LIST, ref));
        final var found = new ArrayList<T>();
        try (final var rows = client.query(client.getQueryPolicyDefault(), query)) {
            while (rows.next()) extractItemFromRecord(rows.getKey().toString(), rows.getRecord()).ifPresent(found::add);
        }
        return found;
    }
}
