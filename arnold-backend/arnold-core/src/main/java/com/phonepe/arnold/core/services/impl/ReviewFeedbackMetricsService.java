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

import com.fasterxml.jackson.core.type.TypeReference;
import com.phonepe.columbus.search.aggregation.Aggregation;
import com.phonepe.columbus.search.aggregation.bucket.FiltersAggregation;
import com.phonepe.columbus.search.aggregation.bucket.TermsAggregation;
import com.phonepe.columbus.search.aggregation.metrics.CardinalityAggregation;
import com.phonepe.columbus.search.aggregation.metrics.StatsAggregation;
import com.phonepe.columbus.search.aggregator.Aggregator;
import com.phonepe.columbus.search.aggregator.bucket.FiltersAggregator;
import com.phonepe.columbus.search.aggregator.bucket.TermsAggregator;
import com.phonepe.columbus.search.aggregator.metrics.CardinalityAggregator;
import com.phonepe.columbus.search.aggregator.metrics.StatsAggregator;
import com.phonepe.columbus.search.query.Query;
import com.phonepe.columbus.search.query.compound.BoolQuery;
import com.phonepe.columbus.search.query.term.FieldExistsQuery;
import com.phonepe.columbus.search.query.term.RangeQuery;
import com.phonepe.columbus.search.query.term.TermQuery;
import com.phonepe.columbus.search.query.term.TermsQuery;
import com.phonepe.arnold.core.elastic.ESStorageManager;
import com.phonepe.arnold.core.elastic.SearchIndexReferences;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.ReviewFeedbackMetricsResponseBuilder;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Authorship;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Authors;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.models.es.CommentDocument;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.CommentWeek;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Origin;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.PersonaSplit;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Score;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Week;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Engagement;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.FocusArea;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.GroupRuns;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.FocusWeek;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.Runs;
import com.phonepe.arnold.models.admin.ReviewFeedbackMetricsResponse.SmartDiffs;
import com.phonepe.arnold.models.es.SmartDiffDocument;
import com.phonepe.arnold.models.es.AnalysisRunDocument;
import com.phonepe.arnold.models.es.GroupAnalysisRunDocument;
import com.phonepe.arnold.models.es.MergeRequestDocument;
import com.phonepe.arnold.models.es.ReviewEngagementDocument;
import com.phonepe.arnold.models.es.ReviewFeedbackDocument;
import lombok.extern.slf4j.Slf4j;
import org.elasticsearch.ElasticsearchException;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static com.phonepe.arnold.core.common.Constants.FIELD_NOTE_CREATED_AT;
import static com.phonepe.arnold.core.common.Constants.INDEX_REFERENCE;

/**
 * Aggregates review-feedback outcomes from the {@code CORE_REVIEWS} index in a single search, bucketed by origin.
 * Feedback is attributed to Arnold when {@code origin=arnold} or it carries an {@code analysisRunId}; the latter
 * covers documents ingested before {@code origin} existed. The previous-workflow bucket holds the remaining feedback
 * authored by the configured AI comment author. A second search over {@code CORE_COMMENTS} splits all
 * published MR comments into AI (authored by the configured AI comment author) and human. Inline feedback is
 * filtered by note date; comment resolution additionally requires an indexed merge request merged in range.
 */
@Singleton
@Slf4j
public class ReviewFeedbackMetricsService {
    static final long DAY_MS = 24L * 60 * 60 * 1000;
    static final long WEEK_MS = 7 * DAY_MS;
    static final long MAX_RANGE_MS = 366 * DAY_MS;
    // ponytail: weekly buckets capped to the most recent 27; switch to monthly buckets if longer trends matter.
    static final int MAX_WEEKS = 27;
    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final int TOP_N = 10;
    private static final int FILTER_OPTIONS_LIMIT = 100;
    private static final int FOCUS_AREAS = 100;
    private static final String ORIGIN = "origin";
    private static final String ARNOLD = ReviewFeedbackDocument.ORIGIN_ARNOLD;
    private static final String WORKFLOW = ReviewFeedbackDocument.ORIGIN_WORKFLOW;
    private static final String PERSONA = "persona";
    private static final String GENERAL = "general";
    private static final String ACCEPTANCE = "acceptance";
    private static final String SCORE = "score";
    private static final String WEEKS = "weeks";
    private static final String PROJECT = "project";
    private static final String MODEL = "model";
    private static final String ACCEPTANCE_STATUS_FIELD = "acceptanceStatus.keyword";
    private static final String PRIORITY = "priority";
    private static final String COMMENT_TYPE = "commentType";
    private static final String CATEGORY = "category";
    private static final String HAS_SUGGESTION = "hasSuggestion";
    private static final String STATUS = "status";
    private static final String TYPE_FIELD = "type.keyword";
    private static final String CREATED_AT = "createdAt";
    private static final String STATUS_FIELD = "status.keyword";
    private static final String USAGE_REPOSITORY = "usageRepositoryId";
    private static final String USAGE_STATUS = "usageStatus";
    private static final String REPOSITORY_FIELD = "repositoryId.keyword";
    private static final String PROJECT_PATH = "projectPath";
    private static final String MATCHING = "matching";
    private static final String VALUES = "values";
    private static final String DURATION = "duration";
    private static final String DURATION_MS = "durationMs";
    private static final String FINDINGS = "findings";
    private static final String POSTED = "posted";
    private static final String TOTAL_TOKENS = "totalTokens";
    private static final String TOKENS = "tokens";
    private static final String REQUESTED_AT = "requestedAt";
    private static final String NOT_USEFUL = "notUseful";
    private static final String USEFUL = "useful";
    private static final String MERGE_REQUESTS = "mergeRequests";
    private static final String MERGE_REQUEST_ID_FIELD = "mergeRequestId.keyword";
    private static final Map<String, String> DIMENSIONS = dimensions();
    static final Map<String, String> FILTER_FIELDS = Map.of(
            PROJECT, "project.projectName.keyword",
            MODEL, "sourceModel.keyword",
            "personaId", "personaId.keyword",
            STATUS, ACCEPTANCE_STATUS_FIELD,
            PRIORITY, "priority.keyword",
            COMMENT_TYPE, "commentType.keyword",
            CATEGORY, "commentCategory.keyword",
            HAS_SUGGESTION, HAS_SUGGESTION);
    private static final String AI = "ai";
    private static final String HUMAN = "human";
    private static final int MERGED_PAGE = 1000;
    private static final int MAX_MERGED_REQUESTS = 10000;
    private static final String AUTHOR = "author";
    private static final String RESOLVABLE = "resolvable";
    private static final String RESOLVED = "resolved";
    private static final String BY_MR_AUTHOR = "byMergeRequestAuthor";

    private final ESStorageManager storageManager;
    private final String aiAuthor;

    @Inject
    public ReviewFeedbackMetricsService(final ESStorageManager storageManager,
                                        final ArnoldCoreConfiguration configuration) {
        this.storageManager = storageManager;
        this.aiAuthor = configuration.getAnalysisConfiguration().getAiCommentAuthor();
    }

    public enum View {
        ALL, USAGE, EFFECTIVENESS
    }

    /**
     * @param filters exact-match feedback and usage filters; blank values and unknown names are ignored.
     */
    public ReviewFeedbackMetricsResponse metrics(final Long from, final Long to, final Map<String, ?> filters,
                                                 final View view) {
        return metrics(from, to, filters, view, true);
    }

    public ReviewFeedbackMetricsResponse metrics(final Long from, final Long to, final Map<String, ?> filters,
                                                 final View view, final boolean includeUsageOptions) {
        final var end = to == null ? System.currentTimeMillis() : to;
        final var start = from == null ? end - 30 * DAY_MS : from;
        if (start >= end || end - start > MAX_RANGE_MS) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR)
                    .message("from must be before to and the range must not exceed 366 days").build();
        }
        final var weeks = weekStarts(start, end);
        final var response = ReviewFeedbackMetricsResponse.builder().from(start).to(end);
        final var filterOptions = new LinkedHashMap<String, List<String>>();
        if (view != View.USAGE) {
            filterOptions.putAll(feedbackMetrics(start, end, weeks, filters, response));
        }
        if (view != View.EFFECTIVENESS) {
            if (view == View.ALL || includeUsageOptions) {
                filterOptions.putAll(usageOptions(start, end));
            }
            final var repository = usageFilter(REPOSITORY_FIELD, filterValue(filters, USAGE_REPOSITORY));
            final var status = usageFilter(STATUS_FIELD, filterValue(filters, USAGE_STATUS));
            response.runs(runs(start, end, weeks, repository, status))
                    .smartDiffs(smartDiffs(start, end, weeks, repository, status))
                    .engagement(engagement(start, end, weeks, repository, view == View.ALL))
                    .groupRuns(groupRuns(start, end, weeks, status))
                    .usageProjectPaths(usageProjectPaths(filterOptions.getOrDefault(USAGE_REPOSITORY, List.of())));
        }
        return response.filterOptions(filterOptions).build();
    }

    private Map<String, List<String>> feedbackMetrics(final long start, final long end, final List<Long> weeks,
                                                      final Map<String, ?> filters,
                                                      final ReviewFeedbackMetricsResponseBuilder response) {
        final var selected = selectedFeedbackFilters(filters);
        final var byOrigin = FiltersAggregator.builder().name(ORIGIN)
                .filters(originFilters(aiAuthor))
                .subAggregators(subAggregators(weeks, end, FIELD_NOTE_CREATED_AT))
                .build();
        final var aggregators = new ArrayList<Aggregator>();
        aggregators.add(selected.isEmpty() ? byOrigin : matching(MATCHING, List.copyOf(selected.values()), byOrigin));
        FILTER_FIELDS.forEach((name, field) -> aggregators.add(feedbackFacet(name, field, selected)));
        final var feedback = aggregations(INDEX_REFERENCE,
                BoolQuery.builder().filterClauses(inlineFeedbackClauses(start, end)).build(),
                new TypeReference<ReviewFeedbackDocument>() { }, aggregators);
        final var origins = (FiltersAggregation) (selected.isEmpty() ? feedback
                : bucketAggregations(feedback.get(MATCHING), MATCHING)).get(ORIGIN);
        final var buckets = origins == null || origins.getBuckets() == null
                ? Map.<String, FiltersAggregation.Bucket>of() : origins.getBuckets();
        response.arnold(origin(buckets.get(ARNOLD), weeks)).workflow(origin(buckets.get(WORKFLOW), weeks))
                .authorship(authorship(start, end, weeks, mergedRequestIds(start),
                        origin(buckets.get(AI), weeks), origin(buckets.get(HUMAN), weeks)))
                .personaSplit(new PersonaSplit(origin(buckets.get(PERSONA), weeks), origin(buckets.get(GENERAL), weeks)));
        return feedbackOptions(feedback);
    }

    private static Map<String, Query> selectedFeedbackFilters(final Map<String, ?> filters) {
        final var selected = new LinkedHashMap<String, Query>();
        FILTER_FIELDS.forEach((name, field) -> {
            final var value = filterValue(filters, name);
            if (value != null) selected.put(name, term(field, value));
        });
        return selected;
    }

    private static Aggregator feedbackFacet(final String name, final String field, final Map<String, Query> selected) {
        final var otherFilters = selected.entrySet().stream().filter(entry -> !name.equals(entry.getKey()))
                .map(Map.Entry::getValue).toList();
        return otherFilters.isEmpty() ? terms(name, field, FILTER_OPTIONS_LIMIT)
                : matching(name, otherFilters, terms(VALUES, field, FILTER_OPTIONS_LIMIT));
    }

    private static Map<String, List<String>> feedbackOptions(final Map<String, Aggregation> feedback) {
        final var filterOptions = new LinkedHashMap<String, List<String>>();
        FILTER_FIELDS.keySet().forEach(name -> {
            final var facet = feedback.get(name);
            final var values = counts(facet instanceof FiltersAggregation
                    ? bucketAggregations(facet, MATCHING).get(VALUES) : facet);
            filterOptions.put(name, HAS_SUGGESTION.equals(name)
                    ? suggestion(values).keySet().stream().map(key -> Boolean.toString("with_suggestion".equals(key))).toList()
                    : List.copyOf(values.keySet()));
        });
        return filterOptions;
    }

    private static Object filterValue(final Map<String, ?> filters, final String name) {
        final var value = filters == null ? null : filters.get(name);
        return value == null || value.toString().isBlank() ? null : value;
    }

    private static Aggregator matching(final String name, final List<Query> clauses, final Aggregator subAggregator) {
        return FiltersAggregator.builder().name(name)
                .filters(Map.of(MATCHING, BoolQuery.builder().filterClauses(clauses).build()))
                .subAggregators(List.of(subAggregator)).build();
    }

    private static Map<String, Aggregation> bucketAggregations(final Aggregation aggregation, final String name) {
        final var bucket = aggregation instanceof FiltersAggregation filters && filters.getBuckets() != null
                ? filters.getBuckets().get(name) : null;
        return bucket == null || bucket.getAggregations() == null ? Map.of() : bucket.getAggregations();
    }

    private static Query activityQuery(final long start, final long end, final String timeField, final String type,
                                       final Query... filters) {
        final var clauses = new ArrayList<Query>();
        clauses.add(RangeQuery.builder().field(timeField).from(start).to(end).includeUpper(false).build());
        if (type != null) clauses.add(term(TYPE_FIELD, type));
        for (final var filter : filters) {
            if (filter != null) clauses.add(filter);
        }
        return BoolQuery.builder().filterClauses(clauses).build();
    }

    private static Query usageFilter(final String field, final Object value) {
        return value == null ? null : term(field, value);
    }

    private Map<String, List<String>> usageOptions(final long start, final long end) {
        final var query = BoolQuery.builder().shouldClauses(List.of(
                activityQuery(start, end, CREATED_AT, AnalysisRunDocument.DOCUMENT_TYPE),
                activityQuery(start, end, CREATED_AT, GroupAnalysisRunDocument.DOCUMENT_TYPE),
                activityQuery(start, end, REQUESTED_AT, SmartDiffDocument.DOCUMENT_TYPE)))
                .minimumMatch("1").build();
        final var facets = aggregations(SearchIndexReferences.ANALYSIS_RUNS, query,
                new TypeReference<AnalysisRunDocument>() { }, List.of(
                        terms(USAGE_REPOSITORY, REPOSITORY_FIELD, FILTER_OPTIONS_LIMIT),
                        terms(USAGE_STATUS, STATUS_FIELD, FILTER_OPTIONS_LIMIT)));
        final var options = new LinkedHashMap<String, List<String>>();
        options.put(USAGE_REPOSITORY, List.copyOf(counts(facets.get(USAGE_REPOSITORY)).keySet()));
        options.put(USAGE_STATUS, List.copyOf(counts(facets.get(USAGE_STATUS)).keySet()));
        return options;
    }

    private Map<String, String> usageProjectPaths(final List<String> projectIds) {
        if (projectIds.isEmpty()) return Map.of();
        final var query = TermsQuery.builder().field(REPOSITORY_FIELD).values(List.copyOf(projectIds)).build();
        final var projects = new LinkedHashMap<String, Query>();
        projectIds.forEach(id -> projects.put(id, term(REPOSITORY_FIELD, id)));
        final var byProject = FiltersAggregator.builder().name(PROJECT).filters(projects)
                .subAggregators(List.of(terms(PROJECT_PATH, "repositoryPath.keyword", 1))).build();
        final Map<String, Aggregation> results;
        try {
            results = aggregations(SearchIndexReferences.CHANGE_REQUESTS, query,
                    new TypeReference<MergeRequestDocument>() { }, List.of(byProject));
        } catch (Exception failure) {
            // Columbus rethrows a raw IOException even though its execute method declares no checked exceptions.
            if (!(failure instanceof ElasticsearchException || failure instanceof IOException
                    || failure instanceof UncheckedIOException)) {
                throw failure;
            }
            log.warn("Could not load Usage project paths; falling back to project IDs", failure);
            return Map.of();
        }
        final var paths = new LinkedHashMap<String, String>();
        projectIds.forEach(id -> counts(bucketAggregations(results.get(PROJECT), id).get(PROJECT_PATH))
                .keySet().stream().findFirst().ifPresent(path -> paths.put(id, path)));
        return paths;
    }

    private Runs runs(final long start, final long end, final List<Long> weeks, final Query... filters) {
        final var query = activityQuery(start, end, CREATED_AT, AnalysisRunDocument.DOCUMENT_TYPE, filters);
        final var aggregations = aggregations(SearchIndexReferences.ANALYSIS_RUNS, query,
                new TypeReference<AnalysisRunDocument>() { }, List.of(
                        terms("outcome", "outcome.keyword", TOP_N), terms(STATUS, STATUS_FIELD, TOP_N),
                        StatsAggregator.builder().name(DURATION).field(DURATION_MS).build(),
                        StatsAggregator.builder().name(FINDINGS).field("findingCount").build(),
                        StatsAggregator.builder().name(POSTED).field("postedFindings").build(),
                        StatsAggregator.builder().name(TOKENS).field(TOTAL_TOKENS).build(),
                        weekAggregator(weeks, end, CREATED_AT, null)));
        final var duration = stats(aggregations.get(DURATION));
        return new Runs(duration == null ? 0 : duration.getCount(), counts(aggregations.get("outcome")),
                counts(aggregations.get(STATUS)),
                duration == null || duration.getCount() == 0 ? null : duration.getAverage(),
                sum(aggregations.get(FINDINGS)), sum(aggregations.get(POSTED)), sum(aggregations.get(TOKENS)),
                commentWeeks(aggregations.get(WEEKS), weeks));
    }

    private GroupRuns groupRuns(final long start, final long end, final List<Long> weeks, final Query status) {
        final var query = activityQuery(start, end, CREATED_AT, GroupAnalysisRunDocument.DOCUMENT_TYPE, status);
        final var aggregations = aggregations(SearchIndexReferences.ANALYSIS_RUNS, query,
                new TypeReference<GroupAnalysisRunDocument>() { }, List.of(
                        terms(STATUS, STATUS_FIELD, TOP_N),
                        CardinalityAggregator.builder().name("groups").field("groupId.keyword").build(),
                        CardinalityAggregator.builder().name("invokers").field("invokedBy.keyword").build(),
                        StatsAggregator.builder().name(DURATION).field(DURATION_MS).build(),
                        StatsAggregator.builder().name(FINDINGS).field("findingCount").build(),
                        StatsAggregator.builder().name(POSTED).field("postedFindings").build(),
                        StatsAggregator.builder().name(TOKENS).field(TOTAL_TOKENS).build(),
                        weekAggregator(weeks, end, CREATED_AT, null)));
        final var duration = stats(aggregations.get(DURATION));
        return new GroupRuns(duration == null ? 0 : duration.getCount(), cardinality(aggregations.get("groups")),
                cardinality(aggregations.get("invokers")), counts(aggregations.get(STATUS)),
                duration == null || duration.getCount() == 0 ? null : duration.getAverage(),
                sum(aggregations.get(FINDINGS)), sum(aggregations.get(POSTED)), sum(aggregations.get(TOKENS)),
                commentWeeks(aggregations.get(WEEKS), weeks));
    }

    private SmartDiffs smartDiffs(final long start, final long end, final List<Long> weeks, final Query... filters) {
        final var query = activityQuery(start, end, REQUESTED_AT, SmartDiffDocument.DOCUMENT_TYPE, filters);
        final var aggregations = aggregations(SearchIndexReferences.ANALYSIS_RUNS, query,
                new TypeReference<SmartDiffDocument>() { }, List.of(
                        terms(STATUS, STATUS_FIELD, TOP_N),
                        terms("assessment", "commentAssessmentStatus.keyword", TOP_N),
                        StatsAggregator.builder().name(DURATION).field(DURATION_MS).build(),
                        StatsAggregator.builder().name(TOKENS).field(TOTAL_TOKENS).build(),
                        weekAggregator(weeks, end, REQUESTED_AT, null)));
        final var duration = stats(aggregations.get(DURATION));
        return new SmartDiffs(duration == null ? 0 : duration.getCount(), counts(aggregations.get(STATUS)),
                counts(aggregations.get("assessment")),
                duration == null || duration.getCount() == 0 ? null : duration.getAverage(),
                sum(aggregations.get(TOKENS)), commentWeeks(aggregations.get(WEEKS), weeks));
    }

    private Engagement engagement(final long start, final long end, final List<Long> weeks, final Query repository,
                                  final boolean includeAreas) {
        final var query = activityQuery(start, end, "updatedAt", null, repository);
        final var ratingAggregators = new ArrayList<Aggregator>(List.of(
                        CardinalityAggregator.builder().name("reviewers").field("userId.keyword").build(),
                        CardinalityAggregator.builder().name(MERGE_REQUESTS).field(MERGE_REQUEST_ID_FIELD).build(),
                        StatsAggregator.builder().name("rated").field("focusAreasRated").build(),
                        StatsAggregator.builder().name(USEFUL).field("focusAreasUseful").build(),
                        StatsAggregator.builder().name(NOT_USEFUL).field("focusAreasNotUseful").build(),
                        weekAggregators(weeks, end, "updatedAt", List.<Aggregator>of(
                                StatsAggregator.builder().name(USEFUL).field("focusAreasUseful").build(),
                                StatsAggregator.builder().name(NOT_USEFUL).field("focusAreasNotUseful").build()))));
        final var generatedAggregators = new ArrayList<Aggregator>();
        generatedAggregators.add(StatsAggregator.builder().name("count").field("focusAreaCount").build());
        if (includeAreas) {
            ratingAggregators.add(terms("usefulAreas", "usefulAreas.keyword", FOCUS_AREAS));
            ratingAggregators.add(terms("notUsefulAreas", "notUsefulAreas.keyword", FOCUS_AREAS));
            generatedAggregators.add(terms("areas", "focusAreas.keyword", FOCUS_AREAS));
        }
        final var aggregations = aggregations(SearchIndexReferences.REVIEW_ENGAGEMENT, query,
                new TypeReference<ReviewEngagementDocument>() { }, ratingAggregators);
        final var generated = aggregations(SearchIndexReferences.ANALYSIS_RUNS,
                activityQuery(start, end, REQUESTED_AT, SmartDiffDocument.DOCUMENT_TYPE, repository,
                        term(STATUS_FIELD, "completed")),
                new TypeReference<SmartDiffDocument>() { }, generatedAggregators);
        final var rated = sum(aggregations.get("rated"));
        final var useful = sum(aggregations.get(USEFUL));
        return new Engagement(cardinality(aggregations.get("reviewers")), cardinality(aggregations.get(MERGE_REQUESTS)),
                sum(generated.get("count")), rated, useful, sum(aggregations.get(NOT_USEFUL)), rate(useful, rated),
                includeAreas ? focusAreas(counts(generated.get("areas")), counts(aggregations.get("usefulAreas")),
                        counts(aggregations.get("notUsefulAreas"))) : List.of(),
                focusWeeks(aggregations.get(WEEKS), weeks));
    }

    private static List<FocusArea> focusAreas(final Map<String, Long> generated, final Map<String, Long> useful,
                                             final Map<String, Long> notUseful) {
        final var names = new LinkedHashSet<>(useful.keySet());
        names.addAll(notUseful.keySet());
        names.addAll(generated.keySet());
        return names.stream().map(name -> {
            final var up = useful.getOrDefault(name, 0L);
            final var down = notUseful.getOrDefault(name, 0L);
            return new FocusArea(name, up, down, rate(up, up + down));
        }).sorted(Comparator.comparingLong((FocusArea area) -> area.useful() + area.notUseful()).reversed())
                .limit(FOCUS_AREAS).toList();
    }

    private static List<FocusWeek> focusWeeks(final Aggregation aggregation, final List<Long> weeks) {
        final var buckets = aggregation instanceof FiltersAggregation byWeek && byWeek.getBuckets() != null
                ? byWeek.getBuckets() : Map.<String, FiltersAggregation.Bucket>of();
        final var result = new ArrayList<FocusWeek>();
        for (var index = 0; index < weeks.size(); index++) {
            final var week = buckets.get(weekKey(index));
            final var inner = week == null || week.getAggregations() == null
                    ? Map.<String, Aggregation>of() : week.getAggregations();
            result.add(new FocusWeek(weekStart(weeks.get(index)), sum(inner.get(USEFUL)),
                    sum(inner.get(NOT_USEFUL))));
        }
        return List.copyOf(result);
    }

    private <T> Map<String, Aggregation> aggregations(final String index, final Query query,
                                                      final TypeReference<T> type, final List<Aggregator> aggregators) {
        try {
            final var search = storageManager.search(index, query, type, List.of(), aggregators, 0, 0);
            return search == null || search.getAggregations() == null ? Map.of() : search.getAggregations();
        } catch (RuntimeException error) {
            if (PersonaMetricsService.indexMissing(error)) {
                return Map.of();
            }
            throw error;
        }
    }

    private static StatsAggregation stats(final Aggregation aggregation) {
        return aggregation instanceof StatsAggregation stats ? stats : null;
    }

    private static long sum(final Aggregation aggregation) {
        final var stats = stats(aggregation);
        return stats == null ? 0 : Math.round(stats.getSum());
    }

    private static long cardinality(final Aggregation aggregation) {
        return aggregation instanceof CardinalityAggregation cardinality ? cardinality.getCount() : 0;
    }

    private static List<CommentWeek> commentWeeks(final Aggregation aggregation, final List<Long> weeks) {
        final var buckets = aggregation instanceof FiltersAggregation byWeek && byWeek.getBuckets() != null
                ? byWeek.getBuckets() : Map.<String, FiltersAggregation.Bucket>of();
        final var result = new ArrayList<CommentWeek>();
        for (var index = 0; index < weeks.size(); index++) {
            final var week = buckets.get(weekKey(index));
            result.add(new CommentWeek(weekStart(weeks.get(index)), week == null ? 0 : week.getCount()));
        }
        return List.copyOf(result);
    }

    // Comments in the range on an MR merged before the range start were posted after the merge, so they are not review
    // activity; this lower bound excludes them and keeps the id list small.
    private List<String> mergedRequestIds(final long start) {
        final var query = BoolQuery.builder().filterClauses(List.of(
                RangeQuery.builder().field("mergedAt").from(start).includeLower(true).build())).build();
        final var ids = new ArrayList<String>();
        for (var offset = 0; offset < MAX_MERGED_REQUESTS; offset += MERGED_PAGE) {
            final List<MergeRequestDocument> page;
            try {
                page = storageManager.searchEntities(SearchIndexReferences.CHANGE_REQUESTS, query,
                        new TypeReference<MergeRequestDocument>() { }, List.of(), MERGED_PAGE, offset);
            } catch (RuntimeException error) {
                if (PersonaMetricsService.indexMissing(error)) {
                    break;
                }
                throw error;
            }
            page.forEach(mr -> ids.add(mr.id()));
            if (page.size() < MERGED_PAGE) {
                break;
            }
        }
        return List.copyOf(ids);
    }

    private Authorship authorship(final long start, final long end, final List<Long> weeks,
                                final List<String> mergeRequestIds, final Origin aiFeedback, final Origin humanFeedback) {
        final var query = BoolQuery.builder().filterClauses(List.of(
                RangeQuery.builder().field(CREATED_AT).from(start).to(end).includeUpper(false).build(),
                term("state.keyword", "published"),
                term(RESOLVABLE, true),
                TermsQuery.builder().field(MERGE_REQUEST_ID_FIELD).values(mergeRequestIds).build(),
                term("deleted", false))).build();
        final var ai = term("authorUsername.keyword", aiAuthor);
        final var authorFilters = new LinkedHashMap<String, Query>();
        authorFilters.put(AI, ai);
        authorFilters.put(HUMAN, BoolQuery.builder().mustNot(ai).build());
        final var byAuthor = FiltersAggregator.builder().name(AUTHOR).filters(authorFilters)
                .subAggregators(List.of(
                        FiltersAggregator.builder().name(RESOLVABLE).filters(Map.of(RESOLVABLE, term(RESOLVABLE, true)))
                                .subAggregator(FiltersAggregator.builder().name(RESOLVED)
                                        .filters(Map.of(RESOLVED, term(RESOLVED, true))).build()).build(),
                        CardinalityAggregator.builder().name(MERGE_REQUESTS).field(MERGE_REQUEST_ID_FIELD).build(),
                        FiltersAggregator.builder().name(BY_MR_AUTHOR)
                                .filters(Map.of(BY_MR_AUTHOR, term(BY_MR_AUTHOR, true))).build(),
                        weekAggregator(weeks, end, CREATED_AT, null)))
                .build();
        final var authors = (FiltersAggregation) aggregations(SearchIndexReferences.COMMENTS, query,
                new TypeReference<CommentDocument>() { }, List.of(byAuthor)).get(AUTHOR);
        final var buckets = authors == null || authors.getBuckets() == null
                ? Map.<String, FiltersAggregation.Bucket>of() : authors.getBuckets();
        return new Authorship(aiAuthor, authors(buckets.get(AI), weeks, aiFeedback),
                authors(buckets.get(HUMAN), weeks, humanFeedback));
    }

    private static Authors authors(final FiltersAggregation.Bucket bucket, final List<Long> weeks,
                                   final Origin feedback) {
        final var aggregations = bucket == null || bucket.getAggregations() == null
                ? Map.<String, Aggregation>of() : bucket.getAggregations();
        final var resolvable = only(aggregations.get(RESOLVABLE), RESOLVABLE);
        final var resolved = resolvable == null || resolvable.getAggregations() == null ? null
                : only(resolvable.getAggregations().get(RESOLVED), RESOLVED);
        final var resolvableCount = resolvable == null ? 0 : resolvable.getCount();
        final var resolvedCount = resolved == null ? 0 : resolved.getCount();
        final var byMrAuthor = only(aggregations.get(BY_MR_AUTHOR), BY_MR_AUTHOR);
        final var mergeRequests = aggregations.get(MERGE_REQUESTS) instanceof CardinalityAggregation cardinality
                ? cardinality.getCount() : 0;
        final var weekBuckets = aggregations.get(WEEKS) instanceof FiltersAggregation byWeek && byWeek.getBuckets() != null
                ? byWeek.getBuckets() : Map.<String, FiltersAggregation.Bucket>of();
        final var weekly = new ArrayList<CommentWeek>();
        for (var index = 0; index < weeks.size(); index++) {
            final var week = weekBuckets.get(weekKey(index));
            weekly.add(new CommentWeek(weekStart(weeks.get(index)), week == null ? 0 : week.getCount()));
        }
        return new Authors(bucket == null ? 0 : bucket.getCount(), resolvableCount, resolvedCount,
                rate(resolvedCount, resolvableCount), mergeRequests, byMrAuthor == null ? 0 : byMrAuthor.getCount(),
                List.copyOf(weekly), feedback);
    }

    private static FiltersAggregation.Bucket only(final Aggregation aggregation, final String key) {
        return aggregation instanceof FiltersAggregation filters && filters.getBuckets() != null
                ? filters.getBuckets().get(key) : null;
    }

    static Query arnoldFeedback() {
        return BoolQuery.builder().shouldClauses(List.of(term("origin.keyword", ARNOLD),
                FieldExistsQuery.builder().field("analysisRunId").build())).minimumMatch("1").build();
    }

    static List<Query> inlineFeedbackClauses(final long start, final long end) {
        return List.of(RangeQuery.builder().field(FIELD_NOTE_CREATED_AT).from(start).to(end).includeUpper(false).build(),
                FieldExistsQuery.builder().field("position").build());
    }

    private static Map<String, Query> originFilters(final String aiAuthor) {
        final var arnold = arnoldFeedback();
        final var filters = new LinkedHashMap<String, Query>();
        filters.put(ARNOLD, arnold);
        final var aiReviewer = term("reviewer.username.keyword", aiAuthor);
        // Previous workflow is limited to AI feedback so it compares like-for-like with Arnold.
        filters.put(WORKFLOW, BoolQuery.builder().filterClauses(List.of(aiReviewer)).mustNot(arnold).build());
        filters.put(AI, aiReviewer);
        filters.put(HUMAN, BoolQuery.builder().mustNot(aiReviewer).build());
        final var hasPersona = FieldExistsQuery.builder().field("personaId").build();
        // Overlaps the arnold bucket: persona + general = arnold.
        filters.put(PERSONA, BoolQuery.builder().filterClauses(List.of(arnold, hasPersona)).build());
        filters.put(GENERAL, BoolQuery.builder().filterClauses(List.of(arnold)).mustNot(hasPersona).build());
        return filters;
    }

    private static List<Aggregator> subAggregators(final List<Long> weeks, final long end, final String timeField) {
        final var aggregators = new ArrayList<Aggregator>();
        aggregators.add(terms(ACCEPTANCE, ACCEPTANCE_STATUS_FIELD, TOP_N));
        DIMENSIONS.forEach((name, field) -> aggregators.add(terms(name, field, TOP_N)));
        aggregators.add(StatsAggregator.builder().name(SCORE).field(SCORE).build());
        aggregators.add(weekAggregator(weeks, end, timeField, terms(ACCEPTANCE, ACCEPTANCE_STATUS_FIELD, TOP_N)));
        return aggregators;
    }

    private static Aggregator weekAggregator(final List<Long> weeks, final long end, final String timeField,
                                             final Aggregator subAggregator) {
        return weekAggregators(weeks, end, timeField,
                subAggregator == null ? List.<Aggregator>of() : List.of(subAggregator));
    }

    private static Aggregator weekAggregators(final List<Long> weeks, final long end, final String timeField,
                                              final List<Aggregator> subAggregators) {
        final var weekFilters = new LinkedHashMap<String, Query>();
        for (var index = 0; index < weeks.size(); index++) {
            final var weekEnd = index + 1 < weeks.size() ? weeks.get(index + 1) : end;
            weekFilters.put(weekKey(index), RangeQuery.builder().field(timeField).from(weeks.get(index))
                    .to(weekEnd).includeUpper(false).build());
        }
        return FiltersAggregator.builder().name(WEEKS).filters(weekFilters).subAggregators(subAggregators).build();
    }

    private static Origin origin(final FiltersAggregation.Bucket bucket, final List<Long> weeks) {
        final var aggregations = bucket == null || bucket.getAggregations() == null
                ? Map.<String, Aggregation>of() : bucket.getAggregations();
        final var total = bucket == null ? 0 : bucket.getCount();
        final var acceptance = counts(aggregations.get(ACCEPTANCE));
        final var breakdowns = new LinkedHashMap<String, Map<String, Long>>();
        DIMENSIONS.keySet().forEach(name -> breakdowns.put(name, counts(aggregations.get(name))));
        return new Origin(total, score((StatsAggregation) aggregations.get(SCORE)), acceptance, breakdowns.get(PRIORITY),
                breakdowns.get(COMMENT_TYPE), suggestion(breakdowns.get("suggestion")), breakdowns.get(CATEGORY),
                breakdowns.get(MODEL), breakdowns.get(PERSONA), breakdowns.get(PROJECT),
                weekly((FiltersAggregation) aggregations.get(WEEKS), weeks));
    }

    private static List<Week> weekly(final FiltersAggregation aggregation, final List<Long> weeks) {
        final var buckets = aggregation == null || aggregation.getBuckets() == null
                ? Map.<String, FiltersAggregation.Bucket>of() : aggregation.getBuckets();
        final var result = new ArrayList<Week>();
        for (var index = 0; index < weeks.size(); index++) {
            final var bucket = buckets.get(weekKey(index));
            final var total = bucket == null ? 0 : bucket.getCount();
            final var acceptance = bucket == null || bucket.getAggregations() == null ? Map.<String, Long>of()
                    : counts(bucket.getAggregations().get(ACCEPTANCE));
            result.add(new Week(weekStart(weeks.get(index)), total, acceptance));
        }
        return List.copyOf(result);
    }

    static List<Long> weekStarts(final long start, final long end) {
        final var weeks = new ArrayList<Long>();
        var cursor = Instant.ofEpochMilli(start).atZone(ZONE)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .toLocalDate().atStartOfDay(ZONE).toInstant().toEpochMilli();
        for (; cursor < end; cursor += WEEK_MS) {
            weeks.add(Math.max(cursor, start));
        }
        return List.copyOf(weeks.subList(Math.max(0, weeks.size() - MAX_WEEKS), weeks.size()));
    }

    private static Map<String, Long> counts(final Aggregation aggregation) {
        final var counts = new LinkedHashMap<String, Long>();
        if (aggregation instanceof TermsAggregation terms && terms.getBuckets() != null) {
            terms.getBuckets().forEach(bucket -> counts.put(String.valueOf(bucket.getKey()), bucket.getCount()));
        }
        return counts;
    }

    private static Map<String, Long> suggestion(final Map<String, Long> raw) {
        final var counts = new LinkedHashMap<String, Long>();
        raw.forEach((key, count) -> counts.merge("1".equals(key) || "true".equalsIgnoreCase(key)
                ? "with_suggestion" : "without_suggestion", count, Long::sum));
        return counts;
    }

    private static Double rate(final long accepted, final long actionable) {
        return actionable <= 0 ? null : accepted * 100.0 / actionable;
    }

    private static Score score(final StatsAggregation stats) {
        return stats == null || stats.getCount() == 0 ? new Score(0, null, null, null)
                : new Score(stats.getCount(), stats.getAverage(), stats.getMinimum(), stats.getMaximum());
    }

    private static Aggregator terms(final String name, final String field, final int size) {
        return TermsAggregator.builder().name(name).field(field).size(size).build();
    }

    private static Query term(final String field, final Object value) {
        return TermQuery.builder().field(field).value(value).build();
    }

    static String weekStart(final long millis) {
        return Instant.ofEpochMilli(millis).atZone(ZONE).toLocalDate().toString();
    }

    private static String weekKey(final int index) {
        return "week_" + index;
    }

    private static Map<String, String> dimensions() {
        final var dimensions = new LinkedHashMap<String, String>();
        dimensions.put(PRIORITY, "priority.keyword");
        dimensions.put(COMMENT_TYPE, "commentType.keyword");
        dimensions.put("suggestion", HAS_SUGGESTION);
        dimensions.put(CATEGORY, "commentCategory.keyword");
        dimensions.put(MODEL, "sourceModel.keyword");
        dimensions.put(PERSONA, "personaId.keyword");
        dimensions.put(PROJECT, "project.projectName.keyword");
        return Map.copyOf(dimensions);
    }
}
