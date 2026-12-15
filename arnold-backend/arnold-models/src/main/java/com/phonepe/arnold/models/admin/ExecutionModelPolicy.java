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
