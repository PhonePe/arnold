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

package com.phonepe.arnold.server.plugin;

import com.phonepe.arnold.server.ArnoldConfiguration;
import lombok.extern.slf4j.Slf4j;
import ru.vyarus.dropwizard.guice.module.support.DropwizardAwareModule;

import java.util.HashSet;

/**
 * Installs plugin modules. Guicey supplies configuration and environment before {@link #configure()}, so plugins
 * build their modules from loaded settings rather than from state captured during bootstrap.
 */
@Slf4j
public class PluginModule extends DropwizardAwareModule<ArnoldConfiguration> {

    private final Plugins plugins;

    public PluginModule(final Plugins plugins) {
        this.plugins = plugins;
    }

    @Override
    protected void configure() {
        final var configured = new HashSet<>(configuration().getPlugins().keySet());
        for (final var plugin : plugins.all()) {
            configured.remove(plugin.name());
            final var context = new DefaultPluginContext(plugin.name(), configuration().getPlugins(), environment());
            plugin.modules(context).forEach(this::install);
        }
        configured.forEach(name -> log.warn("plugins.{} is configured but no plugin with that name is loaded", name));
    }
}
