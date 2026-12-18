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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.livetheoogway.crudstore.aerospike.RecordDetails;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.review.SmartDiffRecord;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.List;

@Singleton
public class AerospikeSmartDiffStore extends AerospikeStore<SmartDiffRecord> {
    static final int RETENTION_SECONDS = 90 * 24 * 60 * 60;

    @Inject
    public AerospikeSmartDiffStore(final IAerospikeClient client,
                                   final @AerospikeSets.Review NamespaceSet namespaceSet,
                                   final ObjectMapper mapper) {
        super(client, namespaceSet, mapper, SmartDiffRecord.class, new DefaultErrorHandler<>());
    }

    @Override
    protected RecordDetails recordDetails(final SmartDiffRecord item, final List<String> refs)
            throws JsonProcessingException {
        return super.recordDetails(item, item.assessmentKeys().isEmpty() ? refs
                : List.of(item.id().substring(0, item.id().lastIndexOf(':') + 1)));
    }

    @Override
    protected int expiration(final SmartDiffRecord item) {
        return RETENTION_SECONDS;
    }
}
