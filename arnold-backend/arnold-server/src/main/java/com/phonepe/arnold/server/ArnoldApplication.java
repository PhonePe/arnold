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

package com.phonepe.arnold.server;

import com.google.inject.Module;
import com.phonepe.columbus.ColumbusBundle;
import com.phonepe.columbus.core.toolkit.ToolkitSettings;
import com.phonepe.columbus.dropwizard.internal.initializer.DropwizardColumbusInitializer;
import com.phonepe.columbus.internal.core.toolkit.DefaultToolkitInitializer;
import com.phonepe.columbus.reflect.ReflectSettings;
import com.phonepe.columbus.storage.settings.StorageSettings;
import com.phonepe.arnold.core.ArnoldBundle;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.utils.MapperUtils;
import com.phonepe.arnold.server.aerospike.AerospikeModule;
import com.phonepe.arnold.server.module.ServerModule;
import com.phonepe.arnold.server.plugin.PluginModule;
import com.phonepe.arnold.server.plugin.Plugins;
import in.vectorpro.dropwizard.swagger.SwaggerBundle;
import in.vectorpro.dropwizard.swagger.SwaggerBundleConfiguration;
import io.appform.functionmetrics.FunctionMetricsManager;
import io.dropwizard.ConfiguredBundle;
import io.dropwizard.configuration.EnvironmentVariableSubstitutor;
import io.dropwizard.configuration.SubstitutingSourceProvider;
import io.dropwizard.setup.Bootstrap;
import io.dropwizard.setup.Environment;
import lombok.val;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

public class ArnoldApplication extends BaseApplication<ArnoldConfiguration> {

    public static final String APP_NAME = "arnold";

    private final AtomicReference<ArnoldConfiguration> configuration = new AtomicReference<>();
    private final Plugins plugins;

    public ArnoldApplication() {
        this(Plugins.discover());
    }

    ArnoldApplication(final Plugins plugins) {
        this.plugins = plugins;
    }

    public static void main(String[] args) throws Exception {
        new ArnoldApplication().run(args);
    }

    @Override
    public String getName() {
        return APP_NAME;
    }

    @Override
    public void initialize(final Bootstrap<ArnoldConfiguration> bootstrap) {
        bootstrap.setConfigurationSourceProvider(new SubstitutingSourceProvider(
                plugins.configurationSource(bootstrap.getConfigurationSourceProvider()),
                new EnvironmentVariableSubstitutor(false)));

        bootstrap.addBundle(new ConfiguredBundle<>() {
            @Override
            public void run(final ArnoldConfiguration config, final Environment environment) {
                configuration.set(config);
            }
        });
        bootstrap.addBundle(new SwaggerBundle<>() {
            @Override
            protected SwaggerBundleConfiguration getSwaggerBundleConfiguration(final ArnoldConfiguration config) {
                return config.getSwagger();
            }
        });
        final var columbusBundle = createColumbusBundle();
        bootstrap.addBundle(columbusBundle);
        final var serviceBundle = new ArnoldBundle<ArnoldConfiguration>() {
            @Override
            public Supplier<ArnoldCoreConfiguration> bundleConfigSupplier() {
                return () -> configuration.get().getServiceCoreConfiguration();
            }
        };
        final var guiceBundle = guiceBundle(
                Stream.concat(serviceBundle.packageNameList(), Stream.of(getClass().getPackage().getName()))
                        .toArray(String[]::new),
                Stream.concat(serviceBundle.modules(bootstrap),
                              Stream.of(new ServerModule(columbusBundle), new AerospikeModule(),
                                        new PluginModule(plugins)))
                        .toArray(Module[]::new));
        bootstrap.addBundle(guiceBundle);
    }

    @Override
    public void run(final ArnoldConfiguration configuration, final Environment environment) {
        MapperUtils.configureMapper(environment.getObjectMapper());
        FunctionMetricsManager.initialize("commands", environment.metrics());
    }

    ColumbusBundle<ArnoldConfiguration> createColumbusBundle() {
        val reflectSettings = ReflectSettings.builder()
                .packageName("com.phonepe.arnold.server.elastic")
                .build();

        val toolkitSettings = ToolkitSettings.builder()
                .reflectSettings(reflectSettings)
                .build();

        return ColumbusBundle.configure()
                .columbusInitializer(new DropwizardColumbusInitializer())
                .toolkitInitializer(new DefaultToolkitInitializer())
                .storageSettings(StorageSettings.defaults())
                .toolkitSettings(toolkitSettings)
                .build()
                .toBundle(config -> config.getElasticSearchConfiguration().getColumbus());
    }
}
