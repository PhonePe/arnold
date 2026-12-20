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

package com.phonepe.arnold.models.es;

import java.util.List;

/**
 * One analysis run across a merge request group, as opposed to a single-MR {@link AnalysisRunDocument}.
 */
public record GroupAnalysisRunDocument(
        String id,
        String type,
        String groupId,
        String groupName,
        String status,
        String invokedBy,
        int memberCount,
        List<String> reviewPersonaIds,
        List<String> personaVersions,
        int findingCount,
        int postedFindings,
        int failedFindings,
        Long pipelineId,
        long createdAt,
        long updatedAt,
        long durationMs,
        Long totalTokens,
        int personaSourceVersion,
        List<String> manualReviewPersonaIds,
        List<String> automaticReviewPersonaIds,
        List<String> combinedReviewPersonaIds,
        List<MemberSelection> memberSelections
) {
    public static final String DOCUMENT_TYPE = "group_analysis_run";

    public record MemberSelection(String mergeRequestId, List<String> manualReviewPersonaIds,
                                  List<String> automaticReviewPersonaIds) { }
}
