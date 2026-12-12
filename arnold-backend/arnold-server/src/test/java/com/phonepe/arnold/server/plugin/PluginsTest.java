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
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PluginsTest {

    private static ArnoldPlugin named(final String name) {
        return () -> name;
    }

    private record Source(String name) implements ArnoldPlugin, ConfigurationSourcePlugin {
        @Override
        public ConfigurationSourceProvider configurationSource(final ConfigurationSourceProvider defaultSource) {
            return path -> new ByteArrayInputStream(
                    (new String(defaultSource.open(path).readAllBytes(), StandardCharsets.UTF_8) + name)
                            .getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void testConstructor_shouldReject_whenNamesRepeat() {
        assertThrows(IllegalStateException.class, () -> new Plugins(List.of(named("a"), named("a"))));
    }

    @Test
    void testConstructor_shouldReject_whenNameIsBlank() {
        assertThrows(IllegalStateException.class, () -> new Plugins(List.of(named(" "))));
    }

    @Test
    void testConfigurationSource_shouldReturnDefault_whenNoSourcePlugin() {
        final ConfigurationSourceProvider base = path -> null;

        assertSame(base, new Plugins(List.of(named("a"))).configurationSource(base));
    }

    @Test
    void testConfigurationSource_shouldChainInLoadOrder_whenSeveralSourcePlugins() throws Exception {
        final ConfigurationSourceProvider base = path -> new ByteArrayInputStream("base".getBytes(StandardCharsets.UTF_8));
        final var source = new Plugins(List.of(new Source("-one"), named("plain"), new Source("-two")))
                .configurationSource(base);

        assertEquals("base-one-two", new String(source.open("x").readAllBytes(), StandardCharsets.UTF_8));
    }

    @Test
    void testDiscover_shouldLoadNothing_whenNoPluginJars() {
        assertEquals(List.of(), Plugins.discover().all());
    }
}
