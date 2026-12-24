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

package com.phonepe.arnold.core.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.phonepe.arnold.core.auth.AuthConfiguration;
import com.phonepe.arnold.core.auth.AuthFeature;
import com.phonepe.arnold.core.auth.Roles;
import com.phonepe.arnold.core.services.AnalysisService;
import com.phonepe.arnold.models.analysis.AnalysisStatusResponse;
import com.phonepe.arnold.models.analysis.AnalysisStatusResponse.Outcome;
import io.dropwizard.testing.junit5.DropwizardExtensionsSupport;
import io.dropwizard.testing.junit5.ResourceExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(DropwizardExtensionsSupport.class)
class AnalysisResourceTest {
    private static final AnalysisService SERVICE = mock(AnalysisService.class);
    private static final String PATH = "/analyses/v1/42/12/status";
    private static final ResourceExtension RESOURCES = ResourceExtension.builder()
            .addResource(new AnalysisResource(SERVICE))
            .addProvider(auth()).build();

    @Test
    void statusShouldRequireRunnerPermissionAndResolveBothForges() {
        final var request = RESOURCES.target(PATH).request();
        try (final var response = request.get()) {
            assertEquals(401, response.getStatus());
        }
        try (final var response = request.header("Authorization", "Bearer test-feedback").get()) {
            assertEquals(403, response.getStatus());
        }
        verifyNoInteractions(SERVICE);

        when(SERVICE.status("gitlab:42:12")).thenReturn(new AnalysisStatusResponse(false, "UNKNOWN", null, Outcome.NONE));
        when(SERVICE.status("github:42:12")).thenReturn(new AnalysisStatusResponse(true, "ANALYSED", "sha", Outcome.PARTIAL));
        try (final var response = RESOURCES.target(PATH).request().header("Authorization", "Bearer test-runner").get()) {
            assertEquals(200, response.getStatus());
            assertEquals("NONE", response.readEntity(JsonNode.class).path("response").path("outcome").asText());
        }
        try (final var response = RESOURCES.target(PATH).queryParam("provider", "GITHUB").request()
                .header("Authorization", "Bearer test-runner").get()) {
            assertEquals(200, response.getStatus());
            final var status = response.readEntity(JsonNode.class).path("response");
            assertTrue(status.path("hasAnalysisRun").asBoolean());
            assertEquals("sha", status.path("headSha").asText());
            assertEquals("PARTIAL", status.path("outcome").asText());
        }
    }

    private static AuthFeature auth() {
        final var config = new AuthConfiguration();
        config.setApiKeys(List.of(key("runner", Roles.RUNNER_EXECUTE), key("feedback", Roles.REVIEW_FEEDBACK_WRITE)));
        return new AuthFeature(config, Set.of());
    }

    private static AuthConfiguration.ApiKey key(final String name, final String role) {
        final var key = new AuthConfiguration.ApiKey();
        key.setName(name);
        key.setKey("test-" + name);
        key.setRoles(Set.of(role));
        return key;
    }
}
