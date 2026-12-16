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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.google.inject.Guice;
import com.google.inject.Module;
import com.google.inject.multibindings.OptionalBinder;
import com.phonepe.arnold.core.services.ModelCatalog;
import com.phonepe.arnold.plugin.ArnoldPlugin;
import com.phonepe.arnold.plugin.PluginContext;
import com.phonepe.arnold.server.ArnoldConfiguration;
import io.dropwizard.jackson.Jackson;
import io.dropwizard.jersey.validation.Validators;
import io.dropwizard.setup.Environment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.validation.constraints.NotBlank;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class PluginModuleTest {

    private static final ObjectMapper MAPPER = Jackson.newObjectMapper();
    private static final ModelCatalog DEFAULT = List::of;

    public record Settings(@NotBlank String token) { }
    public record PortSettings(int port) { }

    private Environment environment;

    @BeforeEach
    void setUp() {
        environment = new Environment("test", MAPPER, Validators.newValidatorFactory(), new com.codahale.metrics.MetricRegistry(),
                getClass().getClassLoader(), new com.codahale.metrics.health.HealthCheckRegistry(), new io.dropwizard.Configuration());
    }

    private PluginModule module(final Map<String, JsonNode> settings, final ArnoldPlugin... plugins) {
        final var configuration = new ArnoldConfiguration();
        configuration.setPlugins(settings);
        final var module = new PluginModule(new Plugins(List.of(plugins)));
        module.setConfiguration(configuration);
        module.setEnvironment(environment);
        return module;
    }

    private static ArnoldPlugin plugin(final String name, final java.util.function.Function<PluginContext, Collection<Module>> modules) {
        return new ArnoldPlugin() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Collection<Module> modules(final PluginContext context) {
                return modules.apply(context);
            }
        };
    }

    @Test
    void testConfigure_shouldReplaceCoreDefault_whenPluginSetsBinding() {
        final ModelCatalog replacement = List::of;
        final var module = module(Map.of(), plugin("catalog", context -> List.of(binder ->
                OptionalBinder.newOptionalBinder(binder, ModelCatalog.class).setBinding().toInstance(replacement))));

        final var injector = Guice.createInjector(
                binder -> OptionalBinder.newOptionalBinder(binder, ModelCatalog.class).setDefault().toInstance(DEFAULT),
                module);

        assertSame(replacement, injector.getInstance(ModelCatalog.class));
    }

    @Nested
    class Config {

        @Test
        void testConfig_shouldUseEmptySettings_whenYamlPluginsKeyHasNoValue() throws Exception {
            final var config = Jackson.newObjectMapper(new YAMLFactory()).readValue("plugins:\n", ArnoldConfiguration.class);
            assertTrue(config.getPlugins().isEmpty());
        }

        @Test
        void testConfig_shouldReadAndValidateSection_whenPresent() {
            final var seen = new java.util.concurrent.atomic.AtomicReference<Settings>();
            final var module = module(Map.of("auth", MAPPER.valueToTree(Map.of("token", "secret"))),
                    plugin("auth", context -> {
                        seen.set(context.config(Settings.class).orElseThrow());
                        return List.of();
                    }));

            Guice.createInjector(module);

            assertEquals("secret", seen.get().token());
        }

        @Test
        void testConfig_shouldBeEmpty_whenSectionAbsent() {
            final var present = new java.util.concurrent.atomic.AtomicBoolean(true);
            final var module = module(Map.of(), plugin("auth", context -> {
                present.set(context.config(Settings.class).isPresent());
                return List.of();
            }));

            Guice.createInjector(module);

            assertFalse(present.get());
        }

        @Test
        void testConfig_shouldFailStartup_whenSectionFailsValidation() {
            final var module = module(Map.of("auth", MAPPER.valueToTree(Map.of("token", ""))),
                    plugin("auth", context -> {
                        context.config(Settings.class);
                        return List.of();
                    }));

            final var error = assertThrows(Exception.class, () -> Guice.createInjector(module));
            assertTrue(messages(error).contains("plugins.auth: token must not be blank"), messages(error));
        }

        @Test
        void testConfig_shouldFailStartup_whenSectionHasWrongShape() {
            final var secret = "dummy-secret-not-for-logs";
            final var module = module(Map.of("auth", MAPPER.valueToTree(Map.of("port", secret))),
                    plugin("auth", context -> {
                        context.config(PortSettings.class);
                        return List.of();
                    }));

            final var error = assertThrows(Exception.class, () -> Guice.createInjector(module));
            final var diagnostic = messages(error);
            assertTrue(diagnostic.contains("plugins.auth.port: expected int"), diagnostic);
            assertFalse(diagnostic.contains(secret));
        }

        private static String messages(final Throwable error) {
            final var all = new StringBuilder();
            for (var cause = error; cause != null; cause = cause.getCause()) {
                all.append(cause.getMessage()).append('\n');
            }
            return all.toString();
        }
    }
}
