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

import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.events.ArnoldSignalPublisher;
import com.phonepe.arnold.core.events.ExportEvent;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.core.model.analysis.PersonaReviewResult;
import com.phonepe.arnold.core.model.persona.ReviewPersonaSnapshot;
import com.phonepe.arnold.core.model.events.FlowJobUsageReported;
import com.phonepe.arnold.core.model.events.NotificationRequested;
import com.phonepe.arnold.core.model.notification.NotificationType;
import com.phonepe.arnold.core.model.review.AnalysisOutcome;
import com.phonepe.arnold.core.model.review.ReviewEvent;
import com.phonepe.arnold.core.model.review.ReviewEventPayload;
import com.phonepe.arnold.core.model.review.ReviewState;
import com.phonepe.arnold.core.model.review.ReviewStateData;
import com.phonepe.arnold.core.services.AnalysisDispatcher;
import com.phonepe.arnold.core.services.AnalysisExecutionService;
import com.phonepe.arnold.core.statemachine.StateMachine;
import com.phonepe.arnold.core.statemachine.TransitionEvent;
import com.phonepe.arnold.core.services.impl.ProjectionQueue;
import com.phonepe.arnold.core.storage.aerospike.AerospikeAnalysisRunStore;
import com.phonepe.arnold.models.analysis.AnalysisFindingResponse;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Singleton
public class AnalysisOrchestratorImpl implements AnalysisOrchestrator {
    private static final int MAX_UPDATE_ATTEMPTS = 8;
    private static final String RUNNING = "running";
    private static final String FAILED = "failed";
    /** Longer than the slowest Clio job timeout (2h45m), so only runs that will never report back expire. */
    static final long EXECUTION_TIMEOUT = 3 * 60 * 60 * 1000L;

    private static final java.util.Set<String> FAILED_PIPELINE_STATUSES = java.util.Set.of(FAILED, "canceled", "skipped");

    private final AerospikeAnalysisRunStore runStore;
    private final AnalysisDispatcher dispatcher;
    private final AnalysisExecutionService executions;
    private final StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload> stateMachine;
    private final ArnoldSignalPublisher signals;
    private final ProjectionQueue projections;

    @Inject
    public AnalysisOrchestratorImpl(final AerospikeAnalysisRunStore runStore,
                                    final AnalysisDispatcher dispatcher,
                                    final AnalysisExecutionService executions,
                                    final StateMachine<ReviewState, ReviewEvent, ReviewStateData, ReviewEventPayload> stateMachine,
                                    final ArnoldSignalPublisher signals,
                                    final ProjectionQueue projections) {
        this.runStore = runStore;
        this.dispatcher = dispatcher;
        this.executions = executions;
        this.stateMachine = stateMachine;
        this.signals = signals;
        this.projections = projections;
    }

    @Override
    public String startAnalysis(final String mrId, final ReviewEventPayload.InvokeAnalysis request) {
        final var running = runStore.list().stream()
                .filter(run -> mrId.equals(run.mergeRequestId()))
                .filter(run -> RUNNING.equals(run.status()))
                .toList();
        running.stream().filter(this::timedOut).forEach(run ->
                updateDispatch(run.id(), run.pipelineId(), "Timed out waiting for Clio to report results"));
        final var existing = running.stream()
                .filter(run -> !timedOut(run))
                .filter(run -> run.personaIds().equals(request.personaIds()))
                .filter(run -> java.util.Objects.equals(run.invokedBy(), request.invokedBy()))
                .filter(run -> java.util.Objects.equals(run.requestFingerprint(), request.requestFingerprint()))
                .findFirst();
        if (existing.isPresent()) {
            return existing.get().id();
        }
        running.stream().filter(run -> !timedOut(run)).findFirst().ifPresent(run -> {
            throw ArnoldError.raise(ArnoldErrorCode.ANALYSIS_IN_PROGRESS).details(java.util.Map.of("runId", run.id())).build();
        });
        final var selection = executions.prepareSelection(request.invokedBy(), request.execution());
        final var now = System.currentTimeMillis();
        final var run = new AnalysisRun(UUID.randomUUID().toString(), mrId, request.personaIds(), request.invokedBy(),
                RUNNING, java.util.Map.of(), null, null, request.reviewPersonas(), request.requestFingerprint(), now,
                now, request.execution(), request.personaSelection());
        runStore.create(run);
        project(run);
        final long pipelineId;
        try {
            pipelineId = dispatcher.dispatch(mrId, run.id(), request.personaIds().get(0), request.rfcUrl(),
                    request.jiraTickets(), request.reviewContext(), request.reviewPersonas(), selection);
        } catch (RuntimeException error) {
            updateDispatch(run.id(), null, "Could not start the Improve runner job");
            if (error instanceof ArnoldError) {
                throw error;
            }
            throw ArnoldError.raise(ArnoldErrorCode.ANALYSIS_DISPATCH_FAILED).cause(error).build();
        }
        updateDispatch(run.id(), pipelineId, null);
        return run.id();
    }

    @Override
    public void recordPersonaCompletion(final String mrId, final PersonaReviewResult result) {
        for (var attempt = 0; attempt < MAX_UPDATE_ATTEMPTS; attempt++) {
            final var current = runStore.getWithVersion(result.runId())
                    .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
            final var run = current.value();
            validate(mrId, run, result);
            if (run.results().containsKey(result.personaId())) {
                if ("completed".equals(run.status())) {
                    notifyFinished(run);
                }
                return;
            }
            final var results = new HashMap<>(run.results());
            results.put(result.personaId(), attributed(run, result));
            final var completed = results.size() == run.personaIds().size();
            final var next = new AnalysisRun(run.id(), run.mergeRequestId(), run.personaIds(), run.invokedBy(),
                    completed ? "completed" : RUNNING, results, run.pipelineId(), run.failureDetail(),
                    run.reviewPersonas(), run.requestFingerprint(), run.createdAt(), System.currentTimeMillis(), run.execution(), run.personaSelection());
            try {
                runStore.checkAndUpdate(next, current.version());
                project(next);
                publishUsage(run, result);
                if (completed) {
                    completeStateMachine(next);
                    try {
                        signals.publish(new ExportEvent("analysis_completed:" + next.id(), next.updatedAt(),
                                "arnold.analysis.completed", "v1", Map.of("runId", next.id())));
                    } catch (RuntimeException e) {
                        log.warn("Failed to export analysis completion for run {}", next.id(), e);
                    }
                    notifyFinished(next);
                }
                return;
            } catch (ConcurrentUpdateException conflict) {
                // Retry the persona join against the latest generation.
            }
        }
        throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }

    private static void validate(final String mrId, final AnalysisRun run, final PersonaReviewResult result) {
        if (!mrId.equals(run.mergeRequestId()) || !run.personaIds().contains(result.personaId())) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).build();
        }
    }

    private void publishUsage(final AnalysisRun run, final PersonaReviewResult result) {
        if (result.usage() != null) {
            signals.publish(FlowJobUsageReported.of("improve", run.id(), run.id(), run.mergeRequestId(),
                    run.invokedBy(), run.execution(), result.outcome().name().toLowerCase(), result.usage(),
                    run.createdAt()));
        }
    }

    @Override
    public boolean isAbandoned(final String runId) {
        return runStore.get(runId).map(run -> !RUNNING.equals(run.status()) || timedOut(run)).orElse(true);
    }

    @Override
    public void onPipelineFinished(final long pipelineId, final String pipelineStatus) {
        if (!FAILED_PIPELINE_STATUSES.contains(pipelineStatus)) {
            return;
        }
        runStore.list().stream()
                .filter(run -> RUNNING.equals(run.status()))
                .filter(run -> run.pipelineId() != null && run.pipelineId() == pipelineId)
                .forEach(run -> failRun(run.id(), "Clio pipeline " + pipelineStatus));
    }

    private void failRun(final String runId, final String failureDetail) {
        for (var attempt = 0; attempt < MAX_UPDATE_ATTEMPTS; attempt++) {
            final var current = runStore.getWithVersion(runId).orElse(null);
            if (current == null || !RUNNING.equals(current.value().status())) {
                return;
            }
            final var run = current.value();
            final var next = new AnalysisRun(run.id(), run.mergeRequestId(), run.personaIds(), run.invokedBy(),
                    FAILED, run.results(), run.pipelineId(), failureDetail, run.reviewPersonas(),
                    run.requestFingerprint(), run.createdAt(), System.currentTimeMillis(), run.execution(), run.personaSelection());
            try {
                runStore.checkAndUpdate(next, current.version());
                project(next);
                completeStateMachine(next);
                notifyFinished(next);
                return;
            } catch (ConcurrentUpdateException conflict) {
                // Retry against the latest run generation.
            }
        }
        throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }

    private boolean timedOut(final AnalysisRun run) {
        return System.currentTimeMillis() - run.updatedAt() >= EXECUTION_TIMEOUT;
    }

    /**
     * Keeps only persona attributions that match the run's persona snapshot; the snapshot's version is authoritative.
     * Unknown personas fall back to the general (unattributed) bucket rather than rejecting the callback.
     */
    static PersonaReviewResult attributed(final AnalysisRun run, final PersonaReviewResult result) {
        final var versions = run.reviewPersonas().stream()
                .collect(Collectors.toMap(ReviewPersonaSnapshot::id, ReviewPersonaSnapshot::version, (a, b) -> a));
        final var findings = result.findings().stream().map(finding -> {
            if (finding.personaId() == null) {
                return finding;
            }
            final var version = versions.get(finding.personaId());
            if (version == null) {
                log.warn("Dropping unknown persona attribution personaId={} runId={}", finding.personaId(), run.id());
            }
            return new AnalysisFindingResponse(finding.id(), finding.headSha(), finding.filePath(), finding.oldPath(),
                    finding.newLine(), finding.body(), finding.publicationStatus(), finding.commentUrl(),
                    version == null ? null : finding.personaId(), version);
        }).toList();
        return new PersonaReviewResult(result.runId(), result.personaId(), result.outcome(), result.detail(), findings,
                result.usage());
    }

    private void notifyFinished(final AnalysisRun run) {
        final var successes = run.results().values().stream().filter(PersonaReviewResult::succeeded).count();
        final String title;
        if (successes == run.personaIds().size()) {
            title = "Analysis completed";
        } else if (successes == 0) {
            title = "Analysis failed";
        } else {
            title = "Analysis partially completed";
        }
        signals.publish(new NotificationRequested("analysis_finished:" + run.id(), NotificationType.ANALYSIS_FINISHED,
                "analysis", run.id(), java.util.Set.of(run.invokedBy()), title,
                notificationBody(run, successes), reviewDeepLink(run), System.currentTimeMillis()));
    }

    /** First line is the merge request id (consumers resolve the MR from it); the rest are human-readable details. */
    static String notificationBody(final AnalysisRun run, final long successes) {
        final var lines = new ArrayList<String>();
        lines.add(run.mergeRequestId());
        findingsSummary(run, successes).ifPresent(lines::add);
        final var personas = run.reviewPersonas().stream().map(ReviewPersonaSnapshot::name)
                .filter(AnalysisOrchestratorImpl::hasText).distinct().toList();
        if (!personas.isEmpty()) {
            lines.add("Personas: " + String.join(", ", personas));
        }
        duration(run).ifPresent(lines::add);
        failureReasons(run).ifPresent(lines::add);
        return String.join("\n", lines);
    }

    private static Optional<String> findingsSummary(final AnalysisRun run, final long successes) {
        final var findings = run.results().values().stream()
                .flatMap(result -> result.findings().stream()).toList();
        final var posted = findings.stream().filter(finding -> "posted".equals(finding.publicationStatus())).count();
        final var failed = findings.stream().filter(finding -> FAILED.equals(finding.publicationStatus())).count();
        final var counts = new ArrayList<String>();
        if (posted > 0) {
            counts.add(plural(posted, "comment") + " posted");
        }
        if (failed > 0) {
            counts.add(plural(failed, "comment") + " failed to post");
        }
        if (!counts.isEmpty()) {
            return Optional.of(String.join(" · ", counts));
        }
        return findings.isEmpty() && successes == run.personaIds().size()
                ? Optional.of("No issues found")
                : Optional.empty();
    }

    private static Optional<String> duration(final AnalysisRun run) {
        final var tookSeconds = (run.updatedAt() - run.createdAt()) / 1000;
        if (tookSeconds <= 0) {
            return Optional.empty();
        }
        final var minutes = tookSeconds >= 60 ? tookSeconds / 60 + "m " : "";
        return Optional.of("Took " + minutes + tookSeconds % 60 + "s");
    }

    private static Optional<String> failureReasons(final AnalysisRun run) {
        final var reasons = new LinkedHashSet<String>();
        if (hasText(run.failureDetail())) {
            reasons.add(run.failureDetail());
        }
        run.results().values().stream().filter(result -> !result.succeeded())
                .map(PersonaReviewResult::detail).filter(AnalysisOrchestratorImpl::hasText)
                .forEach(reasons::add);
        return reasons.isEmpty() ? Optional.empty() : Optional.of("Reason: " + String.join("; ", reasons));
    }

    private static String plural(final long count, final String noun) {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    private static boolean hasText(final String value) {
        return value != null && !value.isBlank();
    }

    private String reviewDeepLink(final AnalysisRun run) {
        // mergeRequestId is "provider:repositoryId:number"; build the canonical MR review link.
        final var parts = run.mergeRequestId().split(":", 3);
        if (parts.length != 3) return "/history?runId=" + run.id();
        return "/review/" + parts[0].toUpperCase() + "/" + parts[1] + "/" + parts[2] + "/runs/" + run.id();
    }

    private void updateDispatch(final String runId, final Long pipelineId, final String failureDetail) {
        for (var attempt = 0; attempt < MAX_UPDATE_ATTEMPTS; attempt++) {
            final var current = runStore.getWithVersion(runId)
                    .orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
            final var run = current.value();
            final var next = new AnalysisRun(run.id(), run.mergeRequestId(), run.personaIds(), run.invokedBy(),
                    failureDetail == null ? run.status() : FAILED, run.results(), pipelineId, failureDetail,
                    run.reviewPersonas(), run.requestFingerprint(), run.createdAt(), System.currentTimeMillis(), run.execution(), run.personaSelection());
            try {
                runStore.checkAndUpdate(next, current.version());
                project(next);
                return;
            } catch (ConcurrentUpdateException conflict) {
                // Retry against the latest run generation.
            }
        }
        throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }

    private void project(final AnalysisRun run) {
        projections.enqueueBestEffort(ProjectionQueue.ANALYSIS_RUN, run.id(), run.updatedAt());
    }

    private void completeStateMachine(final AnalysisRun run) {
        final var successes = run.results().values().stream().filter(PersonaReviewResult::succeeded).count();
        final AnalysisOutcome outcome;
        if (successes == run.personaIds().size()) {
            outcome = AnalysisOutcome.SUCCEEDED;
        } else if (successes == 0) {
            outcome = AnalysisOutcome.FAILED;
        } else {
            outcome = AnalysisOutcome.PARTIAL;
        }
        stateMachine.tryFire(run.mergeRequestId(), TransitionEvent.of(ReviewEvent.ANALYSIS_COMPLETED,
                new ReviewEventPayload.AnalysisCompleted(run.id(), run.personaIds().size(), outcome, null)));
    }
}
