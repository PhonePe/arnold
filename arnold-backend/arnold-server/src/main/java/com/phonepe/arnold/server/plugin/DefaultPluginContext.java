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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.phonepe.arnold.plugin.PluginContext;
import io.dropwizard.setup.Environment;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

class DefaultPluginContext implements PluginContext {

    private final String name;
    private final Map<String, JsonNode> settings;
    private final Environment environment;

    DefaultPluginContext(final String name, final Map<String, JsonNode> settings, final Environment environment) {
        this.name = name;
        this.settings = settings;
        this.environment = environment;
    }

    @Override
    public <T> Optional<T> config(final Class<T> type) {
        final var node = settings.get(name);
        if (node == null || node.isNull()) {
            return Optional.empty();
        }
        final T value;
        try {
            value = environment.getObjectMapper().treeToValue(node, type);
        } catch (final MismatchedInputException e) {
            final var path = new StringBuilder("plugins.").append(name);
            for (final var field : e.getPath()) {
                if (field.getFieldName() != null) {
                    path.append('.').append(field.getFieldName());
                } else {
                    path.append('[').append(field.getIndex()).append(']');
                }
            }
            final var expected = e.getTargetType() == null ? type : e.getTargetType();
            throw new IllegalArgumentException("Invalid configuration for " + path + ": expected " + expected.getSimpleName());
        } catch (final JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid configuration for plugins." + name + ": expected " + type.getSimpleName());
        }
        final var violations = environment.getValidator().validate(value);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("Invalid configuration for plugins." + name + ": " + violations.stream()
                    .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                    .sorted()
                    .collect(Collectors.joining(", ")));
        }
        return Optional.of(value);
    }

    @Override
    public Environment environment() {
        return environment;
    }
}
