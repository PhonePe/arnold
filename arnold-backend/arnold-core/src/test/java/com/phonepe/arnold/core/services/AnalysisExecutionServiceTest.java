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

package com.phonepe.arnold.core.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.cluster.ClusterControlRecord;
import com.phonepe.arnold.core.services.copilot.CopilotConnectionService;
import com.phonepe.arnold.core.storage.ClusterControlStore;
import com.phonepe.arnold.core.storage.VersionedValue;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy.ProviderPolicy;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy.ProviderUpdate;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy.UpdateRequest;
import com.phonepe.arnold.models.analysis.ExecutionOptions;
import com.phonepe.arnold.models.analysis.HarnessOption;
import com.phonepe.arnold.models.integration.CopilotConnectionResponse;
import io.dropwizard.jackson.Jackson;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnalysisExecutionServiceTest {
    private static final String POLICY_ID = "setting:execution-models";
    @Test
    void catalogIsScopedToTheConnectedUserAndValidatesTheCurrentModels() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        final var catalog = mock(ModelCatalog.class);
        when(catalog.models()).thenReturn(List.of());
        final var store = mock(ClusterControlStore.class);
        mockPolicyStorage(store, new AtomicReference<>());
        final var service = new AnalysisExecutionService(config, connections, catalog, store, new ObjectMapper());
        when(connections.status("alice")).thenReturn(new CopilotConnectionResponse(true, true, "alice-gh", "connected", null, null));
        when(connections.status("bob")).thenReturn(new CopilotConnectionResponse(true, false, null, "disconnected", null, null));
        when(connections.models("alice")).thenReturn(List.of(new HarnessOption.Model("allowed", "Allowed model", false)));
        assertEquals(List.of("copilot", "opencode"), service.options("alice").stream().map(HarnessOption::id).toList());
        save(service, new ExecutionModelPolicy(new ProviderPolicy(false, List.of("allowed")), null));
        assertEquals("allowed", service.options("alice").get(0).models().get(0).id());
        assertFalse(service.options("alice").get(1).available());
        service.validate("alice", new ExecutionOptions("copilot", "allowed"));
        assertThrows(ArnoldError.class, () -> service.validate("alice", new ExecutionOptions("copilot", "unavailable")));
        assertThrows(ArnoldError.class, () -> service.validate("alice", new ExecutionOptions("opencode", "provider/model")));
        assertFalse(service.options("bob").get(0).available());
        assertTrue(service.options("bob").get(0).models().isEmpty());
        verify(connections, never()).models("bob");
        when(connections.models("alice")).thenReturn(List.of());
        assertThrows(ArnoldError.class, () -> service.validate("alice", new ExecutionOptions("copilot", "allowed")));
        when(connections.models("alice")).thenThrow(ArnoldError.raise(ArnoldErrorCode.CLIENT_FAILURE).build());
        assertFalse(service.options("alice").get(0).available());
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(false);
        clearInvocations(connections);
        assertFalse(service.options("alice").get(0).available());
        verify(connections, never()).models("alice");
    }

    @Test
    void opencodeListsCatalogModelsWithoutUserConnection() {
        final var config = new ArnoldCoreConfiguration();
        config.getOpenCodeConfiguration().setEnabled(true);
        config.getOpenCodeConfiguration().setProvider("gateway");
        config.getOpenCodeConfiguration().setDefaultModel("gateway/gpt-4.1");
        final var catalog = mock(ModelCatalog.class);
        when(catalog.models()).thenReturn(List.of(new ModelCatalog.CatalogModel("gpt-4.1", "GPT 4.1")));
        final var store = mock(ClusterControlStore.class);
        mockPolicyStorage(store, new AtomicReference<>());
        final var service = new AnalysisExecutionService(config, mock(CopilotConnectionService.class), catalog, store, new ObjectMapper());
        save(service, new ExecutionModelPolicy(null, new ProviderPolicy(false, List.of("gateway/gpt-4.1"))));
        final var option = service.options("alice").get(1);
        assertEquals("opencode", option.id());
        assertTrue(option.available());
        assertEquals(List.of("gateway/gpt-4.1"), option.models().stream().map(HarnessOption.Model::id).toList());
        assertTrue(option.models().get(0).isDefault());
        service.validate("alice", new ExecutionOptions("opencode", "gateway/gpt-4.1"));
        assertThrows(ArnoldError.class, () -> service.validate("alice", new ExecutionOptions("opencode", "gateway/unknown")));
        config.getOpenCodeConfiguration().setEnabled(false);
        assertFalse(service.options("alice").get(1).available());
        assertTrue(service.options("alice").get(1).models().isEmpty());
    }

    @Test
    void modelPolicyRequiresApprovalForNewModelsAndKeepsApprovalsWhenProviderIsDisabled() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        config.getOpenCodeConfiguration().setEnabled(true);
        config.getOpenCodeConfiguration().setDefaultModel("openai/DEFAULT");
        final var catalog = mock(ModelCatalog.class);
        when(catalog.models()).thenReturn(List.of(
                new ModelCatalog.CatalogModel("DEFAULT", "Default"),
                new ModelCatalog.CatalogModel("APPROVED", "Approved"),
                new ModelCatalog.CatalogModel("NEW", "New model")));
        final var connections = mock(CopilotConnectionService.class);
        final var approved = new HarnessOption.Model("approved", "Approved", false);
        final var other = new HarnessOption.Model("other", "Other", true);
        when(connections.status(anyString())).thenReturn(new CopilotConnectionResponse(true, true, "gh-user", "connected", null, null));
        when(connections.models("alice")).thenReturn(List.of(other, approved));
        when(connections.models("bob")).thenReturn(List.of(other));
        final var store = mock(ClusterControlStore.class);
        final var persisted = new AtomicReference<ClusterControlRecord>();
        mockPolicyStorage(store, persisted);
        final var admin = new AnalysisExecutionService(config, connections, catalog, store, new ObjectMapper());
        final var service = new AnalysisExecutionService(config, connections, catalog, store, new ObjectMapper());

        assertTrue(service.options("alice").stream().noneMatch(HarnessOption::available));
        assertThrows(ArnoldError.class, () -> service.resolveModel("alice", null));
        final var policy = new ExecutionModelPolicy(new ProviderPolicy(false, List.of("approved")),
                new ProviderPolicy(false, List.of("openai/APPROVED")));
        save(admin, policy);
        assertEquals(policy, service.settings("alice").policy());
        assertEquals(List.of(other, approved), admin.settings("alice").harnesses().get(0).models());
        assertEquals(List.of(approved), service.options("alice").get(0).models());
        assertFalse(service.options("bob").get(0).available());
        assertThrows(ArnoldError.class, () -> service.resolveModel("alice", new ExecutionOptions("copilot", "other")));
        assertThrows(ArnoldError.class, () -> service.resolveModel("alice", new ExecutionOptions("opencode", "openai/NEW")));
        assertThrows(ArnoldError.class, () -> service.resolveModel("alice", null));
        assertEquals("approved", service.resolveModel("alice", new ExecutionOptions("copilot", null)));
        assertEquals("openai/APPROVED", service.resolveModel("alice", new ExecutionOptions("opencode", null)));
        assertThrows(ArnoldError.class, () -> admin.updatePolicy(
                new UpdateRequest(admin.settings("alice").revision(), new ProviderUpdate(false, List.of(), null),
                        new ProviderUpdate(false, List.of("invalid"), null))));
        assertEquals(policy, service.settings("alice").policy());

        final var newModel = new HarnessOption.Model("new-model", "New model", false);
        when(connections.models("bob")).thenReturn(List.of(newModel));
        assertFalse(service.options("bob").get(0).available());
        assertThrows(ArnoldError.class, () -> service.resolveModel("bob", new ExecutionOptions("copilot", "new-model")));
        final var expanded = new ExecutionModelPolicy(new ProviderPolicy(false, List.of("approved", "new-model")),
                new ProviderPolicy(false, List.of("openai/APPROVED", "openai/NEW")));
        save(admin, expanded);
        assertEquals("new-model", service.resolveModel("bob", new ExecutionOptions("copilot", "new-model")));
        assertEquals("openai/NEW", service.resolveModel("alice", new ExecutionOptions("opencode", "openai/NEW")));
        save(admin, new ExecutionModelPolicy(new ProviderPolicy(true, expanded.copilot().enabledModels()), expanded.opencode()));
        assertFalse(service.options("alice").get(0).available());
        assertFalse(service.options("bob").get(0).available());
        assertThrows(ArnoldError.class, () -> service.resolveModel("bob", new ExecutionOptions("copilot", "new-model")));
        save(admin, expanded);
        assertEquals(List.of(newModel), service.options("bob").get(0).models());
    }

    @Test
    void adminDefaultOverridesTheProviderOnlyWhenAvailableAndDoesNotReorderModels() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        final var opus = new HarnessOption.Model("opus", "Opus", true);
        final var neon = new HarnessOption.Model("neon", "Neon", false);
        final var sol = new HarnessOption.Model("sol", "Sol", false);
        final var unapproved = new HarnessOption.Model("unapproved", "Unapproved", false);
        when(connections.status(anyString())).thenReturn(new CopilotConnectionResponse(true, true, "gh-user", "connected", null, null));
        when(connections.models("alice")).thenReturn(List.of(opus, neon, sol, unapproved));
        when(connections.models("bob")).thenReturn(List.of(neon, opus, unapproved));
        when(connections.models("carol")).thenReturn(List.of(unapproved, neon));
        final var store = mock(ClusterControlStore.class);
        mockPolicyStorage(store, new AtomicReference<>());
        final var service = new AnalysisExecutionService(config, connections, mock(ModelCatalog.class), store, Jackson.newObjectMapper());
        final var approved = List.of("sol", "neon", "opus");
        final var policy = new ExecutionModelPolicy(new ProviderPolicy(false, approved, "sol"), null);
        save(service, policy);
        assertEquals(policy, service.settings("alice").policy());
        assertEquals(List.of(new HarnessOption.Model("opus", "Opus", false), neon, new HarnessOption.Model("sol", "Sol", true)),
                service.options("alice").get(0).models());
        assertEquals(List.of(neon, opus), service.options("bob").get(0).models());
        assertEquals(List.of(neon), service.options("carol").get(0).models());
        assertEquals("sol", service.resolveModel("alice", new ExecutionOptions("copilot", null)));
        assertEquals("opus", service.resolveModel("bob", new ExecutionOptions("copilot", null)));
        assertEquals("neon", service.resolveModel("carol", new ExecutionOptions("copilot", null)));
        assertEquals("opus", service.resolveModel("alice", new ExecutionOptions("copilot", "opus")));

        assertThrows(ArnoldError.class, () -> save(service,
                new ExecutionModelPolicy(new ProviderPolicy(false, approved, "unapproved"), null)));
        assertEquals(policy, service.settings("alice").policy());

        save(service, new ExecutionModelPolicy(new ProviderPolicy(false, approved), null));
        assertEquals(List.of(opus, neon, sol), service.options("alice").get(0).models());
    }

    @Test
    void legacyPolicyWritesPreserveAnApprovedDefaultButExplicitNullClearsIt() throws Exception {
        final var store = mock(ClusterControlStore.class);
        mockPolicyStorage(store, new AtomicReference<>());
        final var mapper = Jackson.newObjectMapper();
        final var service = new AnalysisExecutionService(new ArnoldCoreConfiguration(),
                mock(CopilotConnectionService.class), mock(ModelCatalog.class), store, mapper);
        final var approved = List.of("opus", "sol");
        final var policy = new ExecutionModelPolicy(new ProviderPolicy(false, approved, "sol"), null);
        save(service, policy);
        final var legacy = new ProviderUpdate(true, approved);
        assertFalse(mapper.valueToTree(legacy).has("defaultModelId"));
        assertTrue(mapper.valueToTree(new ProviderUpdate(true, approved, null)).path("defaultModelId").isNull());
        final var omitted = """
                {"revision":"%s","copilot":{"disabled":true,"enabledModels":["opus","sol"%s]%s},
                 "opencode":{"disabled":false,"enabledModels":[]}}
                """;
        final var kept = service.updatePolicy(mapper.readValue(
                omitted.formatted(service.settings("alice").revision(), ",\"neon\"", ""), UpdateRequest.class));
        assertEquals(new ProviderPolicy(true, List.of("opus", "sol", "neon"), "sol"), kept.policy().copilot());
        final var cleared = service.updatePolicy(mapper.readValue(
                omitted.formatted(kept.revision(), "", ",\"defaultModelId\":null"), UpdateRequest.class));
        assertNull(cleared.policy().copilot().defaultModelId());

        save(service, policy);
        final var revoked = service.updatePolicy(new UpdateRequest(service.settings("alice").revision(),
                new ProviderUpdate(false, List.of("opus")), new ProviderUpdate(false, List.of())));
        assertNull(revoked.policy().copilot().defaultModelId());
    }

    @Test
    void readsLegacyAllowlistAndPreservesDisabledProviderWithoutGuessingApprovals() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        config.getOpenCodeConfiguration().setEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        when(connections.status("admin")).thenReturn(new CopilotConnectionResponse(true, true, "gh-user", "connected", null, null));
        final var approved = new HarnessOption.Model("approved", "Approved", false);
        final var blocked = new HarnessOption.Model("blocked", "Blocked", true);
        when(connections.models("admin")).thenReturn(List.of(approved, blocked));
        final var catalog = mock(ModelCatalog.class);
        when(catalog.models()).thenReturn(List.of(new ModelCatalog.CatalogModel("AVAILABLE", "Available")));
        final var store = mock(ClusterControlStore.class);
        final var id = "setting:execution-models";
        final var stored = new AtomicReference<>(new ClusterControlRecord(id, "SETTING",
                "{\"copilot\":[null,\"approved\"],\"opencode\":[null]}", null, 0, 1));
        mockPolicyStorage(store, stored);
        final var service = new AnalysisExecutionService(config, connections, catalog, store, Jackson.newObjectMapper());
        final var newModel = new HarnessOption.Model("new", "New", false);

        final var settings = service.settings("admin");
        assertEquals(new ExecutionModelPolicy(new ProviderPolicy(false, List.of("approved")),
                new ProviderPolicy(true, List.of())), settings.policy());
        when(connections.models("admin")).thenReturn(List.of(approved, blocked, newModel));
        assertEquals(List.of(approved), service.options("admin").get(0).models());
        assertFalse(service.options("admin").get(1).available());
        assertThrows(ArnoldError.class, () -> service.resolveModel("admin", new ExecutionOptions("copilot", "new")));
        verify(store, never()).update(any(), any());

        service.updatePolicy(update(settings.revision(), settings.policy()));
        assertEquals(List.of(approved), service.options("admin").get(0).models());
        assertFalse(service.options("admin").get(1).available());

        stored.set(new ClusterControlRecord(id, "SETTING",
                "{\"copilot\":{\"disabled\":false,\"disabledModels\":[\"blocked\"],\"customOrder\":true},"
                        + "\"opencode\":{\"disabled\":true,\"disabledModels\":[]}}", null, 0, 1));
        assertEquals(new ExecutionModelPolicy(new ProviderPolicy(false, List.of()), new ProviderPolicy(true, List.of())),
                service.settings("admin").policy());
        assertFalse(service.options("admin").get(0).available());
    }

    @Test
    void staleEditsCannotRestoreRevokedModels() {
        final var store = mock(ClusterControlStore.class);
        mockPolicyStorage(store, new AtomicReference<>());
        final var service = new AnalysisExecutionService(new ArnoldCoreConfiguration(),
                mock(CopilotConnectionService.class), mock(ModelCatalog.class), store, new ObjectMapper());
        final var empty = new ProviderPolicy(false, List.of());
        final var approved = new ExecutionModelPolicy(empty, new ProviderPolicy(false, List.of("openai/approved")));
        final var revoked = new ExecutionModelPolicy(empty, empty);
        final var initial = service.settings("alice").revision();
        final var first = service.updatePolicy(update(initial, approved));
        assertEquals(ArnoldErrorCode.CONFLICT_ERROR, assertThrows(ArnoldError.class,
                () -> service.updatePolicy(update(initial, revoked))).getErrorCode());

        final var second = service.updatePolicy(update(first.revision(), revoked));
        assertEquals(ArnoldErrorCode.CONFLICT_ERROR, assertThrows(ArnoldError.class,
                () -> service.updatePolicy(update(first.revision(), approved))).getErrorCode());
        assertEquals(revoked, service.settings("alice").policy());
        assertEquals(second.revision(), service.settings("alice").revision());
        verify(store).create(any());
        verify(store).update(any(), eq(1L));

        doThrow(new ConcurrentUpdateException("save raced")).when(store).update(any(), any());
        assertEquals(ArnoldErrorCode.CONFLICT_ERROR, assertThrows(ArnoldError.class,
                () -> service.updatePolicy(update(second.revision(), approved))).getErrorCode());
    }

    @Test
    void preparedSelectionRechecksApprovalWithoutFetchingCatalogAgain() {
        final var config = new ArnoldCoreConfiguration();
        config.getOpenCodeConfiguration().setEnabled(true);
        final var catalog = mock(ModelCatalog.class);
        when(catalog.models()).thenReturn(List.of(new ModelCatalog.CatalogModel("APPROVED", "Approved")));
        final var store = mock(ClusterControlStore.class);
        final var approved = new ClusterControlRecord(POLICY_ID, "SETTING",
                "{\"opencode\":[\"openai/APPROVED\"]}", null, 0, 1);
        when(store.get(POLICY_ID)).thenReturn(Optional.of(approved), Optional.of(approved), Optional.empty());
        final var service = new AnalysisExecutionService(config, mock(CopilotConnectionService.class), catalog, store, new ObjectMapper());
        final var execution = new ExecutionOptions("opencode", null);

        final var selection = service.prepareSelection("alice", execution);
        assertEquals("openai/APPROVED", service.recheckSelection("alice", execution, selection));
        assertThrows(ArnoldError.class, () -> service.recheckSelection("alice", execution, selection));
        verify(catalog).models();
    }

    @Test
    void revokedExplicitModelIsRejectedWithoutLoadingProviderCatalog() {
        final var config = new ArnoldCoreConfiguration();
        config.getOpenCodeConfiguration().setEnabled(true);
        final var catalog = mock(ModelCatalog.class);
        final var store = mock(ClusterControlStore.class);
        when(store.get(POLICY_ID)).thenReturn(Optional.of(new ClusterControlRecord(POLICY_ID, "SETTING",
                "{\"opencode\":[\"openai/other\"]}", null, 0, 1)));
        final var service = new AnalysisExecutionService(config, mock(CopilotConnectionService.class), catalog, store, new ObjectMapper());

        final var error = assertThrows(ArnoldError.class,
                () -> service.resolveModel("alice", new ExecutionOptions("opencode", "openai/revoked")));
        assertTrue(error.getParsedMessage().contains("no longer approved"));
        verifyNoInteractions(catalog);
    }

    private static void save(final AnalysisExecutionService service, final ExecutionModelPolicy policy) {
        service.updatePolicy(update(service.settings("alice").revision(), policy));
    }

    private static UpdateRequest update(final String revision, final ExecutionModelPolicy policy) {
        return new UpdateRequest(revision, providerUpdate(policy.copilot()), providerUpdate(policy.opencode()));
    }

    private static ProviderUpdate providerUpdate(final ProviderPolicy policy) {
        return new ProviderUpdate(policy.disabled(), policy.enabledModels(), policy.defaultModelId());
    }

    private static void mockPolicyStorage(final ClusterControlStore store, final AtomicReference<ClusterControlRecord> persisted) {
        when(store.get(POLICY_ID)).thenAnswer(call -> Optional.ofNullable(persisted.get()));
        when(store.getVersioned(POLICY_ID)).thenAnswer(call -> Optional.ofNullable(persisted.get())
                .map(record -> new VersionedValue<>(record, 1L)));
        doAnswer(call -> { persisted.set(call.getArgument(0)); return null; }).when(store).create(any());
        doAnswer(call -> { persisted.set(call.getArgument(0)); return null; }).when(store).update(any(), any());
    }
}
