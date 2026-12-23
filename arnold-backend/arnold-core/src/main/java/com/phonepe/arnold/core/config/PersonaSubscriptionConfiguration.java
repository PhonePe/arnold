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

import com.phonepe.arnold.models.analysis.StartAnalysisRequest;
import lombok.Data;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;

@Data
public class PersonaSubscriptionConfiguration {
    @Min(0) @Max(StartAnalysisRequest.MAX_MANUAL_PERSONAS) private int maxManualPicks = 3;
    @Min(1) private int maxPerScope = 12;
    @Min(1) private int maxPerPass = 12;
    @Min(1) private int maxGroupAssignments = 60;
}
