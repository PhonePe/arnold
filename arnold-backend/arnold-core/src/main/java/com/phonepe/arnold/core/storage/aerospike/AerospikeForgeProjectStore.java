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
import com.phonepe.arnold.core.model.vcs.ForgeProject;
import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.List;

@Singleton
public class AerospikeForgeProjectStore extends PolicyScopeStore<ForgeProject> {
    @Inject
    public AerospikeForgeProjectStore(IAerospikeClient client, @AerospikeSets.ForgeProject NamespaceSet set,
                                      ObjectMapper mapper) {
        super(client, set, mapper,
                ForgeProject.class, true);
        createPolicy.recordExistsAction = RecordExistsAction.CREATE_ONLY;
    }

    @Override
    protected RecordDetails recordDetails(ForgeProject project, List<String> ignored) throws JsonProcessingException {
        return indexedRecord(project, project.ownerKey() == null ? List.of() : List.of(project.ownerKey()));
    }

    public List<ForgeProject> legacyProjects() {
        // Old writers can replace the JSON without removing a reference bin written by a new replica.
        return scan(Exp.not(Exp.regexCompare("\"ancestorKeys\"[[:space:]]*:[[:space:]]*\\[", RegexFlag.EXTENDED,
                Exp.stringBin(storeSetting.dataBin()))));
    }

    @Override
    protected int expiration(ForgeProject project) {
        return -1;
    }
}
