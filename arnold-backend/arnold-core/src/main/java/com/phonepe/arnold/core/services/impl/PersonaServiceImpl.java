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

import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.persona.PersonaRecord;
import com.phonepe.arnold.core.model.persona.ReviewPersonaSnapshot;
import com.phonepe.arnold.core.services.PersonaService;
import com.phonepe.arnold.core.storage.aerospike.AerospikePersonaStore;
import com.phonepe.arnold.models.persona.CreatePersonaRequest;
import com.phonepe.arnold.models.persona.PersonaPolicy;
import com.phonepe.arnold.models.persona.PersonaPrerequisite;
import com.phonepe.arnold.models.persona.PersonaResponse;
import com.phonepe.arnold.models.persona.PersonaRule;
import com.phonepe.arnold.models.persona.PersonaStatus;
import com.phonepe.arnold.models.persona.UpdatePersonaRequest;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

@Singleton
public class PersonaServiceImpl implements PersonaService {
    private static final int POLICY_VERSION = 1;
    private static final int MAX_POLICY_YAML_LENGTH = 8_000;
    private static final int MAX_ENTRIES = 20;
    private static final Pattern RULE_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");

    private final AerospikePersonaStore store;
    private final PersonaSubscriptionService subscriptions;

    @Inject
    public PersonaServiceImpl(final AerospikePersonaStore store, final PersonaSubscriptionService subscriptions) {
        this.store = store;
        this.subscriptions = subscriptions;
    }

    @Override
    public List<PersonaResponse> list(final String userId) {
        // ponytail: persona volume is small; add indexed catalog projections when full scans become measurable.
        return store.list().stream()
                .filter(persona -> isVisible(userId, persona))
                .map(PersonaServiceImpl::response)
                .sorted(Comparator.comparing(PersonaResponse::systemOwned).reversed()
                        .thenComparing(Comparator.comparingLong(PersonaResponse::updatedAt).reversed()))
                .toList();
    }

    @Override
    public PersonaResponse get(final String userId, final String personaId) {
        return response(visible(userId, personaId));
    }

    @Override
    public PersonaResponse create(final String userId, final CreatePersonaRequest request) {
        final var now = System.currentTimeMillis();
        final var policy = normalize(request.getPolicy());
        final var persona = new PersonaRecord(UUID.randomUUID().toString(), request.getName().trim(),
                request.getSummary().trim(), yaml(policy), policy, tags(request.getTags()), userId,
                contributors(userId, request.getContributorIds()), PersonaStatus.DRAFT, 1, now, now);
        store.create(persona);
        return response(persona);
    }

    @Override
    public PersonaResponse update(final String userId, final String personaId, final UpdatePersonaRequest request) {
        final var policy = normalize(request.getPolicy());
        return mutate(userId, personaId, request.getVersion(), current -> new PersonaRecord(current.id(),
                request.getName().trim(), request.getSummary().trim(), yaml(policy), policy, tags(request.getTags()),
                current.ownerId(), request.getContributorIds() == null ? current.contributorIds()
                        : contributors(request.getContributorIds()), current.status(), current.version() + 1,
                current.createdAt(), System.currentTimeMillis(), current.systemOwned()));
    }

    @Override
    public PersonaResponse publish(final String userId, final String personaId, final long version) {
        return mutate(userId, personaId, version, current -> withStatus(current, PersonaStatus.PUBLISHED));
    }

    @Override
    public PersonaResponse unpublish(final String userId, final String personaId, final long version) {
        return mutate(userId, personaId, version, current -> withStatus(current, PersonaStatus.DRAFT));
    }

    @Override
    public void delete(final String userId, final String personaId, final long version) {
        final var current = managed(userId, personaId);
        if (current.value().version() != version) conflict();
        if (current.value().systemOwned() || current.value().status() != PersonaStatus.DRAFT) {
            throw ArnoldError.raise(ArnoldErrorCode.OPERATION_NOT_ALLOWED).build();
        }
        store.delete(personaId);
        subscriptions.removeDeleted(personaId, userId);
    }

    @Override
    public List<ReviewPersonaSnapshot> resolveForAnalysis(final String userId, final List<String> personaIds) {
        if (personaIds == null || personaIds.isEmpty()) return List.of();
        final var distinctIds = new java.util.LinkedHashSet<>(personaIds);
        if (distinctIds.size() != personaIds.size() || distinctIds.size() > 3) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).build();
        }
        return distinctIds.stream().map(id -> get(userId, id))
                .map(persona -> new ReviewPersonaSnapshot(persona.id(), persona.name(), persona.instructions(),
                        persona.version()))
                .toList();
    }

    private PersonaResponse mutate(final String userId, final String personaId, final long version,
                                   final UnaryOperator<PersonaRecord> mutation) {
        final var current = managed(userId, personaId);
        if (current.value().version() != version) conflict();
        final var next = mutation.apply(current.value());
        try {
            store.checkAndUpdate(next, current.version());
            return response(next);
        } catch (ConcurrentUpdateException error) {
            throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
        }
    }

    private com.livetheoogway.crudstore.core.Versioned<PersonaRecord, Long> managed(
            final String userId, final String personaId) {
        final var current = store.getWithVersion(personaId)
                .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        if (!current.value().contributorIds().contains(userId)) {
            throw ArnoldError.raise(ArnoldErrorCode.FORBIDDEN_ERROR).build();
        }
        return current;
    }

    private PersonaRecord visible(final String userId, final String personaId) {
        final var persona = store.get(personaId)
                .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        if (!isVisible(userId, persona)) {
            throw ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build();
        }
        return persona;
    }

    private static boolean isVisible(final String userId, final PersonaRecord persona) {
        return persona.status() == PersonaStatus.PUBLISHED || persona.contributorIds().contains(userId);
    }

    private static PersonaRecord withStatus(final PersonaRecord current, final PersonaStatus status) {
        return new PersonaRecord(current.id(), current.name(), current.summary(), current.instructions(),
                current.policy(), current.tags(), current.ownerId(), current.contributorIds(), status,
                current.version() + 1, current.createdAt(), System.currentTimeMillis(), current.systemOwned());
    }

    private static List<String> tags(final List<String> values) {
        if (values == null) return List.of();
        return values.stream().map(String::trim).map(String::toLowerCase).filter(value -> !value.isBlank())
                .distinct().toList();
    }

    private static PersonaResponse response(final PersonaRecord persona) {
        final var policy = persona.policy() == null
                ? normalize(new PersonaPolicy(POLICY_VERSION, persona.instructions(), List.of(), List.of(), List.of()))
                : normalize(persona.policy());
        return new PersonaResponse(persona.id(), persona.name(), persona.summary(), yaml(policy), policy,
                persona.tags(), persona.ownerId(), persona.contributorIds(), persona.status(),
                persona.systemOwned(),
                persona.version(), persona.createdAt(), persona.updatedAt());
    }

    private static List<String> contributors(final String creatorId, final List<String> values) {
        return contributors(java.util.stream.Stream.concat(java.util.stream.Stream.of(creatorId),
                values == null ? java.util.stream.Stream.empty() : values.stream()).toList());
    }

    private static List<String> contributors(final List<String> values) {
        final var contributors = values.stream().map(value -> required(value, 128, "Contributor ID")).distinct()
                .toList();
        valid(!contributors.isEmpty(), "at least one contributor is required");
        return contributors;
    }

    private static PersonaPolicy normalize(final PersonaPolicy policy) {
        valid(policy != null, "policy is required");
        valid(policy.version() == POLICY_VERSION, "policy version must be " + POLICY_VERSION);
        final var guidance = optional(policy.guidance(), 2_000, "Guidance");
        maxEntries(policy.rules(), "rules");
        maxEntries(policy.prerequisites(), "prerequisites");
        maxEntries(policy.ignore(), "exclusions");
        final Set<String> ids = new LinkedHashSet<>();
        final var rules = new java.util.ArrayList<PersonaRule>();
        for (int i = 0; i < policy.rules().size(); i++) {
            final var rule = policy.rules().get(i);
            final var label = "Rule " + (i + 1);
            valid(rule != null, label + " is empty");
            rules.add(new PersonaRule(id(rule.id(), ids, label),
                    required(rule.requirement(), 500, label + " requirement")));
        }
        final var prerequisites = new java.util.ArrayList<PersonaPrerequisite>();
        for (int i = 0; i < policy.prerequisites().size(); i++) {
            final var prerequisite = policy.prerequisites().get(i);
            final var label = "Prerequisite " + (i + 1);
            valid(prerequisite != null, label + " is empty");
            prerequisites.add(new PersonaPrerequisite(id(prerequisite.id(), ids, label),
                    required(prerequisite.appliesWhen(), 500, label + " 'applies when'"),
                    required(prerequisite.requirement(), 500, label + " requirement")));
        }
        final var ignore = new java.util.ArrayList<String>();
        for (int i = 0; i < policy.ignore().size(); i++) {
            ignore.add(required(policy.ignore().get(i), 500, "Exclusion " + (i + 1)));
        }
        valid(!guidance.isBlank() || !rules.isEmpty() || !prerequisites.isEmpty() || !ignore.isEmpty(),
                "add guidance or at least one rule, prerequisite, or exclusion");
        final var normalized = new PersonaPolicy(POLICY_VERSION, guidance, rules, prerequisites,
                ignore.stream().distinct().toList());
        final var length = yaml(normalized).length();
        valid(length <= MAX_POLICY_YAML_LENGTH, "policy is too large (" + length + " characters, maximum "
                + MAX_POLICY_YAML_LENGTH + " including guidance, rules, prerequisites and exclusions)");
        return normalized;
    }

    private static void maxEntries(final List<?> entries, final String label) {
        valid(entries.size() <= MAX_ENTRIES, "at most " + MAX_ENTRIES + " " + label + " are allowed");
    }

    private static String id(final String value, final Set<String> ids, final String label) {
        final var id = required(value, 128, label + " ID");
        valid(RULE_ID.matcher(id).matches(), label + " ID '" + id
                + "' must start with a letter or digit and contain only letters, digits, '.', '_' or '-' (no spaces)");
        valid(ids.add(id), label + " ID '" + id + "' is already used by another rule or prerequisite");
        return id;
    }

    private static String required(final String value, final int maximum, final String label) {
        final var normalized = optional(value, maximum, label);
        valid(!normalized.isBlank(), label + " is required");
        return normalized;
    }

    private static String optional(final String value, final int maximum, final String label) {
        final var normalized = value == null ? "" : value.trim();
        valid(normalized.length() <= maximum,
                label + " must be at most " + maximum + " characters (got " + normalized.length() + ")");
        return normalized;
    }

    private static String yaml(final PersonaPolicy policy) {
        final var yaml = new StringBuilder("version: 1\n");
        if (!policy.guidance().isBlank()) {
            yaml.append("\nguidance: |-\n");
            block(yaml, policy.guidance(), 2);
        }
        if (!policy.rules().isEmpty()) {
            yaml.append("\nrules:\n");
            policy.rules().forEach(rule -> {
                yaml.append("  - id: ").append(rule.id()).append("\n    requirement: |-\n");
                block(yaml, rule.requirement(), 6);
            });
        }
        if (!policy.prerequisites().isEmpty()) {
            yaml.append("\nprerequisites:\n");
            policy.prerequisites().forEach(prerequisite -> {
                yaml.append("  - id: ").append(prerequisite.id()).append("\n    applies_when: |-\n");
                block(yaml, prerequisite.appliesWhen(), 6);
                yaml.append("    requirement: |-\n");
                block(yaml, prerequisite.requirement(), 6);
            });
        }
        if (!policy.ignore().isEmpty()) {
            yaml.append("\nignore:\n");
            policy.ignore().forEach(value -> {
                yaml.append("  - |-\n");
                block(yaml, value, 4);
            });
        }
        return yaml.toString();
    }

    private static void block(final StringBuilder yaml, final String value, final int indentation) {
        final var prefix = " ".repeat(indentation);
        value.replace("\r\n", "\n").replace('\r', '\n').lines()
                .forEach(line -> yaml.append(prefix).append(line).append('\n'));
    }

    private static void valid(final boolean condition, final String reason) {
        if (!condition) {
            throw ArnoldError.raise(ArnoldErrorCode.INVALID_PERSONA).context(Map.of("reason", reason)).build();
        }
    }

    private static void conflict() {
        throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }
}
