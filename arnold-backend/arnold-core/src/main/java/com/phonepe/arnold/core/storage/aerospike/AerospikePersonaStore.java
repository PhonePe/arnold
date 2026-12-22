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
import com.aerospike.client.ResultCode;
import com.aerospike.client.policy.RecordExistsAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.persona.PersonaRecord;

import javax.inject.Inject;
import javax.inject.Singleton;

@Singleton
public class AerospikePersonaStore extends AerospikeStore<PersonaRecord> {
    @Inject
    public AerospikePersonaStore(final IAerospikeClient client,
                                 final @AerospikeSets.Persona NamespaceSet set,
                                 final ObjectMapper mapper) {
        super(client, set, mapper, PersonaRecord.class, new DefaultErrorHandler<>());
        createPolicy.recordExistsAction = RecordExistsAction.CREATE_ONLY;
    }

    public void createIfAbsent(final PersonaRecord persona) {
        final var key = new Key(namespaceSet.namespace(), namespaceSet.set(), persona.id());
        if (client.exists(client.getReadPolicyDefault(), key)) {
            return;
        }
        try {
            create(persona);
        } catch (RuntimeException failure) {
            final var cause = failure instanceof AerospikeException ? failure : failure.getCause();
            if (!(cause instanceof AerospikeException error) || error.getResultCode() != ResultCode.KEY_EXISTS_ERROR) {
                throw failure;
            }
        }
    }
}
