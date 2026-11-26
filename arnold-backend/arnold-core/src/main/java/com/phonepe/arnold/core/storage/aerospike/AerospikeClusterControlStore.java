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
import com.aerospike.client.ResultCode;
import com.aerospike.client.policy.RecordExistsAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.cluster.ClusterControlRecord;
import com.phonepe.arnold.core.storage.ClusterControlStore;
import com.phonepe.arnold.core.storage.VersionedValue;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.Optional;

@Singleton
public class AerospikeClusterControlStore extends AerospikeStore<ClusterControlRecord>
        implements ClusterControlStore {
    @Inject
    public AerospikeClusterControlStore(final IAerospikeClient client,
                                        final @AerospikeSets.ClusterControl NamespaceSet set,
                                        final ObjectMapper mapper) {
        super(client, set, mapper, ClusterControlRecord.class, new DefaultErrorHandler<>(),
                INDEX_DISABLED_STORE_SETTING);
        createPolicy.recordExistsAction = RecordExistsAction.CREATE_ONLY;
    }

    @Override
    public Optional<VersionedValue<ClusterControlRecord>> getVersioned(final String id) {
        return getWithVersion(id).map(value -> new VersionedValue<>(value.value(), value.version()));
    }

    @Override
    public void update(final ClusterControlRecord record, final Object expectedVersion) {
        checkAndUpdate(record, (Long) expectedVersion);
    }

    @Override
    public void create(final ClusterControlRecord record) {
        try {
            super.create(record);
        } catch (RuntimeException failure) {
            final var cause = failure instanceof AerospikeException ? failure : failure.getCause();
            if (cause instanceof AerospikeException error && error.getResultCode() == ResultCode.KEY_EXISTS_ERROR) {
                throw new ConcurrentUpdateException("Cluster control record already exists");
            }
            throw failure;
        }
    }
}
