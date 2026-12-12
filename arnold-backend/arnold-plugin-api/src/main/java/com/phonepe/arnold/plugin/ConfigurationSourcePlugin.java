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

package com.phonepe.arnold.plugin;

import io.dropwizard.configuration.ConfigurationSourceProvider;

/**
 * Optional capability for a plugin that loads the server configuration from somewhere other than a file, such as a
 * configuration service. It runs during bootstrap, before configuration exists, so it can only read the
 * environment. Environment variable substitution is applied to whatever source it returns.
 */
public interface ConfigurationSourcePlugin {

    /**
     * @param defaultSource the file-based source the server would otherwise use
     * @return the source to read configuration from; return {@code defaultSource} to leave it unchanged
     */
    ConfigurationSourceProvider configurationSource(ConfigurationSourceProvider defaultSource);
}
