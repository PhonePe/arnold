package com.phonepe.arnold.models.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;

@Value
@Builder
@Jacksonized
@JsonIgnoreProperties(ignoreUnknown = true)
public class SourceModelBackfillRequest {

    @Builder.Default
    boolean dryRun = true;

    /**
     * Model Clio recorded for Arnold-selected Copilot runs while it ignored the selection.
     */
    @Builder.Default
    @NotBlank
    String recordedModel = "gpt-5.6-sol";

    @Builder.Default
    @Min(1)
    @Max(10_000)
    int limit = 10_000;
}
