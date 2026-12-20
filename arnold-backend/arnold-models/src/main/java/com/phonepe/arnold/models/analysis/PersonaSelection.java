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

package com.phonepe.arnold.models.analysis;

import java.util.List;

public record PersonaSelection(List<String> manualReviewPersonaIds, List<String> excludedReviewPersonaIds,
                              String selectionDigest, List<Pass> passes, int assignments, int assignmentLimit,
                              List<String> violations, Integer manualPickLimit, List<String> warnings) {
    public PersonaSelection {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public PersonaSelection(List<String> manualReviewPersonaIds, List<String> excludedReviewPersonaIds,
                            String selectionDigest, List<Pass> passes, int assignments, int assignmentLimit,
                            List<String> violations, Integer manualPickLimit) {
        this(manualReviewPersonaIds, excludedReviewPersonaIds, selectionDigest, passes, assignments, assignmentLimit,
                violations, manualPickLimit, null);
    }

    public record Pass(String passId, List<Reviewer> reviewers, int count, int limit) {
        public List<String> effectiveIds() {
            return reviewers.stream().filter(r -> !r.excluded()).map(Reviewer::id).toList();
        }
    }

    public record Reviewer(String id, String name, long version, List<String> sources, boolean excluded) { }
}
