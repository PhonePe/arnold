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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.hash.Hashing;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.persona.ReviewPersonaSnapshot;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.services.PersonaService;
import com.phonepe.arnold.models.analysis.PersonaSelection;
import com.phonepe.arnold.models.analysis.PersonaSelection.Pass;
import com.phonepe.arnold.models.analysis.PersonaSelection.Reviewer;
import com.phonepe.arnold.models.persona.PersonaResponse;
import com.phonepe.arnold.models.persona.PersonaStatus;
import lombok.AllArgsConstructor;

import javax.inject.Inject;
import java.util.*;

@AllArgsConstructor(onConstructor_ = @Inject)
public class PersonaSelectionResolver {
    private final PersonaSubscriptionService subscriptions;
    private final PersonaService personas;
    private final ArnoldCoreConfiguration config;
    private final ObjectMapper mapper;

    public record Resolved(PersonaSelection selection, List<ReviewPersonaSnapshot> definitions) { }

    public Resolved resolve(String user, List<ChangeRequestRecord> changes, boolean group,
                            List<String> manualIds, List<String> excludedIds) {
        final var manual = normalizedIds(manualIds);
        final var limits = config.getPersonaSubscriptions();
        if (manual.size() > limits.getMaxManualPicks()) {
            throw ArnoldError.raise(ArnoldErrorCode.INVALID_PERSONA)
                    .context(Map.of("reason", "Select at most %d manual personas.".formatted(limits.getMaxManualPicks()))).build();
        }
        if (new HashSet<>(manual).size() != manual.size()) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).build();
        }
        final var excluded = normalizedExclusions(excludedIds);
        final var manualSet = Set.copyOf(manual);
        final var excludedSet = Set.copyOf(excluded);
        final var warnings = new ArrayList<String>();
        final var memberships = subscriptions.sources(user, changes, warnings);
        final var scopes = new LinkedHashMap<String, Map<String, List<String>>>();
        changes.forEach(change -> scopes.put(change.id(), memberships.getOrDefault(change.id(), Map.of())));
        if (group) {
            final var personal = new TreeMap<String, List<String>>();
            scopes.values().iterator().next().forEach((id, labels) -> {
                if (labels.contains("personal")) personal.put(id, List.of("personal"));
            });
            scopes.put("combined", personal);
        }
        final var definitions = new TreeMap<String, PersonaResponse>();
        manual.forEach(id -> definitions.put(id, personas.get(user, id)));
        scopes.values().stream().flatMap(s -> s.keySet().stream()).distinct().filter(id -> !definitions.containsKey(id))
                .forEach(id -> {
                    try {
                        final var p = personas.get(user, id);
                        if (p.status() == PersonaStatus.PUBLISHED) definitions.put(id, p);
                    } catch (ArnoldError error) {
                        if (error.getErrorCode() != ArnoldErrorCode.NOT_FOUND_ERROR) throw error;
                    }
                });
        final var passes = new ArrayList<Pass>();
        final var refs = new TreeMap<String, List<List<Object>>>();
        final var effective = new TreeMap<String, ReviewPersonaSnapshot>();
        final var violations = new ArrayList<String>();
        scopes.forEach((passId, scope) -> {
            final var reviewers = new ArrayList<Reviewer>();
            final var inputs = new ArrayList<List<Object>>();
            final var candidates = new TreeSet<>(manual);
            candidates.addAll(scope.keySet());
            for (final var id : candidates) {
                final var p = definitions.get(id);
                if (p == null) continue;
                final var sources = new ArrayList<String>();
                if (manualSet.contains(id)) sources.add("manual");
                if (p.status() == PersonaStatus.PUBLISHED) sources.addAll(scope.getOrDefault(id, List.of()));
                if (sources.isEmpty()) continue;
                final var skipped = excludedSet.contains(id) && !manualSet.contains(id);
                reviewers.add(new Reviewer(id, p.name(), p.version(), List.copyOf(sources), skipped));
                inputs.add(List.of(id, p.version(), sources.stream().sorted().toList(), skipped));
                if (!skipped) {
                    effective.putIfAbsent(id, new ReviewPersonaSnapshot(id, p.name(), p.instructions(), p.version()));
                }
            }
            refs.put(passId, inputs);
            final var count = (int) reviewers.stream().filter(reviewer -> !reviewer.excluded()).count();
            passes.add(new Pass(passId, reviewers, count, limits.getMaxPerPass()));
            if (count > limits.getMaxPerPass()) violations.add(
                    "%s has %d personas; limit %d.".formatted(passId, count, limits.getMaxPerPass()));
        });
        final var total = passes.stream().mapToInt(Pass::count).sum();
        if (group && total > limits.getMaxGroupAssignments()) violations.add(
                "%d specialist assignments; group limit %d.".formatted(total, limits.getMaxGroupAssignments()));
        if (!compatible(passes)) violations.add("The configured runner does not support this selection. Upgrade the runner or reduce the selection.");
        final var selection = new PersonaSelection(manual, excluded, digest(List.of(manual, excluded, refs)), List.copyOf(passes), total,
                group ? limits.getMaxGroupAssignments() : limits.getMaxPerPass(), List.copyOf(violations), limits.getMaxManualPicks(),
                warnings);
        return new Resolved(selection, List.copyOf(effective.values()));
    }

    public boolean compatible(PersonaSelection selection) {
        return selection == null || compatible(selection.passes());
    }

    public static List<String> normalizedIds(List<String> ids) {
        return ids == null ? List.of() : ids.stream().sorted().toList();
    }

    public static List<String> normalizedExclusions(List<String> ids) {
        return normalizedIds(ids).stream().distinct().toList();
    }

    private boolean compatible(List<Pass> passes) {
        if (config.getRunner() != null && config.getRunner().isSupportsResolvedPersonas()) return true;
        // Legacy runners apply the same <=3 reviewers to every pass.
        return passes.stream().allMatch(p -> p.count() <= 3)
                && passes.stream().map(Pass::effectiveIds).distinct().limit(2).count() <= 1;
    }

    public static void checkDigest(PersonaSelection selection, String expectedDigest) {
        if (expectedDigest != null && !expectedDigest.equals(selection.selectionDigest())) {
            throw ArnoldError.raise(ArnoldErrorCode.ANALYSIS_NOT_ALLOWED)
                    .context(Map.of("reason", "Persona selection changed. Review the refreshed preview."))
                    .details(Map.of("preview", selection)).build();
        }
    }

    public static void validate(PersonaSelection selection) {
        if (!selection.violations().isEmpty()) throw ArnoldError.raise(ArnoldErrorCode.INVALID_PERSONA)
                .context(Map.of("reason", String.join(" ", selection.violations())))
                .details(Map.of("preview", selection)).build();
    }

    public String digest(Object value) {
        try {
            return Hashing.sha256().hashBytes(mapper.writeValueAsBytes(value)).toString();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot fingerprint analysis settings", e);
        }
    }
}
