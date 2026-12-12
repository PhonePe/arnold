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

import com.google.inject.Module;

import java.util.Collection;
import java.util.List;

/**
 * Extends the Arnold server with code that is not part of Arnold, such as an organisation's identity provider.
 *
 * <p>Implementations are discovered with {@link java.util.ServiceLoader}: list the class in
 * {@code META-INF/services/com.phonepe.arnold.plugin.ArnoldPlugin} and put the jar on the server classpath
 * ({@code /app/lib} in the image). Settings live under {@code plugins.<name>} in the server configuration.
 *
 * <p>Replace a core service by binding it with {@code OptionalBinder#setBinding}; contribute to a set, such as
 * {@code CredentialVerifier}, with a {@code Multibinder}.
 */
public interface ArnoldPlugin {

    /**
     * @return the key of this plugin's section under {@code plugins}; unique among loaded plugins
     */
    String name();

    /**
     * Called once, after configuration is loaded and before the injector is created.
     *
     * @return Guice modules installed alongside Arnold's own
     */
    default Collection<Module> modules(final PluginContext context) {
        return List.of();
    }
}
