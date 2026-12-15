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

import com.phonepe.arnold.plugin.ArnoldPlugin;
import com.phonepe.arnold.plugin.ConfigurationSourcePlugin;
import io.dropwizard.configuration.ConfigurationSourceProvider;
import lombok.extern.slf4j.Slf4j;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.ServiceLoader;

/**
 * The plugins found on the classpath. Only {@link ArnoldPlugin} implementations are loaded; bare Guice modules on the
 * classpath are ignored, so a stray jar cannot inject bindings.
 */
@Slf4j
public final class Plugins {

    private final List<ArnoldPlugin> loaded;

    public Plugins(final List<ArnoldPlugin> loaded) {
        final var names = new HashSet<String>();
        for (final var plugin : loaded) {
            final var name = plugin.name();
            if (name == null || name.isBlank() || !names.add(name)) {
                throw new IllegalStateException("Plugin names must be unique and non-blank: " + name);
            }
        }
        this.loaded = List.copyOf(loaded);
        loaded.forEach(plugin -> log.info("Loaded plugin '{}' ({})", plugin.name(), plugin.getClass().getName()));
    }

    public static Plugins discover() {
        return new Plugins(ServiceLoader.load(ArnoldPlugin.class).stream().map(ServiceLoader.Provider::get).toList());
    }

    public List<ArnoldPlugin> all() {
        return loaded;
    }

    /**
     * Applies every {@link ConfigurationSourcePlugin} in ascending plugin-name order; each receives the source chosen so far.
     */
    public ConfigurationSourceProvider configurationSource(final ConfigurationSourceProvider defaultSource) {
        var source = defaultSource;
        for (final var plugin : loaded.stream().sorted(Comparator.comparing(ArnoldPlugin::name)).toList()) {
            if (plugin instanceof ConfigurationSourcePlugin sourcePlugin) {
                source = sourcePlugin.configurationSource(source);
            }
        }
        return source;
    }
}
