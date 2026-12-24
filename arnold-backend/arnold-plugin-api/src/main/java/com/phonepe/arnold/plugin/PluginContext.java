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

import io.dropwizard.setup.Environment;

import java.util.Optional;

/**
 * What a plugin can see while it builds its modules.
 */
public interface PluginContext {

    /**
     * Reads this plugin's {@code plugins.<name>} section with the server's object mapper and validates it.
     *
     * @return empty when the section is absent
     * @throws IllegalArgumentException when the section cannot be read or fails validation
     */
    <T> Optional<T> config(Class<T> type);

    /**
     * The server environment: lifecycle, metrics, health checks, object mapper and validator.
     */
    Environment environment();
}
