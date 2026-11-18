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
