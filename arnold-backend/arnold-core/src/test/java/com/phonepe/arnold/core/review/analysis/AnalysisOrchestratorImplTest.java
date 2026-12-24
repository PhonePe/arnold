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

package com.phonepe.arnold.core.review.analysis;

import com.phonepe.arnold.core.services.impl.ProjectionQueue;
import com.livetheoogway.crudstore.core.Versioned;
import com.phonepe.arnold.core.events.ArnoldSignal;
import com.phonepe.arnold.core.events.ExportEvent;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.core.model.analysis.PersonaReviewResult;
import com.phonepe.arnold.core.model.events.NotificationRequested;
import com.phonepe.arnold.core.model.review.ReviewEvent;
import com.phonepe.arnold.core.model.review.ReviewEventPayload;
import com.phonepe.arnold.core.model.review.ReviewState;
import com.phonepe.arnold.core.model.review.ReviewStateData;
import com.phonepe.arnold.core.services.AnalysisDispatcher;
import com.phonepe.arnold.core.services.AnalysisExecutionService;
import com.phonepe.arnold.core.services.AnalysisExecutionService.PreparedSelection;
import com.phonepe.arnold.models.analysis.ExecutionOptions;
import com.phonepe.arnold.core.statemachine.StateMachine;
import com.phonepe.arnold.core.storage.aerospike.AerospikeAnalysisRunStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnalysisOrchestratorImplTest {
    private final AerospikeAnalysisRunStore runStore = mock(AerospikeAnalysisRunStore.class);
    private final AnalysisDispatcher dispatcher = mock(AnalysisDispatcher.class);
    private final AnalysisExecutionService executions = mock(AnalysisExecutionService.class);
    private final PreparedSelection prepared = mock(PreparedSelection.class);
    private final ExecutionOptions selection = new ExecutionOptions("copilot", "selected-model");
    @SuppressWarnings("unchecked")
    private final StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload> stateMachine =
            mock(StateMachine.class);
    private final AtomicReference<AnalysisRun> stored = new AtomicReference<>();
    private final com.phonepe.arnold.core.events.ArnoldSignalPublisher signals =
            mock(com.phonepe.arnold.core.events.ArnoldSignalPublisher.class);
    private final AnalysisOrchestratorImpl orchestrator = new AnalysisOrchestratorImpl(runStore, dispatcher, executions,
            stateMachine, signals, mock(ProjectionQueue.class));

    @BeforeEach
    void setUp() {
        when(runStore.list()).thenReturn(List.of());
        when(executions.prepareSelection("user-1", selection)).thenReturn(prepared);
        doAnswer(invocation -> {
            stored.set(invocation.getArgument(0));
            return null;
        }).when(runStore).create(any(AnalysisRun.class));
        when(runStore.getWithVersion(anyString())).thenAnswer(invocation ->
                java.util.Optional.of(Versioned.of(stored.get(), 1L)));
        doAnswer(invocation -> {
            stored.set(invocation.getArgument(0));
            return null;
        }).when(runStore).checkAndUpdate(any(AnalysisRun.class), any());
    }

    @Test
    void executionSelectionSurvivesDispatchAndCompletion() {
        orchestrator.startAnalysis("gitlab:42:12", request());
        assertEquals(selection, stored.get().execution());
        assertEquals(request().personaSelection(), stored.get().personaSelection());
        orchestrator.recordPersonaCompletion("gitlab:42:12", new PersonaReviewResult(stored.get().id(), "improve",
                PersonaReviewResult.Outcome.SUCCEEDED, null));
        assertEquals(selection, stored.get().execution());
        assertEquals(request().personaSelection(), stored.get().personaSelection());
    }

    @Test
    void testStartAnalysis_shouldPersistPipelineId_whenDispatchSucceeds() {
        when(dispatcher.dispatch(anyString(), anyString(), anyString(), any(), any(), any(), any(), any())).thenReturn(91L);

        orchestrator.startAnalysis("gitlab:42:12", request());

        assertEquals(91L, stored.get().pipelineId());
        assertEquals("running", stored.get().status());
    }

    @Test
    void testStartAnalysis_shouldFailTimedOutRunAndDispatchNewOne_whenPreviousRunNeverReported() {
        final var stuck = new AnalysisRun("stuck", "gitlab:42:12", List.of("improve"), "user-1", "running", Map.of(), 1, 1);
        stored.set(stuck);
        when(runStore.list()).thenReturn(List.of(stuck));
        final var updates = new java.util.ArrayList<AnalysisRun>();
        doAnswer(invocation -> {
            updates.add(invocation.getArgument(0));
            stored.set(invocation.getArgument(0));
            return null;
        }).when(runStore).checkAndUpdate(any(AnalysisRun.class), any());

        final var runId = orchestrator.startAnalysis("gitlab:42:12", request());

        assertNotEquals("stuck", runId);
        assertEquals("stuck", updates.get(0).id());
        assertEquals("failed", updates.get(0).status());
        verify(dispatcher).dispatch(anyString(), anyString(), anyString(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.same(prepared));
    }

    @Test
    void testOnPipelineFinished_shouldFailRunAndCompleteMachine_whenPipelineFailed() {
        final var run = new AnalysisRun("r1", "gitlab:42:12", List.of("improve"), "user-1", "running", Map.of(), 91L,
                null, List.of(), null, 1, 1);
        stored.set(run);
        when(runStore.list()).thenReturn(List.of(run));

        orchestrator.onPipelineFinished(91L, "failed");

        assertEquals("failed", stored.get().status());
        assertEquals("Clio pipeline failed", stored.get().failureDetail());
        verify(stateMachine).tryFire(anyString(), any());
    }

    @Test
    void testOnPipelineFinished_shouldIgnore_whenPipelineSucceededOrUnknown() {
        final var run = new AnalysisRun("r1", "gitlab:42:12", List.of("improve"), "user-1", "running", Map.of(), 91L,
                null, List.of(), null, 1, 1);
        when(runStore.list()).thenReturn(List.of(run));

        orchestrator.onPipelineFinished(91L, "success");
        orchestrator.onPipelineFinished(92L, "failed");

        verify(runStore, never()).checkAndUpdate(any(AnalysisRun.class), any());
    }

    @Test
    void testIsAbandoned_shouldOnlyReleaseRunsThatCannotComplete() {
        final var now = System.currentTimeMillis();
        when(runStore.get("live")).thenReturn(java.util.Optional.of(
                new AnalysisRun("live", "mr", List.of("improve"), "u", "running", Map.of(), now, now)));
        when(runStore.get("stuck")).thenReturn(java.util.Optional.of(
                new AnalysisRun("stuck", "mr", List.of("improve"), "u", "running", Map.of(), 1, 1)));
        when(runStore.get("failed")).thenReturn(java.util.Optional.of(
                new AnalysisRun("failed", "mr", List.of("improve"), "u", "failed", Map.of(), now, now)));
        when(runStore.get("missing")).thenReturn(java.util.Optional.empty());

        assertFalse(orchestrator.isAbandoned("live"));
        assertTrue(orchestrator.isAbandoned("stuck"));
        assertTrue(orchestrator.isAbandoned("failed"));
        assertTrue(orchestrator.isAbandoned("missing"));
    }

    @Test
    void testStartAnalysis_shouldMarkRunFailed_whenDispatchFails() {
        when(dispatcher.dispatch(anyString(), anyString(), anyString(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("failure"));

        final var error = assertThrows(ArnoldError.class, () -> orchestrator.startAnalysis("gitlab:42:12",
                new ReviewEventPayload.InvokeAnalysis(List.of("improve"), "user-1")));

        assertEquals(ArnoldErrorCode.ANALYSIS_DISPATCH_FAILED, error.getErrorCode());
        assertEquals("failed", stored.get().status());
        assertEquals("Could not start the Improve runner job", stored.get().failureDetail());
    }

    private ReviewEventPayload.InvokeAnalysis request() {
        return new ReviewEventPayload.InvokeAnalysis(List.of("improve"), "user-1",
                null, List.of(), null, List.of(), "fingerprint", selection,
                new com.phonepe.arnold.models.analysis.PersonaSelection(List.of(), List.of("skipped"), "digest",
                        List.of(), 0, 12, List.of(), 3));
    }

    @Test
    void testRecordPersonaCompletion_shouldNotify_whenExporterFails() {
        stored.set(new AnalysisRun("run", "gitlab:42:12", List.of("improve"), "user-1", "running", Map.of(), 1, 1));
        doThrow(new IllegalStateException("Exporter unavailable")).when(signals).publish(any(ExportEvent.class));

        orchestrator.recordPersonaCompletion("gitlab:42:12",
                new PersonaReviewResult("run", "improve", PersonaReviewResult.Outcome.SUCCEEDED, null));

        assertEquals("completed", stored.get().status());
        verify(signals).publish(any(NotificationRequested.class));
    }

    @Test
    void testRecordPersonaCompletion_shouldRetryNotification_whenDeliveryFailsAfterCompletion() {
        stored.set(new AnalysisRun("run", "gitlab:42:12", List.of("improve"), "user-1", "running", Map.of(), 1, 1));
        final var result = new PersonaReviewResult("run", "improve", PersonaReviewResult.Outcome.SUCCEEDED, null);
        doThrow(new IllegalStateException("Inbox unavailable")).doNothing()
                .when(signals).publish(any(NotificationRequested.class));

        assertThrows(IllegalStateException.class, () -> orchestrator.recordPersonaCompletion("gitlab:42:12", result));
        assertEquals("completed", stored.get().status());
        final var completed = stored.get();
        orchestrator.recordPersonaCompletion("gitlab:42:12", result);

        final var emitted = org.mockito.ArgumentCaptor.forClass(ArnoldSignal.class);
        verify(signals, times(3)).publish(emitted.capture());
        final var events = emitted.getAllValues();
        final var exported = (ExportEvent) events.get(0);
        assertEquals("arnold.analysis.completed", exported.type());
        assertEquals(Map.of("runId", "run"), exported.data());
        assertEquals(((NotificationRequested) events.get(1)).id(), ((NotificationRequested) events.get(2)).id());
        assertEquals(completed, stored.get());
        verify(runStore).checkAndUpdate(any(AnalysisRun.class), any());
        verify(stateMachine).tryFire(anyString(), any());
    }

    @Test
    void testRecordPersonaCompletion_shouldNotNotify_whenDuplicateArrivesBeforeRunCompletes() {
        final var result = new PersonaReviewResult("run", "first", PersonaReviewResult.Outcome.SUCCEEDED, null);
        stored.set(new AnalysisRun("run", "gitlab:42:12", List.of("first", "second"), "user-1", "running",
                Map.of("first", result), 1, 1));

        orchestrator.recordPersonaCompletion("gitlab:42:12", result);

        verifyNoInteractions(signals, stateMachine);
        assertEquals("running", stored.get().status());
    }

    @Test
    void testAttributed_shouldKeepSnapshotPersonasOnly_andUseSnapshotVersion() {
        final var run = new AnalysisRun("run", "gitlab:42:12", List.of("improve"), "user-1", "running", Map.of(),
                null, null, List.of(new com.phonepe.arnold.core.model.persona.ReviewPersonaSnapshot("mamori",
                "Mamori", "Check security.", 3)), null, 1L, 1L);
        final var known = new com.phonepe.arnold.models.analysis.AnalysisFindingResponse("1", "head", "a.java",
                "a.java", 1, "x", "posted", null, "mamori", 1L);
        final var unknown = new com.phonepe.arnold.models.analysis.AnalysisFindingResponse("2", "head", "a.java",
                "a.java", 2, "y", "posted", null, "ghost", 1L);
        final var general = new com.phonepe.arnold.models.analysis.AnalysisFindingResponse("3", "head", "a.java",
                "a.java", 3, "z", "posted", null);

        final var findings = AnalysisOrchestratorImpl.attributed(run, new PersonaReviewResult("run", "improve",
                PersonaReviewResult.Outcome.SUCCEEDED, null, List.of(known, unknown, general))).findings();

        assertEquals("mamori", findings.get(0).personaId());
        assertEquals(3L, findings.get(0).personaVersion());
        assertEquals(null, findings.get(1).personaId());
        assertEquals(null, findings.get(1).personaVersion());
        assertEquals(general, findings.get(2));
    }

    @Test
    void testNotificationBodySummarizesRunOutcome() {
        final var finding = new com.phonepe.arnold.models.analysis.AnalysisFindingResponse("f1", "sha", "a.java",
                null, 1, "body", "posted", null, null, null);
        final var failedFinding = new com.phonepe.arnold.models.analysis.AnalysisFindingResponse("f2", "sha",
                "a.java", null, 2, "body", "failed", null, null, null);
        final var run = new AnalysisRun("run", "gitlab:42:12", List.of("improve", "extra"), "user-1", "completed",
                Map.of("improve", new PersonaReviewResult("run", "improve", PersonaReviewResult.Outcome.SUCCEEDED, null,
                                List.of(finding, finding, failedFinding)),
                        "extra", new PersonaReviewResult("run", "extra", PersonaReviewResult.Outcome.FAILED,
                                "Clio timed out")),
                null, null, List.of(new com.phonepe.arnold.core.model.persona.ReviewPersonaSnapshot("security",
                "Security", "", 1)), null, 0, 125_000);

        assertEquals("gitlab:42:12\n2 comments posted · 1 comment failed to post\nPersonas: Security\nTook 2m 5s"
                + "\nReason: Clio timed out", AnalysisOrchestratorImpl.notificationBody(run, 1));
    }

    @Test
    void testNotificationBodyCallsOutCleanRun() {
        final var run = new AnalysisRun("run", "gitlab:42:12", List.of("improve"), "user-1", "completed",
                Map.of("improve", new PersonaReviewResult("run", "improve", PersonaReviewResult.Outcome.SUCCEEDED,
                        null)), 0, 0);

        assertEquals("gitlab:42:12\nNo issues found", AnalysisOrchestratorImpl.notificationBody(run, 1));
    }
}
