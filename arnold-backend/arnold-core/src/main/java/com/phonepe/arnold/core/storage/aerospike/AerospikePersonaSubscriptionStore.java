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
import com.aerospike.client.Key;
import com.aerospike.client.policy.RecordExistsAction;
import com.aerospike.client.policy.WritePolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.*;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.persona.PersonaSubscription;
import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.List;

@Singleton
public class AerospikePersonaSubscriptionStore extends PolicyScopeStore<PersonaSubscription> {
    private final NamespaceSet auditSet;

    @Inject
    public AerospikePersonaSubscriptionStore(IAerospikeClient client, @AerospikeSets.PersonaSubscription NamespaceSet set,
                                             @AerospikeSets.PersonaSubscriptionAudit NamespaceSet auditSet,
                                             ObjectMapper mapper) {
        super(client, set, mapper,
                PersonaSubscription.class, true);
        this.auditSet = auditSet;
        createPolicy.recordExistsAction = RecordExistsAction.CREATE_ONLY;
    }

    @Override
    protected RecordDetails recordDetails(PersonaSubscription item, List<String> ignored) throws JsonProcessingException {
        return indexedRecord(item, item.personaIds());
    }

    public void archiveEdit(PersonaSubscription edit) {
        final var policy = new WritePolicy(client.getWritePolicyDefault());
        policy.expiration = -1;
        final var key = new Key(auditSet.namespace(), auditSet.set(), edit.id() + ":" + edit.version());
        client.put(policy, key, new Bin("scope", edit.id()), new Bin("version", edit.version()),
                new Bin("actor", edit.updatedBy()), new Bin("time", edit.updatedAt()),
                new Bin("persona", edit.changedPersona()), new Bin("action", edit.added() ? "add" : "remove"));
    }
}
