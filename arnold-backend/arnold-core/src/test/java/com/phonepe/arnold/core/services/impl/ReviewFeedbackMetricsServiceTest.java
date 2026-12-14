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

import com.phonepe.columbus.search.aggregation.Aggregation;
import com.phonepe.columbus.search.aggregation.bucket.FiltersAggregation;
import com.phonepe.columbus.search.aggregation.bucket.TermsAggregation;
import com.phonepe.columbus.search.aggregation.metrics.CardinalityAggregation;
import com.phonepe.columbus.search.aggregation.metrics.StatsAggregation;
import com.phonepe.columbus.search.aggregator.Aggregator;
import com.phonepe.columbus.search.aggregator.bucket.FiltersAggregator;
import com.phonepe.columbus.search.query.Query;
import com.phonepe.columbus.search.query.compound.BoolQuery;
import com.phonepe.columbus.search.query.term.RangeQuery;
import com.phonepe.columbus.search.query.term.TermQuery;
import com.phonepe.columbus.storage.models.result.SearchResult;
import com.phonepe.arnold.core.elastic.ESStorageManager;
import com.phonepe.arnold.core.elastic.SearchIndexReferences;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.services.impl.ReviewFeedbackMetricsService.View;
import com.phonepe.arnold.models.es.ReviewFeedbackDocument;
import org.elasticsearch.ElasticsearchException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class ReviewFeedbackMetricsServiceTest {
    private static final long MONDAY = 1_767_551_400_000L; // 2026-01-05T00:00:00+05:30
    private ESStorageManager storageManager;
    private ReviewFeedbackMetricsService service;

    @BeforeEach
    void setUp() {
        storageManager = mock(ESStorageManager.class);
        service = new ReviewFeedbackMetricsService(storageManager,
                new com.phonepe.arnold.core.ArnoldCoreConfiguration());
    }

    @Test
    void testMetrics_shouldReturnEmptyMetricsBeforeIndicesAreCreated() {
        final var missing = new ElasticsearchException("type=index_not_found_exception");
        doThrow(missing).when(storageManager).search(anyString(), any(), any(), anyList(), anyList(), anyInt(), anyInt());
        doThrow(missing).when(storageManager).searchEntities(anyString(), any(), any(), anyList(), anyInt(), anyInt());

        final var response = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.DAY_MS, Map.of(), View.ALL);

        assertEquals(0, response.arnold().total());
        assertEquals(Map.of(), response.runs().status());
    }

    @Test
    void testMetrics_shouldSplitByOriginAndReviewerWithStatusCounts() {
        final var arnold = bucket(10, Map.of(
                "acceptance", terms("acceptance", Map.of("applied", 5L, "partially_applied", 1L,
                        "ignored", 2L, "not_applicable", 2L)),
                "suggestion", terms("suggestion", Map.of("1", 4L, "0", 6L)),
                "model", terms("model", Map.of("gpt", 10L)),
                "score", StatsAggregation.builder().name("score").count(10).average(0.8).minimum(0.1).maximum(1.0)
                        .build(),
                "weeks", FiltersAggregation.builder().name("weeks").buckets(Map.of(
                        "week_0", bucket(4, Map.of("acceptance", terms("acceptance", Map.of("applied", 2L)))),
                        "week_1", bucket(6, Map.of()))).build()));
        final var origins = new LinkedHashMap<String, FiltersAggregation.Bucket>();
        origins.put("arnold", arnold);
        origins.put("workflow", bucket(3, Map.of("acceptance", terms("acceptance", Map.of("ignored", 3L)))));
        origins.put("persona", bucket(4, Map.of("acceptance", terms("acceptance", Map.of("applied", 3L,
                "ignored", 1L)))));
        origins.put("ai", bucket(8, Map.of("acceptance", terms("acceptance", Map.of("applied", 8L)))));
        origins.put("human", bucket(5, Map.of()));
        stub(origins);

        final var response = service.metrics(MONDAY, MONDAY + 14 * ReviewFeedbackMetricsService.DAY_MS, Map.of(),
                View.ALL);

        assertEquals(10, response.arnold().total());
        assertEquals(Map.of("applied", 5L, "partially_applied", 1L, "ignored", 2L, "not_applicable", 2L),
                response.arnold().acceptance());
        assertEquals(0.8, response.arnold().score().average());
        assertEquals(Map.of("with_suggestion", 4L, "without_suggestion", 6L), response.arnold().suggestion());
        assertEquals(Map.of("gpt", 10L), response.arnold().model());
        assertEquals(2, response.arnold().weekly().size());
        assertEquals("2026-01-05", response.arnold().weekly().get(0).weekStart());
        assertEquals(Map.of("applied", 2L), response.arnold().weekly().get(0).acceptance());
        assertEquals(6, response.arnold().weekly().get(1).total());
        assertEquals(Map.of(), response.arnold().weekly().get(1).acceptance());
        assertEquals(3, response.workflow().total());
        assertNull(response.workflow().score().average());
        assertEquals(Map.of("applied", 3L, "ignored", 1L), response.personaSplit().persona().acceptance());
        assertEquals(0, response.personaSplit().general().total());
        assertEquals("arnold-bot", response.authorship().aiAuthor());
        assertEquals(Map.of("applied", 8L), response.authorship().ai().feedback().acceptance());
        assertEquals(5, response.authorship().human().feedback().total());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testMetrics_shouldFilterEachOptionByOtherSelectionsOnly() {
        final var originResults = FiltersAggregation.builder().name("origin")
                .buckets(Map.of("arnold", bucket(4, Map.of()))).build();
        final SearchResult<Object> feedback = SearchResult.builder().aggregations(Map.of(
                "matching", matching("matching", originResults),
                "status", matching("status", terms("values", Map.of("applied", 4L, "ignored", 1L))),
                "model", matching("model", terms("values", Map.of("gpt", 4L))),
                "hasSuggestion", matching("hasSuggestion", terms("values", Map.of("1", 4L))))).build();
        doReturn(feedback).when(storageManager).search(eq("CORE_REVIEWS"), any(), any(), anyList(), anyList(),
                eq(0), eq(0));

        final var response = service.metrics(null, null,
                Map.of("project", "arnold", "status", "applied", "hasSuggestion", true, "unknown", "x", "model", " "),
                View.EFFECTIVENESS);

        final ArgumentCaptor<List<Aggregator>> captor = ArgumentCaptor.forClass(List.class);
        final var query = ArgumentCaptor.forClass(Query.class);
        verify(storageManager).search(eq("CORE_REVIEWS"), query.capture(), any(), anyList(), captor.capture(), eq(0),
                eq(0));
        final var clauses = ((BoolQuery) query.getValue()).getFilterClauses();
        assertEquals(2, clauses.size());
        assertTrue(clauses.stream().anyMatch(clause -> clause instanceof RangeQuery range
                && "noteCreatedAt".equals(range.getField())));
        verify(storageManager).searchEntities(eq(SearchIndexReferences.CHANGE_REQUESTS), any(), any(), anyList(), anyInt(), anyInt());
        verify(storageManager).search(eq(SearchIndexReferences.COMMENTS), any(), any(), anyList(), anyList(),
                anyInt(), anyInt());
        final var status = TermQuery.builder().field("acceptanceStatus.keyword").value("applied").build();
        final var suggestion = TermQuery.builder().field("hasSuggestion").value(true).build();
        final var project = TermQuery.builder().field("project.projectName.keyword").value("arnold").build();
        final var matching = (FiltersAggregator) captor.getValue().get(0);
        assertEquals(3, matchingClauses(matching).size());
        assertTrue(matchingClauses(matching).containsAll(List.of(project, status, suggestion)));
        final var facets = captor.getValue().subList(1, captor.getValue().size()).stream()
                .map(FiltersAggregator.class::cast).toList();
        final var statusFacet = facets.stream().filter(facet -> "status".equals(facet.getName())).findFirst().orElseThrow();
        final var modelFacet = facets.stream().filter(facet -> "model".equals(facet.getName())).findFirst().orElseThrow();
        assertEquals(2, matchingClauses(statusFacet).size());
        assertTrue(matchingClauses(statusFacet).containsAll(List.of(project, suggestion)));
        assertEquals(matchingClauses(matching), matchingClauses(modelFacet));
        final var origin = (FiltersAggregator) matching.getSubAggregators().get(0);
        assertEquals(List.of("arnold", "workflow", "ai", "human", "persona", "general"), List.copyOf(origin.getFilters().keySet()));
        final var workflow = (BoolQuery) origin.getFilters().get("workflow");
        assertEquals(List.of(TermQuery.builder().field("reviewer.username.keyword").value("arnold-bot").build()),
                workflow.getFilterClauses());
        assertEquals(List.of(origin.getFilters().get("arnold")), workflow.getMustNotClauses());
        assertEquals(30 * ReviewFeedbackMetricsService.DAY_MS, response.to() - response.from());
        assertEquals(4, response.arnold().total());
        assertEquals(List.of("applied", "ignored"), response.filterOptions().get("status").stream().sorted().toList());
        assertEquals(List.of("gpt"), response.filterOptions().get("model"));
        assertEquals(List.of("true"), response.filterOptions().get("hasSuggestion"));
        assertNull(response.runs());
        verifyNoMoreInteractions(storageManager);
    }

    @Test
    void testMetrics_shouldScopeUsageFiltersToApplicableActivity() {
        final var repository = TermQuery.builder().field("repositoryId.keyword").value("42").build();
        final var status = TermQuery.builder().field("status.keyword").value("failed").build();
        final SearchResult<Object> options = SearchResult.builder().aggregations(Map.of(
                "usageRepositoryId", terms("usageRepositoryId", Map.of("42", 2L, "43", 1L, "44", 1L)),
                "usageStatus", terms("usageStatus", Map.of("failed", 1L)))).build();
        doReturn(options).when(storageManager).search(eq(SearchIndexReferences.ANALYSIS_RUNS), any(), any(),
                anyList(), anyList(), eq(0), eq(0));
        final SearchResult<Object> projects = SearchResult.builder().aggregations(Map.of(
                "project", FiltersAggregation.builder().name("project").buckets(Map.of(
                        "42", bucket(1, Map.of("projectPath", terms("projectPath", Map.of("team-a/api", 1L)))),
                        "43", bucket(1, Map.of("projectPath", terms("projectPath", Map.of("team-b/api", 1L)))),
                        "44", bucket(0, Map.of()))).build())).build();
        doReturn(projects).when(storageManager).search(eq(SearchIndexReferences.CHANGE_REQUESTS), any(), any(),
                anyList(), anyList(), eq(0), eq(0));

        final var response = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.WEEK_MS,
                Map.of("usageRepositoryId", "42", "usageStatus", "failed"), View.USAGE);

        assertNull(response.authorship());
        verify(storageManager, never()).search(eq("CORE_REVIEWS"), any(), any(), anyList(), anyList(), anyInt(), anyInt());
        assertEquals(List.of("42", "43", "44"),
                response.filterOptions().get("usageRepositoryId").stream().sorted().toList());
        assertEquals(Map.of("42", "team-a/api", "43", "team-b/api"), response.usageProjectPaths());
        assertEquals(List.of("failed"), response.filterOptions().get("usageStatus"));
        final var activities = ArgumentCaptor.forClass(Query.class);
        verify(storageManager, times(5)).search(eq(SearchIndexReferences.ANALYSIS_RUNS), activities.capture(), any(),
                anyList(), anyList(), eq(0), eq(0));
        final var optionsQuery = (BoolQuery) activities.getAllValues().get(0);
        assertEquals("1", optionsQuery.getMinimumMatch());
        final var expectedDates = Map.of("analysis_run", "createdAt", "group_analysis_run", "createdAt",
                "smart_diff", "requestedAt");
        final var optionBranches = optionsQuery.getShouldClauses().stream()
                .map(query -> ((BoolQuery) query).getFilterClauses()).toList();
        assertEquals(3, optionBranches.size());
        expectedDates.forEach((type, date) -> assertTrue(optionBranches.contains(List.of(
                RangeQuery.builder().field(date).from(MONDAY).to(MONDAY + ReviewFeedbackMetricsService.WEEK_MS)
                        .includeUpper(false).build(),
                TermQuery.builder().field("type.keyword").value(type).build()))));
        final var queries = activities.getAllValues().subList(1, 5).stream()
                .map(query -> ((BoolQuery) query).getFilterClauses()).toList();
        assertEquals(List.of(true, true, true, false), queries.stream().map(clauses -> clauses.contains(repository)).toList());
        assertEquals(List.of(true, true, false, true), queries.stream().map(clauses -> clauses.contains(status)).toList());
        final var engagement = ArgumentCaptor.forClass(Query.class);
        verify(storageManager).search(eq(SearchIndexReferences.REVIEW_ENGAGEMENT), engagement.capture(), any(),
                anyList(), anyList(), eq(0), eq(0));
        assertEquals(List.of(repository), ((BoolQuery) engagement.getValue()).getFilterClauses().stream()
                .filter(TermQuery.class::isInstance).toList());
    }

    @Test
    void testMetrics_shouldSkipUsageOptionSearchesWhenClientAlreadyHasThem() {
        final var response = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.WEEK_MS,
                Map.of("usageStatus", "failed"), View.USAGE, false);

        assertEquals(Map.of(), response.filterOptions());
        assertEquals(Map.of(), response.usageProjectPaths());
        assertEquals(0, response.runs().total());
        verify(storageManager, times(4)).search(eq(SearchIndexReferences.ANALYSIS_RUNS), any(), any(), anyList(),
                anyList(), eq(0), eq(0));
        verify(storageManager, never()).search(eq(SearchIndexReferences.CHANGE_REQUESTS), any(), any(), anyList(),
                anyList(), eq(0), eq(0));
    }

    @Test
    void testMetrics_shouldKeepUsageDataWhenProjectPathLookupFails() {
        final SearchResult<Object> options = SearchResult.builder().aggregations(Map.of(
                "usageRepositoryId", terms("usageRepositoryId", Map.of("42", 1L)),
                "duration", stats("duration", 1, 2_000, 2_000))).build();
        doReturn(options).when(storageManager).search(eq(SearchIndexReferences.ANALYSIS_RUNS), any(), any(), anyList(),
                anyList(), eq(0), eq(0));
        doAnswer(invocation -> { throw new IOException("connection reset"); })
                .doThrow(new ElasticsearchException("lookup failed")).when(storageManager).search(
                        eq(SearchIndexReferences.CHANGE_REQUESTS), any(), any(), anyList(), anyList(), eq(0), eq(0));

        for (var attempt = 0; attempt < 2; attempt++) {
            final var response = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.WEEK_MS, Map.of(),
                    View.USAGE);
            assertEquals(List.of("42"), response.filterOptions().get("usageRepositoryId"));
            assertEquals(Map.of(), response.usageProjectPaths());
            assertEquals(1, response.runs().total());
        }
    }

    @Test
    void testMetrics_shouldRejectInvalidRange() {
        assertThrows(ArnoldError.class, () -> service.metrics(10L, 5L, Map.of(), View.ALL));
        assertThrows(ArnoldError.class, () -> service.metrics(0L, ReviewFeedbackMetricsService.MAX_RANGE_MS + 1,
                Map.of(), View.ALL));
    }

    @Test
    void testWeekStarts_shouldAlignToMondayAndCapBuckets() {
        final var wednesday = MONDAY + 2 * ReviewFeedbackMetricsService.DAY_MS;

        final var weeks = ReviewFeedbackMetricsService.weekStarts(wednesday,
                MONDAY + 2 * ReviewFeedbackMetricsService.WEEK_MS);
        final var capped = ReviewFeedbackMetricsService.weekStarts(MONDAY,
                MONDAY + 52 * ReviewFeedbackMetricsService.WEEK_MS);

        assertEquals(List.of(wednesday, MONDAY + ReviewFeedbackMetricsService.WEEK_MS), weeks);
        assertEquals(ReviewFeedbackMetricsService.MAX_WEEKS, capped.size());
        assertEquals(MONDAY + 51 * ReviewFeedbackMetricsService.WEEK_MS, capped.get(capped.size() - 1));
    }

    @Test
    void testMetrics_shouldSummariseRunsDiffsAndFocusRatingsWithoutFetchingTitles() {
        final SearchResult<Object> runs = SearchResult.builder().aggregations(Map.of(
                "duration", stats("duration", 4, 2_000, 8_000),
                "findings", stats("findings", 4, 0, 12),
                "posted", stats("posted", 4, 0, 9),
                "tokens", stats("tokens", 4, 0, 500),
                "outcome", terms("outcome", Map.of("SUCCEEDED", 4L)),
                "groups", CardinalityAggregation.builder().name("groups").count(2).build(),
                "count", stats("count", 3, 0, 3),
                "areas", terms("areas", Map.of("tests", 2L, "naming", 1L)))).build();
        doReturn(runs).when(storageManager).search(eq(SearchIndexReferences.ANALYSIS_RUNS), any(), any(), anyList(),
                anyList(), anyInt(), anyInt());
        final SearchResult<Object> engagement = SearchResult.builder().aggregations(Map.of(
                "reviewers", CardinalityAggregation.builder().name("reviewers").count(5).build(),
                "rated", stats("rated", 1, 0, 4),
                "useful", stats("useful", 1, 0, 3),
                "notUseful", stats("notUseful", 1, 0, 1),
                "usefulAreas", terms("usefulAreas", Map.of("tests", 3L)),
                "notUsefulAreas", terms("notUsefulAreas", Map.of("style", 1L)),
                "weeks", FiltersAggregation.builder().name("weeks").buckets(Map.of("week_0", bucket(1, Map.of(
                        "useful", stats("useful", 1, 0, 3), "notUseful", stats("notUseful", 1, 0, 1)))))
                        .build())).build();
        doReturn(engagement).when(storageManager).search(eq(SearchIndexReferences.REVIEW_ENGAGEMENT), any(), any(),
                anyList(), anyList(), anyInt(), anyInt());

        final var response = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.WEEK_MS, Map.of(), View.USAGE);

        assertEquals(4, response.runs().total());
        assertEquals(2_000.0, response.runs().averageDurationMs());
        assertEquals(12, response.runs().findings());
        assertEquals(9, response.runs().postedFindings());
        assertEquals(500, response.runs().totalTokens());
        assertEquals(Map.of("SUCCEEDED", 4L), response.runs().outcome());
        assertEquals(2, response.groupRuns().groups());
        assertEquals(2_000.0, response.groupRuns().averageDurationMs());
        assertEquals(2_000.0, response.smartDiffs().averageDurationMs());
        assertEquals(5, response.engagement().reviewers());
        assertEquals(3, response.engagement().focusAreasGenerated());
        assertEquals(75.0, response.engagement().focusUsefulRate());
        assertEquals(3, response.engagement().weekly().get(0).useful());
        assertEquals(List.of(), response.engagement().areas());
        verify(storageManager, never()).search(anyString(), any(), any(), anyList(),
                argThat(aggregators -> aggregators.stream().map(Aggregator::getName)
                        .anyMatch(List.of("areas", "usefulAreas", "notUsefulAreas")::contains)), eq(0), eq(0));

        final var legacy = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.WEEK_MS, Map.of(), View.ALL);
        assertEquals(List.of("tests", "style", "naming"),
                legacy.engagement().areas().stream().map(area -> area.area()).toList());
        verify(storageManager).search(eq(SearchIndexReferences.REVIEW_ENGAGEMENT), any(), any(), anyList(),
                argThat(aggregators -> aggregators.stream().anyMatch(agg -> "usefulAreas".equals(agg.getName()))),
                eq(0), eq(0));
    }

    @Test
    void testMetrics_shouldLeaveAverageDurationEmpty_whenNoRunsMatched() {
        stub(Map.of());
        final SearchResult<Object> runs = SearchResult.builder()
                .aggregations(Map.of("duration", stats("duration", 0, 0, 0))).build();
        doReturn(runs).when(storageManager).search(eq(SearchIndexReferences.ANALYSIS_RUNS), any(), any(), anyList(),
                anyList(), anyInt(), anyInt());

        final var response = service.metrics(MONDAY, MONDAY + ReviewFeedbackMetricsService.WEEK_MS, Map.of(), View.USAGE);

        assertNull(response.runs().averageDurationMs());
        assertNull(response.groupRuns().averageDurationMs());
        assertNull(response.smartDiffs().averageDurationMs());
    }

    private void stub(final Map<String, FiltersAggregation.Bucket> origins) {
        final SearchResult<ReviewFeedbackDocument> result = SearchResult.<ReviewFeedbackDocument>builder()
                .aggregations(Map.of("origin", FiltersAggregation.builder().name("origin").buckets(origins).build()))
                .build();
        doReturn(result).when(storageManager).search(anyString(), any(), any(), anyList(), anyList(), anyInt(), anyInt());
    }

    private static FiltersAggregation.Bucket bucket(final long count, final Map<String, Aggregation> aggregations) {
        return FiltersAggregation.Bucket.builder().count(count).aggregations(aggregations).build();
    }

    private static FiltersAggregation matching(final String name, final Aggregation child) {
        return FiltersAggregation.builder().name(name)
                .buckets(Map.of("matching", bucket(4, Map.of(child.getName(), child)))).build();
    }

    private static List<Query> matchingClauses(final FiltersAggregator aggregator) {
        return ((BoolQuery) aggregator.getFilters().get("matching")).getFilterClauses();
    }

    private static StatsAggregation stats(final String name, final long count, final double average, final double sum) {
        return StatsAggregation.builder().name(name).count(count).average(average).sum(sum).build();
    }

    private static TermsAggregation terms(final String name, final Map<String, Long> counts) {
        return TermsAggregation.builder().name(name).buckets(counts.entrySet().stream()
                .map(entry -> TermsAggregation.Bucket.builder().key(entry.getKey()).count(entry.getValue()).build())
                .toList()).build();
    }
}
