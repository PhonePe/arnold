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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.runner.RunnerConfiguration;
import com.phonepe.arnold.core.services.PersonaService;
import com.phonepe.arnold.models.persona.PersonaResponse;
import com.phonepe.arnold.models.persona.PersonaStatus;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class PersonaSelectionResolverTest {
    public static PersonaSelectionResolver resolver(PersonaService personas) {
        return new PersonaSelectionResolver(mock(PersonaSubscriptionService.class), personas,
                new ArnoldCoreConfiguration(), new ObjectMapper());
    }

    public static PersonaResponse persona(String id, long version) {
        return new PersonaResponse(id, id, "", "instructions " + version, null, null, "", null,
                PersonaStatus.PUBLISHED, false, version, 0, 0);
    }

    private final PersonaSubscriptionService subscriptions = mock(PersonaSubscriptionService.class);
    private final PersonaService personas = mock(PersonaService.class);
    private final ArnoldCoreConfiguration config = new ArnoldCoreConfiguration();
    private final PersonaSelectionResolver resolver = new PersonaSelectionResolver(subscriptions, personas, config, new ObjectMapper());

    private static ChangeRequestRecord change(String id) {
        final var record = mock(ChangeRequestRecord.class);
        when(record.id()).thenReturn(id);
        return record;
    }

    @Test
    void testResolve_shouldFreezeOnlyPublishedAutomaticDefinitionsAndKeepManualOverride() {
        final var records = List.of(change("a"), change("b"));
        final var policies = Map.of("a", Map.of("x", List.of("project", "namespace"), "y", List.of("personal"),
                        "draft", List.of("project"), "deleted", List.of("project")),
                "b", Map.of("y", List.of("personal")));
        when(subscriptions.sources("u", records)).thenReturn(policies);
        when(personas.get(eq("u"), anyString())).thenAnswer(call -> persona(call.getArgument(1), 1));
        when(personas.get("u", "draft")).thenReturn(new PersonaResponse("draft", "D", "", "private", null, null,
                "u", null, PersonaStatus.DRAFT, false, 1, 0, 0));
        when(personas.get("u", "deleted")).thenThrow(ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        final var resolved = resolver.resolve("u", records, true, List.of("y"), List.of("y"));
        final var selection = resolved.selection();
        assertEquals(4, selection.assignments());
        assertEquals(List.of("x", "y"), selection.passes().get(0).effectiveIds());
        assertEquals(List.of("manual", "personal"), selection.passes().get(0).reviewers().get(1).sources());
        assertEquals(List.of("y"), selection.passes().get(2).effectiveIds());
        assertFalse(selection.violations().isEmpty()); // legacy runner cannot isolate member-only policies
        verify(personas).get("u", "y");
        final var skipped = resolver.resolve("u", records, true, List.of("y"), List.of("x"));
        assertEquals(3, skipped.selection().assignments());
        assertTrue(skipped.selection().violations().isEmpty());
        assertTrue(skipped.selection().passes().get(0).reviewers().get(0).excluded());
        assertEquals("y", skipped.definitions().get(0).id());
        final var conflict = assertThrows(ArnoldError.class,
                () -> PersonaSelectionResolver.checkDigest(skipped.selection(), selection.selectionDigest()));
        assertEquals(skipped.selection(), conflict.getDetails().get("preview"));
        final var runner = new RunnerConfiguration();
        runner.setSupportsResolvedPersonas(true);
        config.setRunner(runner);
        assertTrue(resolver.compatible(selection));

        when(subscriptions.sources("u", records)).thenReturn(Map.of("a", Map.of("x", List.of("renamed"),
                "y", List.of("personal")), "b", Map.of("y", List.of("personal"))));
        assertEquals(selection.selectionDigest(), resolver.resolve("u", records, true, List.of("y"), null).selection().selectionDigest());
        when(personas.get("u", "x")).thenReturn(persona("x", 2));
        assertNotEquals(selection.selectionDigest(), resolver.resolve("u", records, true, List.of("y"), null).selection().selectionDigest());
        assertEquals(1, resolved.definitions().get(0).version());
    }

    @Test
    void testResolve_shouldFallBackToPersonalSubscriptions_whenCatalogIsUnavailable() {
        final var records = List.of(change("a"));
        when(subscriptions.sources("u", records)).thenThrow(ArnoldError.raise(ArnoldErrorCode.CATALOG_UNAVAILABLE).build());
        when(subscriptions.personal("u")).thenReturn(List.of("y"));
        when(personas.get(eq("u"), anyString())).thenAnswer(call -> persona(call.getArgument(1), 1));
        final var selection = resolver.resolve("u", records, false, List.of("m"), null).selection();
        assertEquals(List.of("m", "y"), selection.passes().get(0).effectiveIds());
        assertEquals(List.of("personal"), selection.passes().get(0).reviewers().get(1).sources());
        assertEquals(1, selection.warnings().size());
        assertTrue(selection.violations().isEmpty());

        doThrow(ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build()).when(subscriptions).sources("u", records);
        assertEquals(ArnoldErrorCode.NOT_FOUND_ERROR, assertThrows(ArnoldError.class,
                () -> resolver.resolve("u", records, false, null, null)).getErrorCode());
    }

    @Test
    void testResolve_shouldApplyConfiguredManualLimitToSingleAndGroupSelections() {
        config.getPersonaSubscriptions().setMaxManualPicks(4);
        config.setRunner(new RunnerConfiguration());
        config.getRunner().setSupportsResolvedPersonas(true);
        when(personas.get(eq("u"), anyString())).thenAnswer(call -> persona(call.getArgument(1), 1));
        for (boolean group : List.of(false, true)) {
            final var records = List.of(change("a"));
            final var fits = resolver.resolve("u", records, group, List.of("a", "b", "c", "d"), null).selection();
            assertEquals(4, fits.manualPickLimit());
            assertTrue(fits.violations().isEmpty());
            assertThrows(ArnoldError.class, () -> resolver.resolve("u", records, group, List.of("a", "b", "c", "d", "e"), null));
        }
    }

    @Test
    void testResolve_shouldEnforceInclusivePassAndGroupLimitsIndependentlyOfManualSlots() {
        final var runner = new RunnerConfiguration();
        runner.setSupportsResolvedPersonas(true);
        config.setRunner(runner);
        final var records = List.of(change("a"), change("b"), change("c"), change("d"));
        final var automatic = new HashMap<String, List<String>>();
        IntStream.range(0, 9).forEach(i -> automatic.put("p" + i, List.of("personal")));
        final var scopes = new HashMap<String, Map<String, List<String>>>();
        records.forEach(r -> scopes.put(r.id(), automatic));
        when(subscriptions.sources("u", records)).thenReturn(scopes);
        when(personas.get(eq("u"), anyString())).thenAnswer(call -> persona(call.getArgument(1), 1));
        final var manual = List.of("m1", "m2", "m3");
        final var fits = resolver.resolve("u", records, true, manual, null).selection();
        assertEquals(60, fits.assignments());
        assertTrue(fits.violations().isEmpty());
        final var more = new HashMap<>(automatic);
        more.put("extra", List.of("project"));
        scopes.put("a", more);
        final var overflow = resolver.resolve("u", records, true, manual, null).selection();
        assertEquals(61, overflow.assignments());
        assertEquals(2, overflow.violations().size());
        assertThrows(ArnoldError.class, () -> PersonaSelectionResolver.validate(overflow));
        assertTrue(resolver.resolve("u", records, true, manual, List.of("extra")).selection().violations().isEmpty());
        assertThrows(ArnoldError.class, () -> resolver.resolve("u", records, true, List.of("1","2","3","4"), null));
    }
}
