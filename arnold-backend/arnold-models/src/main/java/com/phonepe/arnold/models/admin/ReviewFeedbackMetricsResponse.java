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

package com.phonepe.arnold.models.admin;

import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * Review-feedback outcome metrics split by origin (Arnold versus the previous AI review workflow) and by reviewer
 * (AI versus human). {@code personaSplit} divides the Arnold origin into feedback attributed to a review persona and
 * general (unattributed) feedback. Feedback is selected by when the inline comment was posted; weeks start on
 * Monday in IST.
 */
@Builder
public record ReviewFeedbackMetricsResponse(long from, long to, Origin arnold, Origin workflow,
                                            Authorship authorship, PersonaSplit personaSplit, Runs runs,
                                            SmartDiffs smartDiffs, Engagement engagement, GroupRuns groupRuns,
                                            Map<String, List<String>> filterOptions,
                                            Map<String, String> usageProjectPaths) {

    public ReviewFeedbackMetricsResponse(long from, long to, Origin arnold, Origin workflow,
                                         Authorship authorship, PersonaSplit personaSplit, Runs runs,
                                         SmartDiffs smartDiffs, Engagement engagement, GroupRuns groupRuns) {
        this(from, to, arnold, workflow, authorship, personaSplit, runs, smartDiffs, engagement, groupRuns,
                Map.of(), Map.of());
    }

    /**
     * Smart diffs requested in the range. {@code status} counts them by stored status
     * ({@code completed} / {@code failed}), so successes and failures can be read off it.
     */
    public record SmartDiffs(long total, Map<String, Long> status, Map<String, Long> assessment,
                             Double averageDurationMs, long totalTokens, List<CommentWeek> weekly) {
    }

    /**
     * Merge request group analysis runs created in the range; {@code groups} and {@code invokers} are distinct
     * counts so adoption can be read separately from volume.
     */
    public record GroupRuns(long total, long groups, long invokers, Map<String, Long> status,
                            Double averageDurationMs, long findings, long postedFindings,
                            long totalTokens, List<CommentWeek> weekly) {
    }

    /**
     * Arnold analysis runs created in the range. Breakdown maps are keyed by the stored
     * value and hold run counts; token and finding figures are sums.
     */
    public record Runs(long total, Map<String, Long> outcome, Map<String, Long> status,
                       Double averageDurationMs, long findings, long postedFindings,
                       long totalTokens, List<CommentWeek> weekly) {
    }

    /**
     * Reviewer ratings of Arnold focus areas. {@code focusUsefulRate} = useful / rated.
     */
    public record Engagement(long reviewers, long mergeRequests, long focusAreasGenerated, long focusAreasRated, long focusAreasUseful, long focusAreasNotUseful,
                             Double focusUsefulRate, List<FocusArea> areas, List<FocusWeek> weekly) {
    }

    public record FocusArea(String area, long useful, long notUseful, Double usefulRate) {
    }

    public record FocusWeek(String weekStart, long useful, long notUseful) {
    }

    public record PersonaSplit(Origin persona, Origin general) {
    }

    /**
     * Breakdown maps are keyed by the stored value (e.g. acceptance status, priority, model) and hold comment counts.
     */
    public record Origin(long total, Score score,
                         Map<String, Long> acceptance, Map<String, Long> priority, Map<String, Long> commentType,
                         Map<String, Long> suggestion, Map<String, Long> category, Map<String, Long> model,
                         Map<String, Long> persona, Map<String, Long> project, List<Week> weekly) {
    }

    public record Score(long count, Double average, Double min, Double max) {
    }

    /**
     * {@code acceptance} holds the week's comment counts by acceptance status.
     */
    public record Week(String weekStart, long total, Map<String, Long> acceptance) {
    }

    /**
     * Review feedback on comments by {@code aiAuthor} is AI; feedback on every other reviewer's comments is human.
     */
    public record Authorship(String aiAuthor, Authors ai, Authors human) {
    }

    public record Authors(long total, long resolvable, long resolved, Double resolutionRate, long mergeRequests,
                          long byMergeRequestAuthor, List<CommentWeek> weekly, Origin feedback) {
    }

    public record CommentWeek(String weekStart, long total) {
    }
}
