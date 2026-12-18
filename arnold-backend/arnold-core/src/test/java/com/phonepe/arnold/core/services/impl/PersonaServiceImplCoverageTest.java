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
import com.livetheoogway.crudstore.core.Versioned;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.persona.PersonaRecord;
import com.phonepe.arnold.core.storage.aerospike.AerospikePersonaStore;
import com.phonepe.arnold.models.persona.CreatePersonaRequest;
import com.phonepe.arnold.models.persona.PersonaPolicy;
import com.phonepe.arnold.models.persona.PersonaRule;
import com.phonepe.arnold.models.persona.PersonaStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PersonaServiceImplCoverageTest {
    private static final String SANJAY = "owner-1";
    private static final String TUSHAR = "owner-2";
    private static final PersonaPolicy POLICY = new PersonaPolicy(1, "Review contracts.", List.of(), List.of(),
            List.of());

    private final AerospikePersonaStore store = mock(AerospikePersonaStore.class);
    private final PersonaServiceImpl service = new PersonaServiceImpl(store, mock(PersonaSubscriptionService.class));

    private static PersonaRecord persona(final String id, final PersonaStatus status, final long version,
                                         final long updatedAt, final String... contributors) {
        return new PersonaRecord(id, "Name " + id, "Summary", "", POLICY, List.of("api"), "owner",
                List.of(contributors), status, version, 1, updatedAt);
    }

    private static void assertCode(final ArnoldErrorCode code, final Runnable action) {
        assertEquals(code, assertThrows(ArnoldError.class, action::run).getErrorCode());
    }

    @Test
    void testList_shouldHideOthersDraftsAndSortByRecency_whenCatalogMixed() {
        when(store.list()).thenReturn(List.of(
                persona("old", PersonaStatus.PUBLISHED, 1, 10, "owner"),
                persona("new", PersonaStatus.PUBLISHED, 1, 20, "owner"),
                persona("mine", PersonaStatus.DRAFT, 1, 30, "user-1"),
                persona("hidden", PersonaStatus.DRAFT, 1, 40, "owner")));

        final var ids = service.list("user-1").stream().map(response -> response.id()).toList();

        assertEquals(List.of("mine", "new", "old"), ids);
    }

    private static PersonaRecord builtIn(final String id, final PersonaStatus status) {
        return new PersonaRecord(id, "Name " + id, "Summary", "", POLICY, List.of(), SANJAY,
                List.of(SANJAY, TUSHAR), status, 1, 0, 0, true);
    }

    @Test
    void testList_shouldServeBuiltInsFromStoreFirst_whenMigrated() {
        when(store.list()).thenReturn(List.of(persona("custom", PersonaStatus.PUBLISHED, 1, 99, "owner"),
                builtIn("netra", PersonaStatus.PUBLISHED)));

        final var personas = service.list("user-1");

        assertEquals(List.of("netra", "custom"), personas.stream().map(response -> response.id()).toList());
        assertTrue(personas.get(0).systemOwned());
        assertEquals(List.of(SANJAY, TUSHAR), personas.get(0).contributorIds());
    }

    @Test
    void testManage_shouldLetContributorUnpublishButNeverDeleteBuiltIn() {
        when(store.getWithVersion("netra")).thenReturn(
                Optional.of(Versioned.of(builtIn("netra", PersonaStatus.PUBLISHED), 1L)));
        when(store.getWithVersion("hayai")).thenReturn(
                Optional.of(Versioned.of(builtIn("hayai", PersonaStatus.DRAFT), 1L)));

        final var response = service.unpublish(TUSHAR, "netra", 1);

        assertEquals(PersonaStatus.DRAFT, response.status());
        assertTrue(response.systemOwned());
        assertCode(ArnoldErrorCode.OPERATION_NOT_ALLOWED, () -> service.delete(SANJAY, "hayai", 1));
        verify(store, never()).delete("hayai");
    }

    @Test
    void testRecord_shouldDefaultSystemOwnedToFalse_whenStoredBeforeMigration() throws Exception {
        final var legacy = "{\"id\":\"p1\",\"name\":\"N\",\"summary\":\"S\",\"instructions\":\"\","
                + "\"tags\":[],\"ownerId\":\"o\",\"contributorIds\":[\"o\"],\"status\":\"DRAFT\","
                + "\"version\":1,\"createdAt\":1,\"updatedAt\":1}";

        final var persona = new com.fasterxml.jackson.databind.ObjectMapper().readValue(legacy, PersonaRecord.class);

        assertEquals("p1", persona.id());
        assertEquals(false, persona.systemOwned());
    }

    @Test
    void testGet_shouldHonorVisibility_whenPersonaIsCustom() {
        when(store.get("draft")).thenReturn(Optional.of(persona("draft", PersonaStatus.DRAFT, 2, 1, "owner")));
        when(store.get("live")).thenReturn(Optional.of(persona("live", PersonaStatus.PUBLISHED, 2, 1, "owner")));
        when(store.get("missing")).thenReturn(Optional.empty());

        assertEquals("draft", service.get("owner", "draft").id());
        assertEquals("live", service.get("stranger", "live").id());
        assertCode(ArnoldErrorCode.NOT_FOUND_ERROR, () -> service.get("stranger", "draft"));
        assertCode(ArnoldErrorCode.NOT_FOUND_ERROR, () -> service.get("stranger", "missing"));
    }

    @Test
    void testGet_shouldDeriveSingleGuidancePolicy_whenStoredRecordHasNoPolicy() {
        final var legacy = new PersonaRecord("legacy", "Legacy", "Old", "Check things.", null, List.of(), "owner",
                List.of("owner"), PersonaStatus.PUBLISHED, 1, 1, 1);
        when(store.get("legacy")).thenReturn(Optional.of(legacy));

        final var response = service.get("owner", "legacy");

        assertEquals("Check things.", response.policy().guidance());
        assertEquals("version: 1\n\nguidance: |-\n  Check things.\n", response.instructions());
    }

    @Test
    void testPublishAndUnpublish_shouldBumpVersionAndFlipStatus_whenVersionMatches() {
        final var stored = persona("p1", PersonaStatus.DRAFT, 3, 1, "user-1");
        when(store.getWithVersion("p1")).thenReturn(Optional.of(Versioned.of(stored, 9L)));

        final var published = service.publish("user-1", "p1", 3);
        final var unpublished = service.unpublish("user-1", "p1", 3);

        assertEquals(PersonaStatus.PUBLISHED, published.status());
        assertEquals(PersonaStatus.DRAFT, unpublished.status());
        assertEquals(4, published.version());
        verify(store, org.mockito.Mockito.times(2)).checkAndUpdate(any(PersonaRecord.class), anyLong());
    }

    @Test
    void testMutate_shouldFail_whenVersionStaleOrConcurrentUpdate() {
        final var stored = persona("p1", PersonaStatus.DRAFT, 3, 1, "user-1");
        when(store.getWithVersion("p1")).thenReturn(Optional.of(Versioned.of(stored, 9L)));

        assertCode(ArnoldErrorCode.CONFLICT_ERROR, () -> service.publish("user-1", "p1", 2));

        doThrow(new ConcurrentUpdateException("stale")).when(store).checkAndUpdate(any(PersonaRecord.class), anyLong());
        assertCode(ArnoldErrorCode.CONFLICT_ERROR, () -> service.publish("user-1", "p1", 3));
    }

    @Test
    void testManage_shouldRejectBuiltInMissingAndNonContributor() {
        when(store.getWithVersion("p1")).thenReturn(
                Optional.of(Versioned.of(persona("p1", PersonaStatus.DRAFT, 1, 1, "owner"), 1L)));
        when(store.getWithVersion("none")).thenReturn(Optional.empty());
        when(store.getWithVersion("netra")).thenReturn(Optional.of(Versioned.of(new PersonaRecord("netra", "Netra",
                "Summary", "", POLICY, List.of(), SANJAY, List.of(SANJAY, TUSHAR), PersonaStatus.PUBLISHED, 1, 0, 0),
                1L)));

        assertCode(ArnoldErrorCode.FORBIDDEN_ERROR, () -> service.publish("user-1", "netra", 1));
        assertCode(ArnoldErrorCode.NOT_FOUND_ERROR, () -> service.publish("user-1", "none", 1));
        assertCode(ArnoldErrorCode.FORBIDDEN_ERROR, () -> service.delete("intruder", "p1", 1));
    }

    @Test
    void testDelete_shouldRemoveOnlyMatchingDraft() {
        when(store.getWithVersion("draft")).thenReturn(
                Optional.of(Versioned.of(persona("draft", PersonaStatus.DRAFT, 2, 1, "user-1"), 1L)));
        when(store.getWithVersion("live")).thenReturn(
                Optional.of(Versioned.of(persona("live", PersonaStatus.PUBLISHED, 2, 1, "user-1"), 1L)));

        assertCode(ArnoldErrorCode.CONFLICT_ERROR, () -> service.delete("user-1", "draft", 1));
        assertCode(ArnoldErrorCode.OPERATION_NOT_ALLOWED, () -> service.delete("user-1", "live", 2));
        service.delete("user-1", "draft", 2);

        verify(store).delete("draft");
        verify(store, never()).delete("live");
    }

    @Test
    void testResolveForAnalysis_shouldSnapshotPersonas_whenIdsValid() {
        when(store.get("netra")).thenReturn(Optional.of(builtIn("netra", PersonaStatus.PUBLISHED)));
        when(store.get("hayai")).thenReturn(Optional.of(builtIn("hayai", PersonaStatus.PUBLISHED)));
        assertTrue(service.resolveForAnalysis("user-1", null).isEmpty());
        assertTrue(service.resolveForAnalysis("user-1", List.of()).isEmpty());

        final var snapshots = service.resolveForAnalysis("user-1", List.of("netra", "hayai"));

        assertEquals(List.of("netra", "hayai"), snapshots.stream().map(snapshot -> snapshot.id()).toList());
        assertEquals(1, snapshots.get(0).version());
    }

    @Test
    void testResolveForAnalysis_shouldRejectDuplicatesAndMoreThanThree() {
        assertCode(ArnoldErrorCode.WRONG_INPUT_ERROR,
                () -> service.resolveForAnalysis("user-1", List.of("netra", "netra")));
        assertCode(ArnoldErrorCode.WRONG_INPUT_ERROR,
                () -> service.resolveForAnalysis("user-1", List.of("netra", "hayai", "kozo", "shinrai")));
    }

    private ArnoldErrorCode createWith(final PersonaPolicy policy, final List<String> contributors) {
        return createError(policy, contributors).getErrorCode();
    }

    private ArnoldError createError(final PersonaPolicy policy, final List<String> contributors) {
        final var request = CreatePersonaRequest.builder().name("N").summary("S").policy(policy)
                .contributorIds(contributors).build();
        return assertThrows(ArnoldError.class, () -> service.create("user-1", request));
    }

    @Test
    void testCreate_shouldRejectInvalidPolicies() {
        final var tooMany = IntStream.range(0, 21).mapToObj(index -> new PersonaRule("r" + index, "x")).toList();
        final var invalid = List.of(
                new PersonaPolicy(2, "g", List.of(), List.of(), List.of()),
                new PersonaPolicy(1, "", List.of(), List.of(), List.of()),
                new PersonaPolicy(1, "g".repeat(2_001), List.of(), List.of(), List.of()),
                new PersonaPolicy(1, "g", tooMany, List.of(), List.of()),
                new PersonaPolicy(1, "g", List.of(new PersonaRule("bad id", "x")), List.of(), List.of()),
                new PersonaPolicy(1, "g", List.of(new PersonaRule("r", " ")), List.of(), List.of()),
                new PersonaPolicy(1, "g", List.of(), List.of(), List.of(" ")));

        invalid.forEach(policy -> assertEquals(ArnoldErrorCode.INVALID_PERSONA, createWith(policy, null)));
        assertEquals(ArnoldErrorCode.INVALID_PERSONA, createWith(null, null));
        assertEquals(ArnoldErrorCode.INVALID_PERSONA, createWith(POLICY, List.of(" ")));
    }

    @Test
    void testCreate_shouldExplainRejection_whenRuleInvalid() {
        assertEquals("Error [3003]: Invalid persona: Rule 1 ID 'bad id' must start with a letter or digit and "
                        + "contain only letters, digits, '.', '_' or '-' (no spaces)",
                createError(new PersonaPolicy(1, "g", List.of(new PersonaRule("bad id", "x")), List.of(),
                        List.of()), null).getParsedMessage());
        assertEquals("Error [3003]: Invalid persona: Rule 2 ID 'r' is already used by another rule or prerequisite",
                createError(new PersonaPolicy(1, "g", List.of(new PersonaRule("r", "x"), new PersonaRule("r", "y")),
                        List.of(), List.of()), null).getParsedMessage());
        assertEquals("Error [3003]: Invalid persona: Rule 1 requirement must be at most 500 characters (got 501)",
                createError(new PersonaPolicy(1, "g", List.of(new PersonaRule("r", "x".repeat(501))), List.of(),
                        List.of()), null).getParsedMessage());
        assertTrue(createError(new PersonaPolicy(1, "g", List.of(new PersonaRule("${reason}", "x")), List.of(),
                List.of()), null).getParsedMessage().contains("'${reason}'"));
    }

    @Test
    void testCreate_shouldRejectPolicy_whenRenderedYamlExceedsLimit() {
        final var rules = IntStream.range(0, 20).mapToObj(index -> new PersonaRule("r" + index, "x".repeat(450)))
                .toList();

        assertTrue(createError(new PersonaPolicy(1, "g".repeat(2_000), rules, List.of(), List.of()), null)
                .getParsedMessage().contains("policy is too large"));
    }
}
