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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.models.analysis.ExecutionOptions;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.Optional;

@Singleton
public class AerospikeAnalysisRunStore extends AerospikeStore<AnalysisRun> {
    static final int RETENTION_SECONDS = 90 * 24 * 60 * 60;

    @Inject
    public AerospikeAnalysisRunStore(final IAerospikeClient client,
                                     final @AerospikeSets.AnalysisRun NamespaceSet set,
                                     final ObjectMapper mapper) {
        super(client, set, mapper, AnalysisRun.class, new DefaultErrorHandler<>());
    }

    @Override
    protected int expiration(final AnalysisRun item) {
        return RETENTION_SECONDS;
    }

    /**
     * Model the user selected for a Copilot run. Clio runs exactly this model, whatever its comment marker says.
     */
    public Optional<String> selectedCopilotModel(final String runId) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        return get(runId).map(AnalysisRun::execution)
                .filter(selection -> "copilot".equals(selection.harness()))
                .map(ExecutionOptions::model);
    }
}
