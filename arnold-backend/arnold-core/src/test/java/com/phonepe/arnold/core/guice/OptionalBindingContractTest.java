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

import com.google.inject.Guice;
import com.google.inject.multibindings.OptionalBinder;
import com.phonepe.arnold.core.services.ModelCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * CoreModule registers replaceable services with {@code setDefault}; a plugin module replaces them with
 * {@code setBinding}. A plain {@code bind} in either place would fail injector creation.
 */
class OptionalBindingContractTest {

    private static final ModelCatalog DEFAULT = List::of;
    private static final ModelCatalog PLUGIN = List::of;

    @Test
    void testInjector_shouldUsePluginBinding_whenPluginOverridesDefault() {
        final var injector = Guice.createInjector(
                binder -> OptionalBinder.newOptionalBinder(binder, ModelCatalog.class).setDefault().toInstance(DEFAULT),
                binder -> OptionalBinder.newOptionalBinder(binder, ModelCatalog.class).setBinding().toInstance(PLUGIN));

        assertSame(PLUGIN, injector.getInstance(ModelCatalog.class));
    }

    @Test
    void testInjector_shouldUseDefault_whenNoPluginBinds() {
        final var injector = Guice.createInjector(
                binder -> OptionalBinder.newOptionalBinder(binder, ModelCatalog.class).setDefault().toInstance(DEFAULT));

        assertSame(DEFAULT, injector.getInstance(ModelCatalog.class));
    }
}
