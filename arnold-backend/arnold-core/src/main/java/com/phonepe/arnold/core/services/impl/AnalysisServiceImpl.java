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

import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.core.model.analysis.PersonaReviewResult;
import com.phonepe.arnold.core.model.review.ReviewEvent;
import com.phonepe.arnold.core.model.review.ReviewEventPayload;
import com.phonepe.arnold.core.model.review.ReviewState;
import com.phonepe.arnold.core.model.review.ReviewStateData;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.core.review.analysis.AnalysisOrchestrator;
import com.phonepe.arnold.core.services.AnalysisService;
import com.phonepe.arnold.core.services.ChangeRequestService;
import com.phonepe.arnold.core.services.LeaderElectionService;
import com.phonepe.arnold.core.services.RunnerDispatcher;
import com.phonepe.arnold.core.statemachine.GuardRejectedException;
import com.phonepe.arnold.core.statemachine.IllegalTransitionException;
import com.phonepe.arnold.core.statemachine.StateInfo;
import com.phonepe.arnold.core.statemachine.StateMachine;
import com.phonepe.arnold.core.statemachine.TransitionEvent;
import com.phonepe.arnold.core.storage.aerospike.AerospikeAnalysisRunStore;
import com.phonepe.arnold.models.analysis.AnalysisResponse;
import com.phonepe.arnold.models.analysis.AnalysisPersonaResponse;
import com.phonepe.arnold.models.analysis.AnalysisStatusResponse;
import com.phonepe.arnold.models.analysis.AnalysisStatusResponse.Outcome;
import com.phonepe.arnold.models.analysis.PersonaCompletionRequest;
import com.phonepe.arnold.models.analysis.PersonaSelection;
import com.phonepe.arnold.models.analysis.ReviewPersonaDefinition;
import com.phonepe.arnold.models.analysis.StartAnalysisRequest;
import com.phonepe.arnold.models.analysis.TokenUsage;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Singleton
public class AnalysisServiceImpl implements AnalysisService {
    private static final List<String> IMPROVE_PERSONAS = List.of("improve");

    private final StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload> stateMachine;
    private final AnalysisOrchestrator orchestrator;
    private final AerospikeAnalysisRunStore runStore;
    private final PersonaSelectionResolver personas;
    private final LeaderElectionService locks;
    private final RunnerDispatcher pipelines;
    private final ChangeRequestService changeRequests;

    @Inject
    public AnalysisServiceImpl(final StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload> stateMachine,
                               final AnalysisOrchestrator orchestrator,
                               final AerospikeAnalysisRunStore runStore,
                               final PersonaSelectionResolver personas, final LeaderElectionService locks,
                               final RunnerDispatcher pipelines,
                               final ChangeRequestService changeRequests) {
        this.stateMachine = stateMachine;
        this.orchestrator = orchestrator;
        this.runStore = runStore;
        this.personas = personas;
        this.locks = locks;
        this.pipelines = pipelines;
        this.changeRequests = changeRequests;
    }

    private ChangeRequestRecord target(final StartAnalysisRequest request, final String userId) {
        if (!IMPROVE_PERSONAS.equals(request.getPersonaIds())) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).build();
        }
        final var changeRequestId = request.getMergeRequestId();
        final var cached = changeRequests.record(changeRequestId)
                .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        final var live = changeRequests.resolve(cached.provider(), cached.webUrl(), userId);
        if (!changeRequestId.equals(live.id())) {
            throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
        }
        final var record = ChangeRequestRecord.fromResponse(live, cached.projectArchived());
        if (!record.isOpen()) {
            throw analysisNotAllowed(record.state());
        }
        return record;
    }

    private PersonaSelectionResolver.Resolved resolve(String userId, StartAnalysisRequest request, ChangeRequestRecord record) {
        return personas.resolve(userId, List.of(record), false, request.getReviewPersonaIds(), request.getExcludedReviewPersonaIds());
    }

    @Override
    public PersonaSelection preview(final StartAnalysisRequest request, final String userId) {
        return resolve(userId, request, target(request, userId)).selection();
    }

    @Override
    public AnalysisResponse start(final StartAnalysisRequest request, final String userId) {
        final var record = target(request, userId);
        final var changeRequestId = request.getMergeRequestId();
        if (request.getSelectionDigest() != null) {
            // A resubmission of the confirmed preview returns its run even if subscriptions changed since it started.
            final var confirmed = fingerprint(request, request.getSelectionDigest(), record);
            final var active = active(changeRequestId)
                    .filter(run -> Objects.equals(run.invokedBy(), userId) && confirmed.equals(run.requestFingerprint()));
            if (active.isPresent()) return response(active.get(), ReviewState.ANALYSING);
        }
        final var resolved = resolve(userId, request, record);
        final var selection = resolved.selection();
        PersonaSelectionResolver.checkDigest(selection, request.getSelectionDigest());
        final var fingerprint = fingerprint(request, selection.selectionDigest(), record);
        final var lockId = "analysis-start:" + changeRequestId;
        final var contender = java.util.UUID.randomUUID().toString();
        if (!locks.acquireOrRenew(lockId, contender, 120_000).leader()) {
            final var active = active(changeRequestId);
            if (active.isPresent()) return existing(active.get(), userId, fingerprint);
            throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
        }
        try {
            if (!selection.violations().isEmpty()) {
                final var active = active(changeRequestId);
                if (active.isPresent()) return existing(active.get(), userId, fingerprint);
                PersonaSelectionResolver.validate(selection);
            }
            return invoke(request, userId, changeRequestId, resolved, fingerprint);
        } finally {
            locks.release(lockId, contender);
        }

    }

    private String fingerprint(StartAnalysisRequest request, String selectionDigest, ChangeRequestRecord record) {
        return personas.digest(java.util.Arrays.asList(request.getPersonaIds(), selectionDigest,
                PersonaSelectionResolver.normalizedIds(request.getReviewPersonaIds()),
                PersonaSelectionResolver.normalizedExclusions(request.getExcludedReviewPersonaIds()),
                request.getRfcUrl(), request.getJiraTickets(), request.getReviewContext(), request.getExecution(),
                record.headSha(), record.targetBranch()));
    }

    private java.util.Optional<AnalysisRun> active(String changeRequestId) {
        return stateMachine.currentState(changeRequestId)
                .filter(current -> current.state() == ReviewState.ANALYSING)
                .map(StateInfo::data).map(ReviewStateData::analysisRunId)
                .flatMap(runStore::get)
                .filter(r -> "running".equals(r.status()) && !orchestrator.isAbandoned(r.id()));
    }

    private AnalysisResponse invoke(StartAnalysisRequest request, String userId, String changeRequestId,
                                    PersonaSelectionResolver.Resolved resolved, String fingerprint) {
        stateMachine.initialize(changeRequestId, StateInfo.of(ReviewState.CREATED, ReviewStateData.initial()));
        final StateInfo<ReviewState, ReviewStateData> state;
        try {
            state = stateMachine.fire(changeRequestId, TransitionEvent.of(ReviewEvent.INVOKE_ANALYSIS,
                    new ReviewEventPayload.InvokeAnalysis(request.getPersonaIds(), userId, request.getRfcUrl(),
                            request.getJiraTickets() == null ? List.of() : request.getJiraTickets(),
                            request.getReviewContext(), resolved.definitions(), fingerprint, request.getExecution(), resolved.selection())));
        } catch (GuardRejectedException rejected) {
            final var currentState = stateMachine.currentState(changeRequestId);
            final var runId = currentState
                    .filter(current -> current.state() == ReviewState.ANALYSING)
                    .map(StateInfo::data).map(ReviewStateData::analysisRunId);
            final var active = runId.flatMap(runStore::get);
            if (active.isPresent()) return existing(active.get(), userId, fingerprint);
            throw runId.map(id -> ArnoldError.raise(ArnoldErrorCode.ANALYSIS_IN_PROGRESS)
                    .details(Map.of("runId", id)).build()).orElseGet(() ->
                    analysisNotAllowed(currentState.map(StateInfo::state).map(Enum::name).orElse(null)));
        } catch (IllegalTransitionException rejected) {
            throw analysisNotAllowed(stateMachine.currentState(changeRequestId)
                    .map(StateInfo::state).map(ReviewState::name).orElse(null));
        }
        return response(run(state.data().analysisRunId()), state.state());
    }

    private AnalysisResponse existing(AnalysisRun active, String userId, String fingerprint) {
        if (Objects.equals(active.invokedBy(), userId) && Objects.equals(active.requestFingerprint(), fingerprint)) {
            return response(active, ReviewState.ANALYSING);
        }
        throw ArnoldError.raise(ArnoldErrorCode.ANALYSIS_IN_PROGRESS).details(Map.of("runId", active.id())).build();
    }

    private static ArnoldError analysisNotAllowed(final String state) {
        final var reason = switch (state == null ? "" : state.toLowerCase(Locale.ROOT)) {
            case "merged" -> "This change request is already merged. Analysis can only be started on open change requests.";
            case "closed" -> "This change request is closed. Reopen it to start an analysis.";
            default -> "An analysis cannot be started for this change request in its current state.";
        };
        return ArnoldError.raise(ArnoldErrorCode.ANALYSIS_NOT_ALLOWED).context(Map.of("reason", reason)).build();
    }

    @Override
    public AnalysisResponse get(final String runId) {
        return responseForRun(run(runId));
    }

    @Override
    public AnalysisStatusResponse status(final String changeRequestId) {
        final var record = changeRequests.record(changeRequestId);
        if (record.isEmpty()) {
            return new AnalysisStatusResponse(false, "UNKNOWN", null, Outcome.NONE);
        }
        final var state = stateMachine.currentState(changeRequestId);
        final var data = state.map(StateInfo::data);
        final var runId = data.map(ReviewStateData::analysisRunId);
        // A rejected dispatch records a failed attempt without advancing the review state.
        final var latest = runStore.list().stream().filter(run -> changeRequestId.equals(run.mergeRequestId()))
                .max(Comparator.comparingLong(AnalysisRun::createdAt).thenComparingLong(AnalysisRun::updatedAt));
        final var outcome = latest.map(run -> Outcome.valueOf(Objects.requireNonNullElse(outcome(run), "RUNNING")))
                .orElseGet(() -> runId.map(id -> data.map(ReviewStateData::analysisOutcome)
                        .map(value -> Outcome.valueOf(value.name())).orElse(Outcome.RUNNING)).orElse(Outcome.NONE));
        return new AnalysisStatusResponse(latest.isPresent() || runId.isPresent(),
                state.map(StateInfo::state).map(Enum::name).orElse("UNKNOWN"), record.get().headSha(), outcome);
    }

    @Override
    public List<AnalysisResponse> list(final String mergeRequestId, final Long before, final int limit) {
        // ponytail: full scan is sufficient at current run volume; add an MR index when history volume requires it.
        return runStore.list().stream()
                .filter(run -> mergeRequestId == null || run.mergeRequestId().equals(mergeRequestId))
                .filter(run -> before == null || run.createdAt() < before)
                .sorted(Comparator.comparingLong(AnalysisRun::createdAt).reversed())
                .limit(Math.max(1, Math.min(limit, 100)))
                .map(this::responseForRun)
                .toList();
    }

    @Override
    public AnalysisResponse completePersona(final PersonaCompletionRequest request) {
        final var outcome = request.getOutcome() == PersonaCompletionRequest.Outcome.SUCCEEDED
                ? PersonaReviewResult.Outcome.SUCCEEDED : PersonaReviewResult.Outcome.FAILED;
        orchestrator.recordPersonaCompletion(request.getMergeRequestId(), new PersonaReviewResult(request.getRunId(),
                request.getPersonaId(), outcome, request.getDetail(), request.getFindings(), request.getUsage()));
        return responseForRun(request.getRunId());
    }

    @Override
    public List<ReviewPersonaDefinition> reviewPersonas(final String runId, final String refs) {
        final var run = run(runId);
        if (!"running".equals(run.status())
                || refs != null && !refs.isBlank() && !refs.equals(ClioAnalysisDispatcher.personaRefs(run.reviewPersonas()))) {
            throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
        }
        return run.reviewPersonas().stream().map(persona -> new ReviewPersonaDefinition(persona.id(), persona.name(),
                persona.instructions(), persona.version())).toList();
    }

    private AnalysisResponse responseForRun(final String runId) {
        return responseForRun(run(runId));
    }

    private AnalysisResponse responseForRun(final AnalysisRun run) {
        final var state = stateMachine.currentState(run.mergeRequestId())
                .map(StateInfo::state)
                .orElse(ReviewState.CREATED);
        return response(run, state);
    }

    private AnalysisRun run(final String runId) {
        return runStore.get(runId)
                .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
    }

    private static String outcome(final AnalysisRun run) {
        if ("failed".equals(run.status())) {
            return "FAILED";
        }
        if ("completed".equals(run.status())) {
            final var successes = run.results().values().stream().filter(PersonaReviewResult::succeeded).count();
            if (!run.results().isEmpty() && successes == 0) {
                return "FAILED";
            }
            return successes == run.personaIds().size() ? "SUCCEEDED" : "PARTIAL";
        }
        return null;
    }

    private AnalysisResponse response(final AnalysisRun run, final ReviewState state) {
        final var outcome = outcome(run);
        final var detail = run.failureDetail() != null ? run.failureDetail() : run.results().values().stream()
                .map(PersonaReviewResult::detail).filter(Objects::nonNull).findFirst().orElse(null);
        final var record = changeRequests.record(run.mergeRequestId()).orElse(null);
        return new AnalysisResponse(run.mergeRequestId(), record == null ? null : record.repositoryPath(),
                record == null ? null : record.webUrl(), record == null ? null : record.title(),
                run.invokedBy(), state.name(), run.id(), run.personaIds(),
                run.status(), run.results().size(), run.pipelineId(), pipelineUrl(run.pipelineId()), outcome, detail,
                run.reviewPersonas().stream()
                .map(persona -> new AnalysisPersonaResponse(persona.id(), persona.name(), persona.version())).toList(),
                run.results().values().stream().flatMap(result -> result.findings().stream()).toList(),
                run.createdAt(), run.updatedAt(), run.execution(),
                TokenUsage.merge(run.results().values().stream().map(PersonaReviewResult::usage).toList()), run.personaSelection());
    }

    private String pipelineUrl(final Long pipelineId) {
        return pipelineId == null ? null : pipelines.jobUrl(pipelineId);
    }
}
