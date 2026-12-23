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

import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.core.model.analysis.PersonaReviewResult;
import com.phonepe.arnold.core.model.review.ReviewEvent;
import com.phonepe.arnold.core.model.review.ReviewEventPayload;
import com.phonepe.arnold.core.model.review.ReviewState;
import com.phonepe.arnold.core.model.review.ReviewStateData;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.models.mergerequest.MergeRequestResponse;
import com.phonepe.arnold.core.review.analysis.AnalysisOrchestrator;
import com.phonepe.arnold.core.services.ChangeRequestService;
import com.phonepe.arnold.core.statemachine.GuardRejectedException;
import com.phonepe.arnold.core.statemachine.IllegalTransitionException;
import com.phonepe.arnold.core.statemachine.StateInfo;
import com.phonepe.arnold.core.statemachine.StateMachine;
import com.phonepe.arnold.core.statemachine.TransitionEvent;
import com.phonepe.arnold.core.storage.aerospike.AerospikeAnalysisRunStore;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.model.persona.ReviewPersonaSnapshot;
import com.phonepe.arnold.models.analysis.AnalysisStatusResponse;
import com.phonepe.arnold.models.analysis.AnalysisStatusResponse.Outcome;
import com.phonepe.arnold.models.analysis.ReviewPersonaDefinition;
import com.phonepe.arnold.models.analysis.StartAnalysisRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnalysisServiceImplTest {
    private static final String CHANGE_ID = "github:42:12";
    private final ChangeRequestService changes = mock(ChangeRequestService.class);
    private final com.phonepe.arnold.core.services.PersonaService personas = mock(com.phonepe.arnold.core.services.PersonaService.class);
    @SuppressWarnings("unchecked")
    private final StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload> stateMachine =
            (StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload>) mock(StateMachine.class);

    private AnalysisServiceImpl service(final AerospikeAnalysisRunStore runStore) {
        final var locks = mock(com.phonepe.arnold.core.services.LeaderElectionService.class);
        when(locks.acquireOrRenew(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(new com.phonepe.arnold.core.services.LeaderElectionService.Leadership(true, "u", Long.MAX_VALUE));
        return new AnalysisServiceImpl(stateMachine, mock(AnalysisOrchestrator.class), runStore,
                PersonaSelectionResolverTest.resolver(personas), locks,
                mock(com.phonepe.arnold.core.services.RunnerDispatcher.class), changes);
    }

    @Test
    void statusShouldDistinguishUntrackedFromTrackedWithoutARun() {
        final var store = mock(AerospikeAnalysisRunStore.class);
        final var service = service(store);
        assertEquals(new AnalysisStatusResponse(false, "UNKNOWN", null, Outcome.NONE), service.status(CHANGE_ID));

        trackChange("open");
        when(changes.record(CHANGE_ID).orElseThrow().headSha()).thenReturn("synced-head");
        assertEquals(new AnalysisStatusResponse(false, "UNKNOWN", "synced-head", Outcome.NONE),
                service.status(CHANGE_ID));
    }

    @Test
    void statusShouldReportOutcomeIndependentlyOfReviewState() {
        final var store = mock(AerospikeAnalysisRunStore.class);
        trackChange("open");
        when(changes.record(CHANGE_ID).orElseThrow().headSha()).thenReturn("synced-head");
        final var data = ReviewStateData.builder().analysisRunId("run").build();
        final var service = service(store);

        when(stateMachine.currentState(CHANGE_ID)).thenReturn(Optional.of(StateInfo.of(ReviewState.ANALYSING, data)));
        assertEquals(Outcome.RUNNING, service.status(CHANGE_ID).outcome());

        final var success = new PersonaReviewResult("run", "improve", PersonaReviewResult.Outcome.SUCCEEDED, null);
        final var failure = new PersonaReviewResult("run", "other", PersonaReviewResult.Outcome.FAILED, null);
        when(stateMachine.currentState(CHANGE_ID)).thenReturn(Optional.of(StateInfo.of(ReviewState.ANALYSED, data)));
        when(store.list()).thenReturn(List.of(new AnalysisRun("run", CHANGE_ID, List.of("improve", "other"),
                "owner", "completed", Map.of("improve", success, "other", failure), 1L, 2L)));
        assertEquals(new AnalysisStatusResponse(true, "ANALYSED", "synced-head", Outcome.PARTIAL),
                service.status(CHANGE_ID));

        when(store.list()).thenReturn(List.of(new AnalysisRun("run", CHANGE_ID, List.of("improve"),
                "owner", "completed", Map.of("improve", success), 1L, 2L)));
        assertEquals(Outcome.SUCCEEDED, service.status(CHANGE_ID).outcome());

        when(store.list()).thenReturn(List.of(
                new AnalysisRun("retry", CHANGE_ID, List.of("improve"), "owner", "failed", Map.of(), 3L, 4L),
                new AnalysisRun("run", CHANGE_ID, List.of("improve"), "owner", "completed", Map.of("improve", success), 1L, 2L)));
        assertEquals(Outcome.FAILED, service.status(CHANGE_ID).outcome());
        when(stateMachine.currentState(CHANGE_ID)).thenReturn(Optional.empty());
        assertEquals(new AnalysisStatusResponse(true, "UNKNOWN", "synced-head", Outcome.FAILED), service.status(CHANGE_ID));
    }

    @Test
    void startShouldRejectMissingAndNonOpenChangesBeforeDispatch() {
        final var service = service(mock(AerospikeAnalysisRunStore.class));
        final var request = request();
        assertEquals(ArnoldErrorCode.NOT_FOUND_ERROR,
                assertThrows(ArnoldError.class, () -> service.start(request, "owner")).getErrorCode());
        for (final var state : List.of("closed", "merged")) {
            trackChange(state);
            final var error = assertThrows(ArnoldError.class, () -> service.start(request, "owner"));
            assertEquals(ArnoldErrorCode.ANALYSIS_NOT_ALLOWED, error.getErrorCode());
            assertTrue(error.getParsedMessage().contains(state));
        }
        verifyNoInteractions(stateMachine);
    }

    @Test
    void previewAndStartShouldCheckLiveAccessBeforeLookingUpAnExistingRun() {
        trackChange("open");
        when(changes.resolve(VersionControlProviderType.GITHUB, "https://github.com/acme/repo/pull/12", "other"))
                .thenThrow(ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        final var store = mock(AerospikeAnalysisRunStore.class);
        final var service = service(store);
        final var request = StartAnalysisRequest.builder().mergeRequestId(CHANGE_ID).personaIds(List.of("improve"))
                .selectionDigest("previous").build();
        assertEquals(ArnoldErrorCode.NOT_FOUND_ERROR,
                assertThrows(ArnoldError.class, () -> service.preview(request, "other")).getErrorCode());
        assertEquals(ArnoldErrorCode.NOT_FOUND_ERROR,
                assertThrows(ArnoldError.class, () -> service.start(request, "other")).getErrorCode());
        verifyNoInteractions(store, stateMachine);
    }

    @Test
    void startShouldExposeActiveRunAndHandleAConcurrentClose() {
        trackChange("open");
        final var store = mock(AerospikeAnalysisRunStore.class);
        final var service = service(store);
        when(stateMachine.fire(eq(CHANGE_ID), org.mockito.ArgumentMatchers.<TransitionEvent<ReviewEvent, ReviewEventPayload>>any()))
                .thenThrow(new GuardRejectedException(CHANGE_ID, ReviewState.ANALYSING, ReviewEvent.INVOKE_ANALYSIS))
                .thenThrow(new IllegalTransitionException(CHANGE_ID, ReviewState.CLOSED, ReviewEvent.INVOKE_ANALYSIS));
        when(stateMachine.currentState(CHANGE_ID))
                .thenReturn(Optional.of(StateInfo.of(ReviewState.ANALYSING,
                        ReviewStateData.builder().analysisRunId("active-run").build())))
                .thenReturn(Optional.of(StateInfo.of(ReviewState.CLOSED, ReviewStateData.initial())));

        final var active = assertThrows(ArnoldError.class, () -> service.start(request(), "owner"));
        assertEquals(ArnoldErrorCode.ANALYSIS_IN_PROGRESS, active.getErrorCode());
        assertEquals("active-run", active.getDetails().get("runId"));
        final var closed = assertThrows(ArnoldError.class, () -> service.start(request(), "owner"));
        assertEquals(ArnoldErrorCode.ANALYSIS_NOT_ALLOWED, closed.getErrorCode());
        assertTrue(closed.getParsedMessage().contains("closed"));
        org.mockito.Mockito.verify(store).get("active-run");
    }

    @Test
    void testStart_shouldGiveGenericRejection_whenThereIsNoActiveRunOrKnownState() {
        trackChange("open");
        final var store = mock(AerospikeAnalysisRunStore.class);
        final var service = service(store);
        when(stateMachine.fire(eq(CHANGE_ID), org.mockito.ArgumentMatchers.<TransitionEvent<ReviewEvent, ReviewEventPayload>>any()))
                .thenThrow(new GuardRejectedException(CHANGE_ID, ReviewState.ANALYSING, ReviewEvent.INVOKE_ANALYSIS))
                .thenThrow(new IllegalTransitionException(CHANGE_ID, ReviewState.CREATED, ReviewEvent.INVOKE_ANALYSIS));
        when(stateMachine.currentState(CHANGE_ID))
                .thenReturn(Optional.of(StateInfo.of(ReviewState.ANALYSING, ReviewStateData.initial())))
                .thenReturn(Optional.empty());

        for (int attempt = 0; attempt < 2; attempt++) {
            final var error = assertThrows(ArnoldError.class, () -> service.start(request(), "owner"));
            assertEquals(ArnoldErrorCode.ANALYSIS_NOT_ALLOWED, error.getErrorCode());
            assertTrue(error.getParsedMessage().contains("cannot be started for this change request in its current state"));
        }
        verifyNoInteractions(store);
    }

    private MergeRequestResponse trackChange(final String state) {
        final var record = mock(ChangeRequestRecord.class);
        final var url = "https://github.com/acme/repo/pull/12";
        when(record.provider()).thenReturn(VersionControlProviderType.GITHUB);
        when(record.webUrl()).thenReturn(url);
        when(changes.record(CHANGE_ID)).thenReturn(Optional.of(record));
        final var live = mock(MergeRequestResponse.class);
        when(live.id()).thenReturn(CHANGE_ID);
        when(live.state()).thenReturn(state);
        when(live.provider()).thenReturn("GITHUB");
        when(changes.resolve(VersionControlProviderType.GITHUB, url, "owner")).thenReturn(live);
        return live;
    }

    private static StartAnalysisRequest request() {
        return StartAnalysisRequest.builder().mergeRequestId(CHANGE_ID).personaIds(List.of("improve")).build();
    }

    @Test
    void testStart_shouldReuseMatchingActiveRunButRejectPolicyAndRevisionChanges() {
        final var change = trackChange("open");
        final var store = mock(AerospikeAnalysisRunStore.class);
        final var service = service(store);
        final var req = StartAnalysisRequest.builder().mergeRequestId(CHANGE_ID).personaIds(List.of("improve"))
                .reviewPersonaIds(List.of("p")).build();
        when(personas.get("owner", "p")).thenReturn(PersonaSelectionResolverTest.persona("p", 1));
        final var preview = service.preview(req, "owner");
        final var state = StateInfo.of(ReviewState.ANALYSING, ReviewStateData.builder().analysisRunId("active").build());
        when(stateMachine.currentState(CHANGE_ID)).thenReturn(Optional.of(state));
        when(stateMachine.fire(eq(CHANGE_ID), org.mockito.ArgumentMatchers.<TransitionEvent<ReviewEvent, ReviewEventPayload>>any()))
                .thenAnswer(call -> {
                    final var event = (TransitionEvent<?, ?>) call.getArgument(1);
                    final var invocation = (ReviewEventPayload.InvokeAnalysis) event.payload();
                    final var run = new AnalysisRun("active", CHANGE_ID, invocation.personaIds(), "owner", "running", Map.of(),
                            null, null, invocation.reviewPersonas(), invocation.requestFingerprint(), 1L, 1L, null,
                            invocation.personaSelection());
                    when(store.get("active")).thenReturn(Optional.of(run));
                    return state;
                }).thenThrow(new GuardRejectedException(CHANGE_ID, ReviewState.ANALYSING, ReviewEvent.INVOKE_ANALYSIS));
        final var started = service.start(req, "owner");
        assertEquals(preview, started.personaSelection());
        assertEquals(started, service.start(req, "owner"));
        when(change.headSha()).thenReturn("next");
        assertEquals("active", assertThrows(ArnoldError.class, () -> service.start(req, "owner")).getDetails().get("runId"));
        when(personas.get("owner", "p")).thenReturn(PersonaSelectionResolverTest.persona("p", 2));
        final var conditional = StartAnalysisRequest.builder().mergeRequestId(CHANGE_ID).personaIds(List.of("improve"))
                .reviewPersonaIds(List.of("p")).selectionDigest(preview.selectionDigest()).build();
        assertEquals(service.preview(req, "owner"), assertThrows(ArnoldError.class,
                () -> service.start(conditional, "owner")).getDetails().get("preview"));
        assertEquals(1, service.get("active").reviewPersonas().get(0).version());
    }

    @Test
    void testStart_shouldReturnConfirmedRun_whenSelectionChangesAfterItStarted() {
        trackChange("open");
        final var store = mock(AerospikeAnalysisRunStore.class);
        final var service = service(store);
        when(personas.get("owner", "p")).thenReturn(PersonaSelectionResolverTest.persona("p", 1));
        final var base = StartAnalysisRequest.builder().mergeRequestId(CHANGE_ID).personaIds(List.of("improve"))
                .reviewPersonaIds(List.of("p")).build();
        final var confirmed = StartAnalysisRequest.builder().mergeRequestId(CHANGE_ID).personaIds(List.of("improve"))
                .reviewPersonaIds(List.of("p")).selectionDigest(service.preview(base, "owner").selectionDigest()).build();
        final var state = StateInfo.of(ReviewState.ANALYSING, ReviewStateData.builder().analysisRunId("active").build());
        when(stateMachine.currentState(CHANGE_ID)).thenReturn(Optional.of(state));
        when(stateMachine.fire(eq(CHANGE_ID), org.mockito.ArgumentMatchers.<TransitionEvent<ReviewEvent, ReviewEventPayload>>any()))
                .thenAnswer(call -> {
                    final var invocation = (ReviewEventPayload.InvokeAnalysis) ((TransitionEvent<?, ?>) call.getArgument(1)).payload();
                    when(store.get("active")).thenReturn(Optional.of(new AnalysisRun("active", CHANGE_ID, invocation.personaIds(),
                            "owner", "running", Map.of(), null, null, invocation.reviewPersonas(),
                            invocation.requestFingerprint(), 1L, 1L, null, invocation.personaSelection())));
                    return state;
                });
        final var started = service.start(confirmed, "owner");

        when(personas.get("owner", "p")).thenReturn(PersonaSelectionResolverTest.persona("p", 2));
        assertEquals(started, service.start(confirmed, "owner"));
        org.mockito.Mockito.verify(stateMachine, org.mockito.Mockito.times(1)).fire(eq(CHANGE_ID), any());
        org.mockito.Mockito.verify(store, org.mockito.Mockito.never()).list();
    }

    @Test
    void testList_shouldReturnAllRuns_newestFirst() {
        final var runStore = mock(AerospikeAnalysisRunStore.class);
        when(runStore.list()).thenReturn(List.of(
                new AnalysisRun("older", "gitlab:42:12", List.of("improve"), "owner", "completed", Map.of(), 1L, 2L),
                new AnalysisRun("other", "gitlab:42:13", List.of("improve"), "other-user", "running", Map.of(), 4L, 4L),
                new AnalysisRun("newer", "gitlab:42:14", List.of("improve"), "owner", "running", Map.of(), 3L, 3L)));

        final var runs = service(runStore).list(null, null, 50);

        assertEquals(List.of("other", "newer", "older"), runs.stream().map(response -> response.runId()).toList());
    }

    @Test
    void testList_shouldScopeToMergeRequest_whenRequested() {
        final var runStore = mock(AerospikeAnalysisRunStore.class);
        when(runStore.list()).thenReturn(List.of(
                new AnalysisRun("mine", "gitlab:42:12", List.of("improve"), "owner", "completed", Map.of(), 1L, 2L),
                new AnalysisRun("theirs", "gitlab:42:12", List.of("improve"), "other-user", "running", Map.of(), 4L, 4L),
                new AnalysisRun("elsewhere", "gitlab:42:13", List.of("improve"), "owner", "running", Map.of(), 3L, 3L)));

        final var runs = service(runStore).list("gitlab:42:12", null, 50);

        assertEquals(List.of("theirs", "mine"), runs.stream().map(response -> response.runId()).toList());
    }

    @Test
    void testGet_shouldReturnRun_whenCallerDidNotInvokeIt() {
        final var runStore = mock(AerospikeAnalysisRunStore.class);
        when(runStore.get("run-1")).thenReturn(Optional.of(new AnalysisRun("run-1", "gitlab:42:12",
                List.of("improve"), "owner", "running", Map.of(), 1L, 1L)));

        assertEquals("run-1", service(runStore).get("run-1").runId());
    }

    @Test
    void testList_shouldHonorBeforeCursorAndLimit() {
        final var runStore = mock(AerospikeAnalysisRunStore.class);
        when(runStore.list()).thenReturn(java.util.stream.LongStream.rangeClosed(1, 10)
                .mapToObj(createdAt -> new AnalysisRun("run-" + createdAt, "gitlab:42:" + createdAt,
                        List.of("improve"), "owner", "completed", Map.of(), createdAt, createdAt))
                .toList());

        final var page = service(runStore).list(null, 8L, 3);

        assertEquals(List.of("run-7", "run-6", "run-5"), page.stream().map(response -> response.runId()).toList());
    }

    @Test
    void testGet_shouldReturnRunFindings_whenPersonaPublishedComments() {
        final var runStore = mock(AerospikeAnalysisRunStore.class);
        final var finding = new com.phonepe.arnold.models.analysis.AnalysisFindingResponse(
                "101", "head", "src/Main.java", "src/Main.java", 12, "Fix this", "posted",
                "https://gitlab.example/project/-/merge_requests/1#note_101");
        final var result = new PersonaReviewResult("run-1", "improve",
                PersonaReviewResult.Outcome.SUCCEEDED, "1 inline suggestion posted", List.of(finding));
        when(runStore.get("run-1")).thenReturn(Optional.of(new AnalysisRun("run-1", "gitlab:42:12",
                List.of("improve"), "owner", "completed", Map.of("improve", result), 1L, 2L)));

        final var response = service(runStore).get("run-1");

        assertEquals(List.of(finding), response.findings());
    }

    @Test
    void testReviewPersonas_shouldServeRunSnapshot_whenRefsMatch() {
        final var runStore = mock(AerospikeAnalysisRunStore.class);
        final var personas = List.of(new ReviewPersonaSnapshot("mamori", "Mamori", "Check security.", 3),
                new ReviewPersonaSnapshot("sai", "Sai", "Check bugs.", 1));
        when(runStore.get("run-1")).thenReturn(Optional.of(new AnalysisRun("run-1", "gitlab:42:12",
                List.of("improve"), "owner", "running", Map.of(), null, null, personas, null, 1L, 2L)));
        when(runStore.get("run-2")).thenReturn(Optional.of(new AnalysisRun("run-2", "gitlab:42:12",
                List.of("improve"), "owner", "completed", Map.of(), null, null, personas, null, 1L, 2L)));
        final var service = service(runStore);

        assertEquals(List.of(new ReviewPersonaDefinition("mamori", "Mamori", "Check security.", 3),
                new ReviewPersonaDefinition("sai", "Sai", "Check bugs.", 1)), service.reviewPersonas("run-1",
                "mamori@3,sai@1"));
        assertEquals(2, service.reviewPersonas("run-1", null).size());
        assertThrows(ArnoldError.class, () -> service.reviewPersonas("run-1", "mamori@2,sai@1"));
        assertThrows(ArnoldError.class, () -> service.reviewPersonas("run-2", null));
    }
}
