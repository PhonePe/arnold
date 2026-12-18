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

import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.core.model.copilot.CopilotExecutionGrant;
import com.phonepe.arnold.core.storage.aerospike.*;
import com.phonepe.arnold.models.integration.CopilotExecutionTokenResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CopilotExecutionServiceTest {
    @Test
    void grantsAreHashedScopedExpiringAndRevocable() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        final var grants = mock(AerospikeCopilotExecutionGrantStore.class);
        final var runs = mock(AerospikeAnalysisRunStore.class);
        final var catalog = mock(com.phonepe.arnold.core.services.AnalysisExecutionService.class);
        final var service = new CopilotExecutionService(config, connections, grants, runs,
                mock(AerospikeGroupAnalysisRunStore.class), mock(AerospikeSmartDiffStore.class), catalog);
        final var run = mock(AnalysisRun.class);
        when(run.id()).thenReturn("run");
        when(run.invokedBy()).thenReturn("alice");
        when(run.createdAt()).thenReturn(System.currentTimeMillis());
        when(run.status()).thenReturn("running");
        when(run.execution()).thenReturn(new com.phonepe.arnold.models.analysis.ExecutionOptions("copilot", "selected-model"));
        when(catalog.resolveModel("alice", run.execution())).thenReturn("selected-model");
        when(runs.get("run")).thenReturn(Optional.of(run));
        when(connections.executionConnectionId("alice")).thenReturn("connection");
        when(connections.executionToken("alice", "connection"))
                .thenReturn(new CopilotExecutionTokenResponse("oauth-secret", null));
        final var variables = service.pipelineVariables(Map.of("WORKFLOW", "improve", "ARNOLD_RUN_ID", "run"), null);
        final var key = variables.get(CopilotExecutionService.KEY_VARIABLE);
        assertEquals(43, key.length());
        assertEquals("copilot", variables.get("CLIO_HARNESS"));
        assertEquals("selected-model", variables.get("CLIO_LLM_MODEL"));
        assertFalse(variables.containsValue("oauth-secret"));
        final var saved = ArgumentCaptor.forClass(CopilotExecutionGrant.class);
        verify(grants).create(saved.capture());
        final var grant = saved.getValue();
        assertEquals(CopilotExecutionService.hash(key), grant.id());
        assertNotEquals(key, grant.id());
        when(grants.get(grant.id())).thenReturn(Optional.of(grant));
        assertEquals("oauth-secret", service.exchange(key).accessToken());
        when(run.status()).thenReturn("completed");
        assertThrows(ArnoldError.class, () -> service.exchange(key));
        when(run.status()).thenReturn("running");
        when(run.invokedBy()).thenReturn("bob");
        assertThrows(ArnoldError.class, () -> service.exchange(key));
        when(run.invokedBy()).thenReturn("alice");
        when(grants.get(grant.id())).thenReturn(Optional.of(new CopilotExecutionGrant(grant.id(), "alice",
                "connection", "improve", "run", "run", 0)));
        assertThrows(ArnoldError.class, () -> service.exchange(key));
        assertThrows(ArnoldError.class, () -> service.exchange("wrong"));
        service.revoke(variables);
        verify(grants).delete(grant.id());
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(false);
        assertThrows(ArnoldError.class, () -> service.exchange(key));
    }
    @Test
    void retriesInvalidateGroupAndSmartDiffKeys() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        final var grants = mock(AerospikeCopilotExecutionGrantStore.class);
        final var groups = mock(AerospikeGroupAnalysisRunStore.class);
        final var stories = mock(AerospikeSmartDiffStore.class);
        final var catalog = mock(com.phonepe.arnold.core.services.AnalysisExecutionService.class);
        final var selection = new com.phonepe.arnold.models.analysis.ExecutionOptions("copilot", "selected-model");
        when(catalog.resolveModel("alice", selection)).thenReturn(selection.model());
        final var service = new CopilotExecutionService(config, connections, grants,
                mock(AerospikeAnalysisRunStore.class), groups, stories, catalog);
        when(connections.executionConnectionId("alice")).thenReturn("connection");
        when(connections.executionToken("alice", "connection"))
                .thenReturn(new CopilotExecutionTokenResponse("token", null));
        final var group = mock(com.phonepe.arnold.core.model.analysis.GroupAnalysisRun.class);
        final var result = mock(com.phonepe.arnold.models.analysis.GroupAnalysisResponse.class);
        when(group.id()).thenReturn("group");
        when(group.invokedBy()).thenReturn("alice");
        when(group.context()).thenReturn(new com.phonepe.arnold.models.analysis.GroupAnalysisResponse.StartRequest(
                null, null, null, null, selection));
        when(group.result()).thenReturn(result);
        when(group.executionStartedAt()).thenReturn(System.currentTimeMillis());
        when(result.executionId()).thenReturn("execution");
        when(result.runStatus()).thenReturn("queued");
        when(groups.get("group")).thenReturn(Optional.of(group));
        final var story = mock(com.phonepe.arnold.core.model.review.SmartDiffRecord.class);
        when(story.execution()).thenReturn(selection);
        when(story.requestedBy()).thenReturn("alice");
        when(story.executionId()).thenReturn("execution");
        when(story.status()).thenReturn("running");
        when(story.updatedAt()).thenReturn(System.currentTimeMillis());
        when(stories.get(com.phonepe.arnold.core.model.review.SmartDiffRecord.key(com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITLAB, 10, 12, "head")))
                .thenReturn(Optional.of(story));
        for (final var variables : java.util.List.of(
                Map.of("WORKFLOW", "group_review", "ARNOLD_RUN_ID", "group", "EXECUTION_ID", "execution"),
                Map.of("WORKFLOW", "smart_diff", "PROJECT_ID", "10", "MR_IID", "12", "EXPECTED_HEAD_SHA", "head",
                        "EXECUTION_ID", "execution", "ARNOLD_COPILOT_OWNER", "alice"))) {
            final var issued = service.pipelineVariables(variables, null);
            assertFalse(issued.containsKey("ARNOLD_COPILOT_OWNER"));
            assertEquals(selection.model(), issued.get("CLIO_LLM_MODEL"));
            final var key = issued.get(CopilotExecutionService.KEY_VARIABLE);
            final var saved = ArgumentCaptor.forClass(CopilotExecutionGrant.class);
            verify(grants, atLeastOnce()).create(saved.capture());
            final var grant = saved.getValue();
            when(grants.get(grant.id())).thenReturn(Optional.of(grant));
            assertEquals("token", service.exchange(key).accessToken());
            if ("group_review".equals(grant.workflow())) when(result.executionId()).thenReturn("retry");
            else when(story.executionId()).thenReturn("retry");
            assertThrows(ArnoldError.class, () -> service.exchange(key));
        }
    }

    @Test
    void explicitOpenCodeSelectionDoesNotIssueCopilotCredentials() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        final var grants = mock(AerospikeCopilotExecutionGrantStore.class);
        final var runs = mock(AerospikeAnalysisRunStore.class);
        final var groups = mock(AerospikeGroupAnalysisRunStore.class);
        final var stories = mock(AerospikeSmartDiffStore.class);
        final var catalog = mock(com.phonepe.arnold.core.services.AnalysisExecutionService.class);
        final var service = new CopilotExecutionService(config, connections, grants, runs, groups, stories, catalog);
        final var selection = new com.phonepe.arnold.models.analysis.ExecutionOptions("opencode", "openai/model");
        when(catalog.resolveModel(any(), eq(selection))).thenReturn(selection.model());
        final var run = mock(AnalysisRun.class);
        when(run.execution()).thenReturn(selection);
        when(runs.get("run")).thenReturn(Optional.of(run));
        final var group = mock(com.phonepe.arnold.core.model.analysis.GroupAnalysisRun.class);
        when(group.context()).thenReturn(new com.phonepe.arnold.models.analysis.GroupAnalysisResponse.StartRequest(
                null, null, null, null, selection));
        when(groups.get("run")).thenReturn(Optional.of(group));
        final var story = mock(com.phonepe.arnold.core.model.review.SmartDiffRecord.class);
        when(story.execution()).thenReturn(selection);
        when(story.requestedBy()).thenReturn("alice");
        when(stories.get(com.phonepe.arnold.core.model.review.SmartDiffRecord.key(com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITLAB, 10, 12, "head")))
                .thenReturn(Optional.of(story));
        for (var enabled : java.util.List.of(true, false)) {
            config.getCopilotConfiguration().setJobTokenExchangeEnabled(enabled);
            for (var input : java.util.List.of(
                    Map.of("WORKFLOW", "improve", "ARNOLD_RUN_ID", "run"),
                    Map.of("WORKFLOW", "group_review", "ARNOLD_RUN_ID", "run"),
                    Map.of("WORKFLOW", "smart_diff", "PROJECT_ID", "10", "MR_IID", "12", "EXPECTED_HEAD_SHA", "head",
                            "EXECUTION_ID", "execution", "ARNOLD_COPILOT_OWNER", "alice"))) {
                final var variables = service.pipelineVariables(input, null);
                assertEquals("opencode", variables.get("CLIO_HARNESS"));
                assertEquals(selection.model(), variables.get("CLIO_OPENCODE_MODEL"));
                assertEquals("true", variables.get("CLIO_DISABLE_FALLBACK"));
                assertFalse(variables.containsKey(CopilotExecutionService.KEY_VARIABLE));
            }
        }
        verifyNoInteractions(connections, grants);
        final var useDefault = new com.phonepe.arnold.models.analysis.ExecutionOptions("opencode", null);
        when(run.execution()).thenReturn(useDefault);
        when(catalog.resolveModel(any(), eq(useDefault))).thenReturn("openai/LLM_ALLOWED");
        assertEquals("openai/LLM_ALLOWED", service.pipelineVariables(
                Map.of("WORKFLOW", "improve", "ARNOLD_RUN_ID", "run"), null).get("CLIO_OPENCODE_MODEL"));
        when(run.execution()).thenReturn(new com.phonepe.arnold.models.analysis.ExecutionOptions("copilot", "model"));
        assertThrows(ArnoldError.class, () -> service.pipelineVariables(Map.of("WORKFLOW", "improve", "ARNOLD_RUN_ID", "run"), null));
        when(catalog.resolveModel(any(), eq(selection))).thenThrow(ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).build());
        assertThrows(ArnoldError.class, () -> service.pipelineVariables(Map.of("WORKFLOW", "smart_diff", "PROJECT_ID", "10",
                "MR_IID", "12", "EXPECTED_HEAD_SHA", "head", "EXECUTION_ID", "execution", "ARNOLD_COPILOT_OWNER", "alice"), null));
    }

    @Test
    void resolvesTheConnectedUsersDefaultModelWhenNoneIsSelected() {
        final var config = new ArnoldCoreConfiguration();
        config.getCopilotConfiguration().setEnabled(true);
        config.getCopilotConfiguration().setJobTokenExchangeEnabled(true);
        final var connections = mock(CopilotConnectionService.class);
        final var grants = mock(AerospikeCopilotExecutionGrantStore.class);
        final var runs = mock(AerospikeAnalysisRunStore.class);
        final var catalog = mock(com.phonepe.arnold.core.services.AnalysisExecutionService.class);
        final var service = new CopilotExecutionService(config, connections, grants, runs,
                mock(AerospikeGroupAnalysisRunStore.class), mock(AerospikeSmartDiffStore.class), catalog);
        final var run = mock(AnalysisRun.class);
        when(run.id()).thenReturn("run");
        when(run.invokedBy()).thenReturn("alice");
        when(run.createdAt()).thenReturn(System.currentTimeMillis());
        when(run.status()).thenReturn("running");
        when(run.execution()).thenReturn(new com.phonepe.arnold.models.analysis.ExecutionOptions("copilot", null));
        when(runs.get("run")).thenReturn(Optional.of(run));
        when(catalog.resolveModel("alice", run.execution())).thenReturn("preferred");
        when(connections.executionConnectionId("alice")).thenReturn("connection");
        when(connections.executionToken("alice", "connection"))
                .thenReturn(new CopilotExecutionTokenResponse("oauth-secret", null));
        final var variables = service.pipelineVariables(Map.of("WORKFLOW", "improve", "ARNOLD_RUN_ID", "run"), null);
        assertEquals("copilot", variables.get("CLIO_HARNESS"));
        assertEquals("preferred", variables.get("CLIO_LLM_MODEL"));
    }

}
