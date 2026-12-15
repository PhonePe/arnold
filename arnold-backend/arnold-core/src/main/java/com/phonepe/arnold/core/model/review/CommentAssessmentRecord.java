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

import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import java.util.Locale;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.livetheoogway.crudstore.core.Id;
import com.phonepe.arnold.models.request.AcceptanceStatus;
import lombok.Builder;

/**
 * Smart-diff assessment of whether a review comment was addressed at {@code assessedSha}. Kept apart from the
 * review-feedback index so open-MR assessments do not skew merged-MR effectiveness metrics.
 */
public record CommentAssessmentRecord(String id, long projectId, long mrIid, long noteId, String discussionId,
                                      AcceptanceStatus acceptanceStatus, Double score, String reasoning,
                                      Boolean hasSuggestion, String assessedSha, long assessedAt) implements Id {

    @Builder
    @JsonCreator
    public CommentAssessmentRecord(@JsonProperty("id") final String id,
                                   @JsonProperty("projectId") final long projectId,
                                   @JsonProperty("mrIid") final long mrIid,
                                   @JsonProperty("noteId") final long noteId,
                                   @JsonProperty("discussionId") final String discussionId,
                                   @JsonProperty("acceptanceStatus") final AcceptanceStatus acceptanceStatus,
                                   @JsonProperty("score") final Double score,
                                   @JsonProperty("reasoning") final String reasoning,
                                   @JsonProperty("hasSuggestion") final Boolean hasSuggestion,
                                   @JsonProperty("assessedSha") final String assessedSha,
                                   @JsonProperty("assessedAt") final long assessedAt) {
        this.id = id;
        this.projectId = projectId;
        this.mrIid = mrIid;
        this.noteId = noteId;
        this.discussionId = discussionId;
        this.acceptanceStatus = acceptanceStatus;
        this.score = score;
        this.reasoning = reasoning;
        this.hasSuggestion = hasSuggestion;
        this.assessedSha = assessedSha;
        this.assessedAt = assessedAt;
    }

    public static String key(final long projectId, final long iid, final long noteId) {
        return key(VersionControlProviderType.GITLAB, projectId, iid, noteId);
    }

    public static String key(final VersionControlProviderType provider, final long projectId,
                             final long iid, final long noteId) {
        return "comment-assessment:" + provider.name().toLowerCase(Locale.ROOT)
                + ":" + projectId + ":" + iid + ":" + noteId;
    }
}
