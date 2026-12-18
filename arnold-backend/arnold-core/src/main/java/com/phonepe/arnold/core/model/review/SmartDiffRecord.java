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

package com.phonepe.arnold.core.model.review;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.livetheoogway.crudstore.core.Id;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.models.analysis.ExecutionOptions;
import com.phonepe.arnold.models.analysis.TokenUsage;
import com.phonepe.arnold.models.mergerequest.SmartDiffGroup;

import java.util.List;
import java.util.Map;
import lombok.With;

public record SmartDiffRecord(String id, String headSha, String executionId, String status, String summary,
                              List<SmartDiffGroup> groups, long updatedAt, String errorMessage,
                              String commentAssessmentStatus, int assessedCommentCount, String requestedBy,
                              ExecutionOptions execution, long requestedAt, TokenUsage usage,
                              Long pipelineId, @With Map<Long, String> assessmentKeys)
        implements Id {
    private static final String NOT_REQUESTED = "not_requested";

    @JsonCreator
    public SmartDiffRecord(@JsonProperty("id") final String id,
                           @JsonProperty("headSha") final String headSha,
                           @JsonProperty("executionId") final String executionId,
                           @JsonProperty("status") final String status,
                           @JsonProperty("summary") final String summary,
                           @JsonProperty("groups") final List<SmartDiffGroup> groups,
                           @JsonProperty("updatedAt") final long updatedAt,
                           @JsonProperty("errorMessage") final String errorMessage,
                           @JsonProperty("commentAssessmentStatus") final String commentAssessmentStatus,
                           @JsonProperty("assessedCommentCount") final int assessedCommentCount,
                           @JsonProperty("requestedBy") final String requestedBy,
                           @JsonProperty("execution") final ExecutionOptions execution,
                           @JsonProperty("requestedAt") final long requestedAt,
                           @JsonProperty("usage") final TokenUsage usage,
                           @JsonProperty("pipelineId") final Long pipelineId,
                           @JsonProperty("assessmentKeys") final Map<Long, String> assessmentKeys) {
        this.id = id;
        this.headSha = headSha;
        this.executionId = executionId;
        this.status = status;
        this.summary = summary;
        this.groups = groups == null ? List.of() : List.copyOf(groups);
        this.updatedAt = updatedAt;
        this.errorMessage = errorMessage;
        this.commentAssessmentStatus = commentAssessmentStatus == null ? NOT_REQUESTED : commentAssessmentStatus;
        this.assessedCommentCount = assessedCommentCount;
        this.requestedBy = requestedBy;
        this.execution = execution;
        this.requestedAt = requestedAt;
        this.usage = usage;
        this.pipelineId = pipelineId;
        this.assessmentKeys = assessmentKeys == null ? Map.of() : Map.copyOf(assessmentKeys);
    }

    public SmartDiffRecord(final String id, final String headSha, final String executionId, final String status,
                           final String summary, final List<SmartDiffGroup> groups, final long updatedAt,
                           final String errorMessage, final String commentAssessmentStatus,
                           final int assessedCommentCount, final String requestedBy, final ExecutionOptions execution,
                           final long requestedAt, final TokenUsage usage, final Long pipelineId) {
        this(id, headSha, executionId, status, summary, groups, updatedAt, errorMessage, commentAssessmentStatus,
                assessedCommentCount, requestedBy, execution, requestedAt, usage, pipelineId, Map.of());
    }

    public SmartDiffRecord(final String id, final String headSha, final String executionId, final String status,
                           final String summary, final List<SmartDiffGroup> groups, final long updatedAt,
                           final String errorMessage, final String commentAssessmentStatus,
                           final int assessedCommentCount, final String requestedBy,
                           final ExecutionOptions execution, final long requestedAt, final TokenUsage usage) {
        this(id, headSha, executionId, status, summary, groups, updatedAt, errorMessage, commentAssessmentStatus,
                assessedCommentCount, requestedBy, execution, requestedAt, usage, null);
    }

    public SmartDiffRecord(final String id, final String headSha, final String executionId, final String status,
                           final String summary, final List<SmartDiffGroup> groups, final long updatedAt,
                           final String errorMessage, final String commentAssessmentStatus,
                           final int assessedCommentCount, final String requestedBy,
                           final ExecutionOptions execution, final long requestedAt) {
        this(id, headSha, executionId, status, summary, groups, updatedAt, errorMessage, commentAssessmentStatus,
                assessedCommentCount, requestedBy, execution, requestedAt, null);
    }

    public SmartDiffRecord(final String id, final String headSha, final String executionId, final String status,
                           final String summary, final List<SmartDiffGroup> groups, final long updatedAt,
                           final String errorMessage, final String commentAssessmentStatus,
                           final int assessedCommentCount, final String requestedBy,
                           final ExecutionOptions execution) {
        this(id, headSha, executionId, status, summary, groups, updatedAt, errorMessage, commentAssessmentStatus,
                assessedCommentCount, requestedBy, execution, 0);
    }

    public SmartDiffRecord(final String id, final String headSha, final String status,
                           final List<SmartDiffGroup> groups, final long updatedAt, final String errorMessage) {
        this(id, headSha, null, status, null, groups, updatedAt, errorMessage, NOT_REQUESTED, 0, null, null);
    }

    public SmartDiffRecord(final String id, final String headSha, final String executionId, final String status,
                           final String summary, final List<SmartDiffGroup> groups, final long updatedAt,
                           final String errorMessage) {
        this(id, headSha, executionId, status, summary, groups, updatedAt, errorMessage, NOT_REQUESTED, 0, null, null);
    }

    public SmartDiffRecord withPipelineId(final Long value) {
        return new SmartDiffRecord(id, headSha, executionId, status, summary, groups, updatedAt, errorMessage,
                commentAssessmentStatus, assessedCommentCount, requestedBy, execution, requestedAt, usage, value,
                assessmentKeys);
    }

    public static String key(final VersionControlProviderType provider, final long projectId, final long iid,
                             final String headSha) {
        return "smart-diff:" + provider.name().toLowerCase(java.util.Locale.ROOT) + ":" + projectId + ":" + iid
                + ":" + headSha;
    }
}
