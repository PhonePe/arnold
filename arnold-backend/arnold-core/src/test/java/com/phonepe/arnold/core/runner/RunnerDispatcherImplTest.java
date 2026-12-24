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

package com.phonepe.arnold.core.runner;

import com.phonepe.arnold.core.provider.github.GitHubIntegration;
import com.phonepe.arnold.core.services.copilot.CopilotExecutionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

class RunnerDispatcherImplTest {
    private RunnerBackend backend;
    private GitHubIntegration github;
    private RunnerDispatcherImpl dispatcher;

    @BeforeEach
    void setUp() {
        final var backends = mock(RunnerBackends.class);
        backend = mock(RunnerBackend.class);
        when(backends.get()).thenReturn(backend);
        final var copilot = mock(CopilotExecutionService.class);
        when(copilot.pipelineVariables(anyMap())).thenAnswer(call -> call.getArgument(0));
        github = mock(GitHubIntegration.class);
        dispatcher = new RunnerDispatcherImpl(backends, copilot, github);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> submitted() {
        final ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(backend).submit(captor.capture());
        return captor.getValue();
    }

    @Test
    void testSubmit_shouldNotMintTokensForGroupJob() {
        final var variables = Map.of("WORKFLOW", "group_review", "ARNOLD_RUN_ID", "run", "EXECUTION_ID", "exec");
        dispatcher.submit(variables);
        assertEquals(variables, submitted());
        verifyNoInteractions(github);
    }
}
