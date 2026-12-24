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

package com.phonepe.arnold.core.services.copilot;
import com.phonepe.arnold.core.services.AnalysisExecutionService;
import com.phonepe.arnold.core.services.AnalysisExecutionService.PreparedSelection;
import com.phonepe.arnold.models.analysis.ExecutionOptions;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.copilot.CopilotExecutionGrant;
import com.phonepe.arnold.core.model.review.SmartDiffRecord;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.core.storage.aerospike.AerospikeAnalysisRunStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeGroupAnalysisRunStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeSmartDiffStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeCopilotExecutionGrantStore;
import com.phonepe.arnold.models.integration.CopilotExecutionTokenResponse;
import javax.inject.Inject;
import javax.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

@Singleton
public class CopilotExecutionService {
    public static final String KEY_VARIABLE = "ARNOLD_COPILOT_KEY";
    private static final Set<String> ACTIVE = Set.of("queued", "running");
    private static final String COPILOT = "copilot";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long TTL = 3 * 60 * 60 * 1000L;
    private static final String OPENCODE = "opencode";
    private static final Set<String> SUPPORTED_HARNESS_SET = Set.of(COPILOT, OPENCODE);
    private final AnalysisExecutionService catalog;
    private final ArnoldCoreConfiguration config;
    private final CopilotConnectionService connections;
    private final AerospikeCopilotExecutionGrantStore grants;
    private final AerospikeAnalysisRunStore analyses;
    private final AerospikeGroupAnalysisRunStore groups;
    private final AerospikeSmartDiffStore stories;

    @Inject
    public CopilotExecutionService(final ArnoldCoreConfiguration config, final CopilotConnectionService connections,
                                  final AerospikeCopilotExecutionGrantStore grants, final AerospikeAnalysisRunStore analyses,
                                  final AerospikeGroupAnalysisRunStore groups, final AerospikeSmartDiffStore stories,
                                  final AnalysisExecutionService catalog) {
        this.catalog = catalog;
        this.config = config;
        this.connections = connections;
        this.grants = grants;
        this.analyses = analyses;
        this.groups = groups;
        this.stories = stories;
    }

    public Map<String, String> pipelineVariables(final Map<String, String> original) {
        return pipelineVariables(original, null);
    }

    public Map<String, String> pipelineVariables(final Map<String, String> original, final PreparedSelection prepared) {
        final var variables = new HashMap<>(original);
        final var owner = variables.remove("ARNOLD_COPILOT_OWNER");
        final var enabled = config.getCopilotConfiguration().isJobTokenExchangeEnabled();
        final var workflow = variables.get("WORKFLOW");
        final var target = resolveTarget(workflow, variables, owner);
        if (target == null) return variables;
        final var user = target.user();
        final var run = target.run();
        final var execution = target.execution();
        final var selection = target.selection();
        if (selection == null) catalog.validate(user, null);
        else if (!applySelection(variables, user, selection, enabled, prepared)) return variables;
        if (!enabled) return variables;
        require(config.getCopilotConfiguration().isEnabled());
        require(user != null && !user.isBlank() && execution != null && !execution.isBlank());
        final var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        final var key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        final var grant = new CopilotExecutionGrant(hash(key), user, connections.executionConnectionId(user),
                workflow, run, execution, System.currentTimeMillis() + TTL);
        require(active(grant));
        grants.create(grant);
        variables.put(KEY_VARIABLE, key);
        variables.put("CLIO_HARNESS", COPILOT);
        return variables;
    }

    private record Target(String user, String run, String execution, ExecutionOptions selection) {
    }

    private Target resolveTarget(final String workflow, final Map<String, String> variables, final String owner) {
        return switch (workflow == null ? "" : workflow) {
            case "improve" -> {
                final var analysis = analyses.get(variables.get("ARNOLD_RUN_ID")).orElseThrow(CopilotExecutionService::denied);
                yield new Target(analysis.invokedBy(), analysis.id(), analysis.id(), analysis.execution());
            }
            case "group_review" -> {
                final var group = groups.get(variables.get("ARNOLD_RUN_ID")).orElseThrow(CopilotExecutionService::denied);
                if (group.publicationOnly()) yield null;
                yield new Target(group.invokedBy(), group.id(), variables.get("EXECUTION_ID"),
                        group.context() == null ? null : group.context().execution());
            }
            case "smart_diff" -> smartDiffTarget(variables, owner);
            default -> null;
        };
    }

    private Target smartDiffTarget(final Map<String, String> variables, final String owner) {
        require(owner != null && !owner.isBlank());
        final var run = SmartDiffRecord.key(VersionControlProviderType.valueOf(variables.getOrDefault("PROVIDER", "GITLAB")),
                Long.parseLong(variables.get("PROJECT_ID")),
                Long.parseLong(variables.get("MR_IID")), variables.get("EXPECTED_HEAD_SHA"));
        final var story = stories.get(run).orElseThrow(CopilotExecutionService::denied);
        ExecutionOptions selection = null;
        if (story.execution() != null) {
            require(owner.equals(story.requestedBy()));
            selection = story.execution();
        }
        return new Target(owner, run, variables.get("EXECUTION_ID"), selection);
    }

    private boolean applySelection(final Map<String, String> variables, final String user,
                                   final ExecutionOptions selection, final boolean enabled, final PreparedSelection prepared) {
        require(SUPPORTED_HARNESS_SET.contains(selection.harness()));
        require(selection.isModelCompatible());
        final var isCopilot = COPILOT.equals(selection.harness());
        final var model = prepared == null ? catalog.resolveModel(user, selection)
                : catalog.recheckSelection(user, selection, prepared);
        require(model == null || model.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}"));
        variables.put("CLIO_HARNESS", selection.harness());
        variables.put("CLIO_DISABLE_FALLBACK", "true");
        if (model != null) variables.put(isCopilot ? "CLIO_LLM_MODEL" : "CLIO_OPENCODE_MODEL", model);
        if (!isCopilot) return false;
        require(enabled);
        return true;
    }

    public CopilotExecutionTokenResponse exchange(final String key) {
        require(config.getCopilotConfiguration().isEnabled() && config.getCopilotConfiguration().isJobTokenExchangeEnabled());
        require(key != null && key.matches("[A-Za-z0-9_-]{43}"));
        final var grant = grants.get(hash(key)).orElseThrow(CopilotExecutionService::denied);
        require(active(grant));
        final var token = connections.executionToken(grant.userId(), grant.connectionId());
        // Refresh may call GitHub; recheck execution state before releasing its credential.
        require(active(grant));
        return token;
    }

    public void revoke(final Map<String, String> variables) {
        final var key = variables.get(KEY_VARIABLE);
        if (key != null) grants.delete(hash(key));
    }

    private boolean active(final CopilotExecutionGrant grant) {
        final var now = System.currentTimeMillis();
        if (grant.expiresAt() <= now) return false;
        return switch (grant.workflow()) {
            case "improve" -> analyses.get(grant.runId()).filter(run -> grant.userId().equals(run.invokedBy())
                    && ACTIVE.contains(run.status()) && now - run.createdAt() < TTL).isPresent();
            case "group_review" -> groups.get(grant.runId()).filter(run -> grant.userId().equals(run.invokedBy())
                    && grant.executionId().equals(run.result().executionId()) && ACTIVE.contains(run.result().runStatus())
                    && now - run.executionStartedAt() < TTL).isPresent();
            case "smart_diff" -> stories.get(grant.runId()).filter(run -> grant.executionId().equals(run.executionId())
                    && ACTIVE.contains(run.status()) && now - run.updatedAt() < 135 * 60 * 1000L).isPresent();
            default -> false;
        };
    }

    static String hash(final String key) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private static void require(final boolean condition) {
        if (!condition) {
            throw denied();
        }
    }

    private static ArnoldError denied() {
        return ArnoldError.raise(ArnoldErrorCode.FORBIDDEN_ERROR).build();
    }
}
