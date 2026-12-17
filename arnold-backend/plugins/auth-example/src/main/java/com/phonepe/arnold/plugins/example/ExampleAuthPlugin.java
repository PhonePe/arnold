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

package com.phonepe.arnold.plugins.example;

import com.google.inject.Module;
import com.google.inject.multibindings.Multibinder;
import com.phonepe.arnold.core.auth.ArnoldPrincipal;
import com.phonepe.arnold.core.auth.CredentialVerifier;
import com.phonepe.arnold.core.auth.Roles;
import com.phonepe.arnold.plugin.ArnoldPlugin;
import com.phonepe.arnold.plugin.PluginContext;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Reference plugin showing how to add a {@link CredentialVerifier}. With {@code plugins.example.token} set, that
 * bearer token authenticates as a superadmin. Use it to try plugins locally, not in production.
 */
public class ExampleAuthPlugin implements ArnoldPlugin {

    public record Settings(@NotBlank @Size(min = 32) String token) { }

    @Override
    public String name() {
        return "example";
    }

    @Override
    public Collection<Module> modules(final PluginContext context) {
        return context.config(Settings.class)
                .<Collection<Module>>map(settings -> List.of(binder -> Multibinder
                        .newSetBinder(binder, CredentialVerifier.class).addBinding()
                        .toInstance(new TokenVerifier(settings.token()))))
                .orElse(List.of());
    }

    static final class TokenVerifier implements CredentialVerifier {
        private final byte[] token;

        TokenVerifier(final String token) {
            this.token = token.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public Optional<ArnoldPrincipal> verify(final String credential) {
            if (credential == null || !MessageDigest.isEqual(token, credential.getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }
            return Optional.of(ArnoldPrincipal.builder()
                    .id("example-plugin-user")
                    .type(ArnoldPrincipal.Type.USER)
                    .roles(Set.of(Roles.SUPERADMIN))
                    .build());
        }
    }
}
