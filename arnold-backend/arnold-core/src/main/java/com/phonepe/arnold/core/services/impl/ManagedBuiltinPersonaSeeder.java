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

package com.phonepe.arnold.core.services.impl;

import com.phonepe.arnold.core.model.persona.PersonaRecord;
import com.phonepe.arnold.core.storage.aerospike.AerospikePersonaStore;
import com.phonepe.arnold.models.persona.PersonaPolicy;
import com.phonepe.arnold.models.persona.PersonaStatus;
import io.dropwizard.lifecycle.Managed;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.List;

@Singleton
public class ManagedBuiltinPersonaSeeder implements Managed {
    private static final List<PersonaRecord> DEFAULTS = List.of(
            builtIn("mamori", "Mamori", "Security and compliance reviewer",
                    "Prioritize authentication, authorization, sensitive data exposure, injection, and policy compliance. Report only actionable security risks supported by the changed code.",
                    List.of("security", "compliance")),
            builtIn("hayai", "Hayai", "Performance and hot-path reviewer",
                    "Prioritize algorithmic complexity, unnecessary I/O, N+1 access, allocation pressure, blocking work, and regressions on hot paths. Ignore cosmetic micro-optimizations.",
                    List.of("performance")),
            builtIn("kozo", "Kōzō", "Architecture and contract reviewer",
                    "Prioritize module boundaries, API and schema compatibility, ownership, coupling, and maintainable structure. Flag concrete contract drift and architectural regressions.",
                    List.of("architecture", "contracts")),
            builtIn("shinrai", "Shinrai", "Reliability and resilience reviewer",
                    "Prioritize retries, idempotency, timeouts, concurrency, failure recovery, observability, and data-loss risks. State the exact failure condition for every finding.",
                    List.of("reliability"))
    );

    private final AerospikePersonaStore store;

    @Inject
    public ManagedBuiltinPersonaSeeder(final AerospikePersonaStore store) {
        this.store = store;
    }

    @Override
    public void start() {
        DEFAULTS.forEach(store::createIfAbsent);
    }

    private static PersonaRecord builtIn(final String id, final String name, final String summary,
                                         final String guidance, final List<String> tags) {
        final var policy = new PersonaPolicy(1, guidance, List.of(), List.of(), List.of());
        return new PersonaRecord(id, name, summary, guidance, policy, tags, "arnold", List.of(),
                PersonaStatus.PUBLISHED, 1, 0, 0, true);
    }
}
