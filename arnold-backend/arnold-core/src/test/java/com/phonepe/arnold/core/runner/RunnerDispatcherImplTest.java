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
import com.phonepe.arnold.core.services.RunnerDispatcher;
import com.phonepe.arnold.core.services.copilot.CopilotExecutionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

class RunnerDispatcherImplTest {
    private static final String PR_1 = "https://github.com/acme/api/pull/1";
    private static final String PR_2 = "https://github.com/acme/api/pull/2";
    private static final String PR_3 = "https://github.com/other/web/pull/3";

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
    void testSubmit_shouldMintOneTokenPerRepository_whenGroupHasGitHubMembers() {
        when(github.installationTokenForPullRequest(PR_1)).thenReturn(Optional.of("token-api"));
        when(github.installationTokenForPullRequest(PR_3)).thenReturn(Optional.of("token-web"));

        dispatcher.submit(Map.of("WORKFLOW", "group_review",
                RunnerDispatcher.GROUP_PULL_REQUESTS, "10=" + PR_1 + "\n10=" + PR_2 + "\n20=" + PR_3));

        final var variables = submitted();
        assertEquals("{\"10\":\"token-api\",\"20\":\"token-web\"}", variables.get(RunnerDispatcherImpl.SCM_GITHUB_TOKENS));
        assertFalse(variables.containsKey(RunnerDispatcher.GROUP_PULL_REQUESTS));
        verify(github, never()).installationTokenForPullRequest(PR_2);
    }

    @Test
    void testSubmit_shouldSkipRepository_whenTokenCannotBeMinted() {
        when(github.installationTokenForPullRequest(PR_1)).thenThrow(new IllegalStateException("not installed"));
        when(github.installationTokenForPullRequest(PR_3)).thenReturn(Optional.of("token-web"));

        dispatcher.submit(Map.of(RunnerDispatcher.GROUP_PULL_REQUESTS, "10=" + PR_1 + "\n20=" + PR_3));

        assertEquals("{\"20\":\"token-web\"}", submitted().get(RunnerDispatcherImpl.SCM_GITHUB_TOKENS));
    }

    @Test
    void testSubmit_shouldNotAddTokens_whenJobHasNoGroupPullRequests() {
        dispatcher.submit(Map.of("WORKFLOW", "group_review"));

        assertFalse(submitted().containsKey(RunnerDispatcherImpl.SCM_GITHUB_TOKENS));
    }
}
