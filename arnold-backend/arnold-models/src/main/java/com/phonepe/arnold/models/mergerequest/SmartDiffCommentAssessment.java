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

package com.phonepe.arnold.models.mergerequest;

import com.phonepe.arnold.models.request.AcceptanceStatus;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import javax.validation.constraints.DecimalMax;
import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Positive;
import javax.validation.constraints.Size;

@Value
@Builder
@Jacksonized
public class SmartDiffCommentAssessment {
    @NotNull
    @Positive
    Long noteId;
    @NotBlank
    @Size(max = 200)
    String discussionId;
    @NotNull
    AcceptanceStatus status;
    @NotNull
    @DecimalMin("0.0")
    @DecimalMax("1.0")
    Double score;
    @Size(max = 10000)
    String reasoning;
    Boolean hasSuggestion;
}
