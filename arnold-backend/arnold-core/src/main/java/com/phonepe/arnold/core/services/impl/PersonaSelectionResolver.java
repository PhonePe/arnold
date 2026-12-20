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
        final var manual = manualIds == null ? List.<String>of() : List.copyOf(manualIds);
        final var limits = config.getPersonaSubscriptions();
        if (manual.size() > limits.getMaxManualPicks()) {
            throw ArnoldError.raise(ArnoldErrorCode.INVALID_PERSONA)
                    .context(Map.of("reason", "Select at most %d manual personas.".formatted(limits.getMaxManualPicks()))).build();
        }
        if (new HashSet<>(manual).size() != manual.size()) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).build();
        }
        final var excluded = excludedIds == null ? List.<String>of() : excludedIds.stream().distinct().sorted().toList();
        final var warnings = new ArrayList<String>();
        Map<String, Map<String, List<String>>> found;
        try {
            found = subscriptions.sources(user, changes);
        } catch (ArnoldError error) {
            if (error.getErrorCode() != ArnoldErrorCode.CATALOG_UNAVAILABLE) throw error;
            // Project and namespace defaults need verified ancestry; a forge outage must not block reviews.
            final var personal = new LinkedHashMap<String, List<String>>();
            subscriptions.personal(user).forEach(id -> personal.put(id, List.of("personal")));
            found = new HashMap<>();
            for (final var change : changes) found.put(change.id(), personal);
            warnings.add("Project and namespace subscriptions are unavailable because repository ancestry could not be verified. "
                    + "Only personal subscriptions and manual picks apply.");
        }
        final var memberships = found;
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
            final var versions = new ArrayList<List<Object>>();
            definitions.forEach((id, p) -> {
                final var sources = new ArrayList<String>();
                if (manual.contains(id)) sources.add("manual");
                if (p.status() == PersonaStatus.PUBLISHED) sources.addAll(scope.getOrDefault(id, List.of()));
                if (sources.isEmpty()) return;
                final var skipped = excluded.contains(id) && !manual.contains(id);
                reviewers.add(new Reviewer(id, p.name(), p.version(), List.copyOf(sources), skipped));
                if (!skipped) {
                    versions.add(List.of(id, p.version()));
                    effective.putIfAbsent(id, new ReviewPersonaSnapshot(id, p.name(), p.instructions(), p.version()));
                }
            });
            refs.put(passId, versions);
            passes.add(new Pass(passId, reviewers, versions.size(), limits.getMaxPerPass()));
            if (versions.size() > limits.getMaxPerPass()) violations.add(
                    "%s has %d personas; limit %d.".formatted(passId, versions.size(), limits.getMaxPerPass()));
        });
        final var total = passes.stream().mapToInt(Pass::count).sum();
        if (group && total > limits.getMaxGroupAssignments()) violations.add(
                "%d specialist assignments; group limit %d.".formatted(total, limits.getMaxGroupAssignments()));
        if (!compatible(passes)) violations.add("The configured runner does not support this selection. Upgrade the runner or reduce the selection.");
        final var selection = new PersonaSelection(manual, excluded, digest(refs), List.copyOf(passes), total,
                group ? limits.getMaxGroupAssignments() : limits.getMaxPerPass(), List.copyOf(violations), limits.getMaxManualPicks(),
                warnings);
        return new Resolved(selection, List.copyOf(effective.values()));
    }

    public boolean compatible(PersonaSelection selection) {
        return selection == null || compatible(selection.passes());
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
