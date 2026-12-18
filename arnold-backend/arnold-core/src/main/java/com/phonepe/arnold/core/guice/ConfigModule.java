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

package com.phonepe.arnold.core.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.AsyncExecutorConfig;
import com.phonepe.arnold.core.auth.AuthConfiguration;
import com.phonepe.arnold.core.config.OpenCodeConfiguration;
import com.phonepe.arnold.core.config.PersonaSubscriptionConfiguration;

public class ConfigModule extends AbstractModule {
    @Provides
    @Singleton
    public PersonaSubscriptionConfiguration personaSubscriptions(final ArnoldCoreConfiguration config) {
        return config.getPersonaSubscriptions();
    }

    @Provides
    @Singleton
    public AsyncExecutorConfig asyncExecutorConfig(final ArnoldCoreConfiguration coreConfiguration) {
        final var asyncExecutor = coreConfiguration.getAsyncExecutor();
        // Fall back to defaults if the block is absent from config so consumers always get a non-null bean.
        return asyncExecutor != null ? asyncExecutor : AsyncExecutorConfig.builder().build();
    }


    @Provides
    @Singleton
    public AuthConfiguration authConfiguration(final ArnoldCoreConfiguration coreConfiguration) {
        return coreConfiguration.getAuth();
    }

    @Provides
    @Singleton
    public OpenCodeConfiguration openCodeConfiguration(final ArnoldCoreConfiguration coreConfiguration) {
        return coreConfiguration.getOpenCodeConfiguration();
    }
}
