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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import com.phonepe.arnold.models.admin.ExecutionModelPolicy.SavedPolicy;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy.UpdateRequest;
import com.phonepe.arnold.models.analysis.ExecutionOptions;
import com.phonepe.arnold.models.analysis.HarnessOption;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Singleton
@Slf4j
@AllArgsConstructor(onConstructor_ = @Inject)
public class AnalysisExecutionService {
    private static final String COPILOT = "copilot";
    private static final String OPENCODE = "opencode";
    private static final String COPILOT_NAME = "GitHub Copilot";
    private static final String OPENCODE_NAME = "OpenCode";
    private static final String POLICY_ID = ClusterControlRecord.settingId("execution-models");
    private static final SavedPolicy INITIAL_POLICY = new SavedPolicy(new ExecutionModelPolicy(null, null), "initial");
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}");
    private final ArnoldCoreConfiguration config;
    private final CopilotConnectionService copilotConnection;
    private final ModelCatalog modelCatalog;
    private final ClusterControlStore store;
    private final ObjectMapper mapper;

    public List<HarnessOption> options(final String user) {
        final var policy = policy();
        return List.of(option(user, true, policy.copilot()), option(user, false, policy.opencode()));
    }

    public ExecutionModelPolicy.Settings settings(final String user) {
        final var saved = store.getVersioned(POLICY_ID).map(this::savedPolicy).orElse(INITIAL_POLICY);
        return new ExecutionModelPolicy.Settings(saved.policy(), List.of(copilotOption(user), opencodeOption()), saved.revision());
    }

    public SavedPolicy updatePolicy(final UpdateRequest request) {
        if (request == null || request.revision() == null || request.revision().isBlank()) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).message("A model policy and revision are required.").build();
        }
        final var current = store.getVersioned(POLICY_ID);
        final var saved = current.map(this::savedPolicy).orElse(INITIAL_POLICY);
        if (!request.revision().equals(saved.revision())) {
            throw policyConflict();
        }
        final var normalized = new ExecutionModelPolicy(
                validatePolicy(COPILOT, request.copilot(), saved.policy().copilot()),
                validatePolicy(OPENCODE, request.opencode(), saved.policy().opencode()));
        final var revision = UUID.randomUUID().toString();
        try {
            final var document = mapper.<ObjectNode>valueToTree(normalized).put("revision", revision);
            final var record = new ClusterControlRecord(POLICY_ID, "SETTING", mapper.writeValueAsString(document),
                    null, 0, System.currentTimeMillis());
            if (current.isEmpty()) store.create(record);
            else store.update(record, current.get().version());
        } catch (ConcurrentUpdateException failure) {
            throw policyConflict();
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not serialize the execution model policy.", failure);
        }
        return new SavedPolicy(normalized, revision);
    }

    private static ArnoldError policyConflict() {
        return ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR)
                .message("The model policy changed. Reload it before making changes.").build();
    }

    public void validate(final String user, final ExecutionOptions execution) {
        resolveModel(user, execution);
    }

    public String resolveModel(final String user, final ExecutionOptions execution) {
        return recheckSelection(user, execution, prepareSelection(user, execution));
    }

    public PreparedSelection prepareSelection(final String user, final ExecutionOptions execution) {
        if (execution == null) {
            throw invalidSelection("Select a provider and an approved model.");
        }
        final boolean copilot = COPILOT.equals(execution.harness());
        if (!copilot && !OPENCODE.equals(execution.harness())) {
            throw invalidSelection("Unknown execution provider.");
        }
        final var provider = providerPolicy(copilot);
        if (execution.model() != null && !provider.disabled()) {
            requireApproved(provider, execution.model());
        }
        final var option = option(user, copilot, provider);
        if (!option.available()) {
            throw invalidSelection(option.message());
        }
        if (execution.model() != null && option.models().stream().noneMatch(model -> model.id().equals(execution.model()))) {
            throw invalidSelection("The selected model is no longer available. Refresh models and select another model.");
        }
        return new PreparedSelection(user, execution, execution.model() != null ? execution.model() : defaultModel(option));
    }

    public String recheckSelection(final String user, final ExecutionOptions execution, final PreparedSelection prepared) {
        if (!prepared.user.equals(user) || !prepared.execution.equals(execution)) {
            throw invalidSelection("The prepared model selection changed.");
        }
        requireApproved(providerPolicy(COPILOT.equals(execution.harness())), prepared.model);
        return prepared.model;
    }

    private ProviderPolicy providerPolicy(final boolean copilot) {
        final var policy = policy();
        return copilot ? policy.copilot() : policy.opencode();
    }

    private static void requireApproved(final ProviderPolicy provider, final String model) {
        if (provider.disabled() || !provider.enabledModels().contains(model)) {
            throw invalidSelection("The selected model is no longer approved. Refresh models and select another model.");
        }
    }

    private static ArnoldError invalidSelection(final String reason) {
        return ArnoldError.raise(ArnoldErrorCode.INVALID_EXECUTION_SELECTION).context(Map.of("reason", reason)).build();
    }

    public static final class PreparedSelection {
        private final String user;
        private final ExecutionOptions execution;
        private final String model;

        private PreparedSelection(final String user, final ExecutionOptions execution, final String model) {
            this.user = user;
            this.execution = execution;
            this.model = model;
        }
    }

    private static String defaultModel(final HarnessOption option) {
        return option.models().stream().filter(HarnessOption.Model::isDefault).map(HarnessOption.Model::id)
                .findFirst().orElseGet(() -> option.models().stream().map(HarnessOption.Model::id).findFirst().orElse(null));
    }

    private ExecutionModelPolicy policy() {
        return store.get(POLICY_ID).map(record -> readPolicy(readDocument(record))).orElse(INITIAL_POLICY.policy());
    }

    private SavedPolicy savedPolicy(final VersionedValue<ClusterControlRecord> record) {
        final var stored = readDocument(record.value());
        return new SavedPolicy(readPolicy(stored), stored.path("revision").asText("legacy-" + record.version()));
    }

    private JsonNode readDocument(final ClusterControlRecord record) {
        try {
            final var stored = mapper.readTree(record.value());
            if (stored == null || !stored.isObject()) {
                throw new IllegalStateException("Invalid execution model policy format.");
            }
            return stored;
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not read the execution model policy.", failure);
        }
    }

    private ExecutionModelPolicy readPolicy(final JsonNode stored) {
        try {
            return new ExecutionModelPolicy(readProvider(stored.path(COPILOT)), readProvider(stored.path(OPENCODE)));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not read the execution model policy.", failure);
        }
    }

    private ProviderPolicy readProvider(final JsonNode value) throws JsonProcessingException {
        if (value.isMissingNode() || value.isNull()) return null;
        if (value.isArray()) {
            final var allowed = new ArrayList<String>();
            for (final var model : value) if (model.isTextual()) allowed.add(model.textValue());
            return new ProviderPolicy(allowed.isEmpty(), allowed);
        }
        return mapper.treeToValue(value, ProviderPolicy.class);
    }

    private static ProviderPolicy validatePolicy(final String harness, final ProviderUpdate policy, final ProviderPolicy saved) {
        if (policy == null || policy.disabled() == null || policy.enabledModels() == null) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR)
                    .message("Provide disabled and enabledModels for " + harness + ".").build();
        }
        for (final var id : policy.enabledModels()) {
            if (id == null || !MODEL_ID.matcher(id).matches() || !new ExecutionOptions(harness, id).isModelCompatible()) {
                throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR)
                        .message("Invalid model ID in the " + harness + " allowlist.").build();
            }
        }
        final var defaultId = policy.hasDefaultModelId() ? policy.defaultModelId() : saved.defaultModelId();
        final boolean approvedDefault = defaultId != null && policy.enabledModels().contains(defaultId);
        if (policy.hasDefaultModelId() && defaultId != null && !approvedDefault) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR)
                    .message("The default model must be approved for " + harness + ".").build();
        }
        return new ProviderPolicy(policy.disabled(), policy.enabledModels().stream().distinct().toList(),
                approvedDefault ? defaultId : null);
    }

    private HarnessOption option(final String user, final boolean copilot, final ProviderPolicy policy) {
        if (policy.disabled() || policy.enabledModels().isEmpty()) {
            return new HarnessOption(copilot ? COPILOT : OPENCODE, copilot ? COPILOT_NAME : OPENCODE_NAME,
                    false, policy.disabled() ? "This provider is disabled by your Arnold administrator."
                            : "No models have been approved for this provider by your Arnold administrator.", List.of());
        }
        final var option = copilot ? copilotOption(user) : opencodeOption();
        if (!option.available()) return option;
        final var approved = new HashSet<>(policy.enabledModels());
        var models = option.models().stream().filter(model -> approved.contains(model.id())).toList();
        final var defaultId = policy.defaultModelId();
        if (defaultId != null && models.stream().anyMatch(model -> defaultId.equals(model.id()))) {
            models = models.stream()
                    .map(model -> new HarnessOption.Model(model.id(), model.name(), defaultId.equals(model.id())))
                    .toList();
        }
        return new HarnessOption(option.id(), option.name(), !models.isEmpty(),
                models.isEmpty() ? "No available models for this provider are allowed by your Arnold administrator." : option.message(), models);
    }

    private HarnessOption copilotOption(final String user) {
        if (!config.getCopilotConfiguration().isEnabled() || !config.getCopilotConfiguration().isJobTokenExchangeEnabled()) {
            return unavailable("Copilot execution is not enabled by your administrator.");
        }
        if (!copilotConnection.status(user).connected()) return unavailable("Connect and verify your Copilot account in Settings.");
        try {
            final var models = copilotConnection.models(user);
            return new HarnessOption(COPILOT, COPILOT_NAME, !models.isEmpty(),
                    models.isEmpty() ? "No available tool-capable Copilot models were returned." : "Models available to your connected Copilot account.", models);
        } catch (ArnoldError failure) {
            log.warn("Copilot models unavailable: errorCode={}", failure.getErrorCode());
            return unavailable("Could not load Copilot models. Retry or check your connection in Settings.");
        }
    }

    private HarnessOption opencodeOption() {
        if (!config.getOpenCodeConfiguration().isEnabled()) {
            return new HarnessOption(OPENCODE, OPENCODE_NAME, false, "OpenCode execution is not enabled by your administrator.", List.of());
        }
        try {
            final var prefix = config.getOpenCodeConfiguration().getProvider() + "/";
            final var defaultModel = config.getOpenCodeConfiguration().getDefaultModel();
            final var models = modelCatalog.models().stream()
                    .map(model -> new HarnessOption.Model(prefix + model.id(), model.name(),
                            defaultModel != null && defaultModel.equals(prefix + model.id())))
                    .toList();
            return new HarnessOption(OPENCODE, OPENCODE_NAME, !models.isEmpty(),
                    models.isEmpty() ? "No models were found in the configured model catalog." : "Models available from the configured model catalog.", models);
        } catch (ArnoldError failure) {
            log.warn("OpenCode models unavailable: errorCode={}", failure.getErrorCode());
            return new HarnessOption(OPENCODE, OPENCODE_NAME, false, "Could not load OpenCode models. Retry later.", List.of());
        }
    }

    private HarnessOption unavailable(final String message) {
        return new HarnessOption(COPILOT, COPILOT_NAME, false, message, List.of());
    }
}
