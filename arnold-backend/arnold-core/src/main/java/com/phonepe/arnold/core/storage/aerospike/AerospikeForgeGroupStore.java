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
import com.aerospike.client.exp.Exp;
import com.aerospike.client.policy.RecordExistsAction;
import com.aerospike.client.query.RegexFlag;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.livetheoogway.crudstore.aerospike.RecordDetails;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.vcs.ForgeGroup;
import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.List;

@Singleton
public class AerospikeForgeGroupStore extends PolicyScopeStore<ForgeGroup> {
    @Inject
    public AerospikeForgeGroupStore(IAerospikeClient client, @AerospikeSets.ForgeGroup NamespaceSet set,
                                    ObjectMapper mapper) {
        super(client, set, mapper,
                ForgeGroup.class, true);
        createPolicy.recordExistsAction = RecordExistsAction.REPLACE;
    }

    @Override
    protected RecordDetails recordDetails(ForgeGroup group, List<String> ignored) throws JsonProcessingException {
        return indexedRecord(group, group.namespace() && group.parentKey() != null
                ? List.of(group.parentKey()) : List.of());
    }

    public List<ForgeGroup> legacyGroups() {
        return scan(Exp.and(missingIndex(), Exp.regexCompare("\"kind\"[[:space:]]*:[[:space:]]*\"GITLAB_GROUP\"",
                RegexFlag.EXTENDED, Exp.stringBin(storeSetting.dataBin()))));
    }

    @Override
    protected int expiration(ForgeGroup group) {
        return -1;
    }
}
