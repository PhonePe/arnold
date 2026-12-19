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

package com.phonepe.arnold.core.services;

import com.phonepe.arnold.core.services.AnalysisExecutionService.PreparedSelection;
import java.util.Map;

/**
 * Dispatches review workflow jobs to the configured runner mode.
 */
public interface RunnerDispatcher {

    /**
     * Newline-separated {@code repositoryId=pullRequestUrl} entries for group jobs on GitHub. The dispatcher replaces
     * it with {@code SCM_GITHUB_TOKENS}, a JSON map of repository id to installation token.
     */
    String GROUP_PULL_REQUESTS = "GROUP_PULL_REQUESTS";

    /**
     * @param variables job variables, exposed to the runner as environment variables
     * @return the job id assigned by the runner mode
     */
    long submit(Map<String, String> variables);

    default long submit(final Map<String, String> variables, final PreparedSelection selection) {
        return submit(variables);
    }

    /**
     * @return a web URL for the job, or null when unavailable
     */
    String jobUrl(long jobId);
}
