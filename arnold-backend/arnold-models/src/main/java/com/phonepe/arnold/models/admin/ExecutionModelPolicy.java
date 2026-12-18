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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.phonepe.arnold.models.analysis.HarnessOption;

import java.util.List;

public record ExecutionModelPolicy(ProviderPolicy copilot, ProviderPolicy opencode) {
    public ExecutionModelPolicy {
        if (copilot == null) copilot = new ProviderPolicy(false, List.of());
        if (opencode == null) opencode = new ProviderPolicy(false, List.of());
    }

    @JsonIgnoreProperties({"disabledModels", "customOrder"})
    public record ProviderPolicy(boolean disabled, List<String> enabledModels, String defaultModelId) {
        public ProviderPolicy {
            if (enabledModels == null) enabledModels = List.of();
        }

        public ProviderPolicy(final boolean disabled, final List<String> enabledModels) {
            this(disabled, enabledModels, null);
        }
    }

    public record ProviderUpdate(Boolean disabled, List<String> enabledModels, @JsonIgnore String requestedDefaultId,
                                 @JsonIgnore boolean hasDefaultModelId) {
        public ProviderUpdate(final Boolean disabled, final List<String> enabledModels) {
            this(disabled, enabledModels, null, false);
        }

        public ProviderUpdate(final Boolean disabled, final List<String> enabledModels, final String defaultModelId) {
            this(disabled, enabledModels, defaultModelId, true);
        }

        public String defaultModelId() {
            return requestedDefaultId;
        }

        @JsonCreator
        public static ProviderUpdate fromJson(@JsonProperty("disabled") final Boolean disabled,
                                              @JsonProperty("enabledModels") final List<String> enabledModels,
                                              @JsonProperty("defaultModelId") final JsonNode defaultModelId) {
            if (defaultModelId == null) return new ProviderUpdate(disabled, enabledModels);
            if (!defaultModelId.isNull() && !defaultModelId.isTextual()) {
                throw new IllegalArgumentException("defaultModelId must be a string or null");
            }
            return new ProviderUpdate(disabled, enabledModels, defaultModelId.textValue());
        }

        @JsonGetter("defaultModelId")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public JsonNode defaultModelIdJson() {
            if (!hasDefaultModelId) return null;
            return requestedDefaultId == null ? NullNode.getInstance() : TextNode.valueOf(requestedDefaultId);
        }
    }

    public record UpdateRequest(String revision, ProviderUpdate copilot, ProviderUpdate opencode) {}

    public record SavedPolicy(ExecutionModelPolicy policy, String revision) {}

    public record Settings(ExecutionModelPolicy policy, List<HarnessOption> harnesses, String revision) {}
}
