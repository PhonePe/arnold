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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.RecordDetails;
import com.phonepe.arnold.core.config.AerospikeStorageConfiguration;
import com.phonepe.arnold.core.model.analysis.GroupAnalysisRun;
import ru.vyarus.dropwizard.guice.module.yaml.bind.Config;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.List;

@Singleton
public class AerospikeGroupAnalysisRunStore extends PolicyScopeStore<GroupAnalysisRun> {
    @Inject
    public AerospikeGroupAnalysisRunStore(final IAerospikeClient client,
                                          final @Config AerospikeStorageConfiguration configuration,
                                          final ObjectMapper mapper) {
        super(client, configuration.groupAnalysisRunSet(), mapper, GroupAnalysisRun.class, true);
    }

    @Override
    protected RecordDetails recordDetails(GroupAnalysisRun run, List<String> ignored) throws JsonProcessingException {
        return indexedRecord(run, List.of(run.result().groupId()));
    }

    public List<GroupAnalysisRun> recentLegacyRuns(long maxAgeMs) {
        return scan(Exp.and(missingIndex(), Exp.lt(Exp.sinceUpdate(), Exp.val(maxAgeMs))));
    }
}
