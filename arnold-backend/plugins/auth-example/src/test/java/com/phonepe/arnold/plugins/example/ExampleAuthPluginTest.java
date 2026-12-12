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

import com.phonepe.arnold.core.auth.Roles;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExampleAuthPluginTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";
    private final ExampleAuthPlugin.TokenVerifier verifier = new ExampleAuthPlugin.TokenVerifier(TOKEN);

    @Test
    void testVerify_shouldGrantSuperadmin_whenTokenMatches() {
        final var principal = verifier.verify(TOKEN).orElseThrow();

        assertEquals("example-plugin-user", principal.getId());
        assertEquals(Set.of(Roles.SUPERADMIN), principal.getRoles());
    }

    @Test
    void testVerify_shouldReject_whenTokenDiffersOrIsMissing() {
        assertTrue(verifier.verify(TOKEN + "x").isEmpty());
        assertTrue(verifier.verify("wrong").isEmpty());
        assertTrue(verifier.verify(null).isEmpty());
    }
}
