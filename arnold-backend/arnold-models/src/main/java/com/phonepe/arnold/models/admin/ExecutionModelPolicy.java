package com.phonepe.arnold.models.admin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.phonepe.arnold.models.analysis.HarnessOption;

import java.util.List;

public record ExecutionModelPolicy(ProviderPolicy copilot, ProviderPolicy opencode) {
    public ExecutionModelPolicy {
        if (copilot == null) copilot = new ProviderPolicy(false, List.of());
        if (opencode == null) opencode = new ProviderPolicy(false, List.of());
    }

    @JsonIgnoreProperties("disabledModels")
    public record ProviderPolicy(boolean disabled, List<String> enabledModels) {
        public ProviderPolicy {
            if (enabledModels == null) enabledModels = List.of();
        }
    }

    public record ProviderUpdate(Boolean disabled, List<String> enabledModels) {}

    public record UpdateRequest(String revision, ProviderUpdate copilot, ProviderUpdate opencode) {}

    public record SavedPolicy(ExecutionModelPolicy policy, String revision) {}

    public record Settings(ExecutionModelPolicy policy, List<HarnessOption> harnesses, String revision) {}
}
