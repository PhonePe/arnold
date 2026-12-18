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

package com.phonepe.arnold.core.config;

import lombok.Data;

@Data
public class AnalysisConfiguration {
    /**
     * How review personas reach the Clio Improve pipeline: {@code INLINE} sends full definitions as
     * {@code REVIEW_PERSONAS_JSON}; {@code FETCH} sends only {@code REVIEW_PERSONA_REFS} ({@code id@version,...}) and
     * Clio fetches the definitions from {@code GET /analysis-callbacks/v1/runs/{runId}/personas}.
     */
    private PersonaDelivery personaDelivery = PersonaDelivery.INLINE;
    @javax.validation.constraints.Min(0)
    private int maxInlinePersonaBytes = 8192;

    /**
     * SCM username that posts AI review comments (e.g. the bot account behind the runner token, or
     * {@code <app-slug>[bot]} for a GitHub App). Comment metrics count comments by this author as AI.
     */
    private String aiCommentAuthor = "arnold-bot";

    public enum PersonaDelivery {
        INLINE,
        FETCH
    }
}
