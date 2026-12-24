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

import com.phonepe.arnold.core.exception.AppExceptionMapper;
import com.phonepe.arnold.core.services.UserSyncControlService;
import com.phonepe.arnold.core.services.PersonaService;
import com.phonepe.arnold.core.services.impl.PersonaSubscriptionService;
import com.phonepe.arnold.core.services.AnalysisExecutionService;
import com.phonepe.arnold.core.services.DashboardService;
import com.phonepe.arnold.core.model.sync.UserSyncControlState;
import com.phonepe.arnold.core.model.sync.UserSyncMode;
import com.phonepe.arnold.core.auth.ArnoldPrincipal;
import io.dropwizard.auth.AuthValueFactoryProvider;
import io.dropwizard.testing.junit5.DropwizardExtensionsSupport;
import io.dropwizard.testing.junit5.ResourceExtension;
import org.glassfish.jersey.server.filter.RolesAllowedDynamicFeature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import javax.annotation.Priority;
import javax.ws.rs.Priorities;
import javax.ws.rs.client.Entity;
import javax.ws.rs.container.ContainerRequestContext;
import javax.ws.rs.container.ContainerRequestFilter;
import javax.ws.rs.core.SecurityContext;
import java.security.Principal;
import java.util.List;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@ExtendWith(DropwizardExtensionsSupport.class)
class AdminUserSyncResourceTest {
    private static final UserSyncControlService SERVICE = mock(UserSyncControlService.class);
    private static final AnalysisExecutionService EXECUTIONS = mock(AnalysisExecutionService.class);
    private static final ArnoldPrincipal USER = user();
    private static final PersonaSubscriptionService SUBSCRIPTIONS = mock(PersonaSubscriptionService.class);
    private static final ResourceExtension RESOURCES = ResourceExtension.builder()
            .addResource(new AdminUserSyncResource(SERVICE))
            .addResource(new AdminExecutionModelsResource(EXECUTIONS))
            .addResource(new PersonaSubscriptionResource(SUBSCRIPTIONS, mock(PersonaService.class)))
            .addResource(new DashboardResource(mock(DashboardService.class), mock(com.phonepe.arnold.core.services.SetupService.class)))
            .addProvider(new TestSecurityContextFilter())
            .addProvider(new AuthValueFactoryProvider.Binder<>(ArnoldPrincipal.class))
            .addProvider(RolesAllowedDynamicFeature.class)
            .addProvider(AppExceptionMapper.class)
            .build();

    @BeforeEach
    void resetExecutionPolicyFixtures() {
        reset(EXECUTIONS);
    }

    @Test
    void testSubscriptionWrites_shouldRestrictSharedScopesAndDerivePersonalOwner() {
        final var shared = RESOURCES.target("/persona-subscriptions/v1/shared/gitlab:17/reliability");
        for (final var role : List.of("user", "admin", "superadmin")) {
            final int expected = role.equals("superadmin") ? 200 : 403;
            try (final var added = shared.request().header("X-Test-Role", role).put(Entity.json("{}"));
                 final var removed = shared.request().header("X-Test-Role", role).delete()) {
                assertEquals(expected, added.getStatus());
                assertEquals(expected, removed.getStatus());
            }
        }
        verify(SUBSCRIPTIONS).editShared("user-1", "gitlab:17", "reliability", true);
        verify(SUBSCRIPTIONS).editShared("user-1", "gitlab:17", "reliability", false);
        try (final var added = RESOURCES.target("/persona-subscriptions/v1/mine/reliability")
                .queryParam("userId", "somebody-else").request().header("X-Test-Role", "user").put(Entity.json("{}"))) {
            assertEquals(200, added.getStatus());
        }
        verify(SUBSCRIPTIONS).editPersonal("user-1", "reliability", true);
    }

    @Test
    void testExecutionModelPolicy_shouldRequireSuperadmin_whenAuthenticated() {
        final var policy = new ExecutionModelPolicy(null, null);
        when(EXECUTIONS.settings("user-1")).thenReturn(new ExecutionModelPolicy.Settings(policy, List.of(), "revision"));
        when(EXECUTIONS.updatePolicy(any())).thenReturn(new ExecutionModelPolicy.SavedPolicy(policy, "next"));
        for (final var role : List.of("user", "admin", "superadmin")) {
            final var expected = role.equals("superadmin") ? 200 : 403;
            final var target = RESOURCES.target("/admin/v1/execution-models");
            try (final var response = target.request().header("X-Test-Role", role).get()) {
                assertEquals(expected, response.getStatus());
            }
            try (final var response = target.request().header("X-Test-Role", role)
                    .put(Entity.json("{\"revision\":\"revision\"}"))) {
                assertEquals(expected, response.getStatus());
            }
        }
        verify(EXECUTIONS).settings("user-1");
        verify(EXECUTIONS).updatePolicy(any());
    }

    @Test
    void testAdminEndpoints_shouldRequireSuperadmin_whenAuthenticated() {
        final var state = new UserSyncControlState(UserSyncMode.AUTO, UserSyncMode.AUTO,
                false, 0, true, null, 0, false, "node");
        when(SERVICE.status()).thenReturn(state);
        when(SERVICE.setMode(UserSyncMode.AUTO)).thenReturn(state);
        when(SERVICE.resetCallbackObservation()).thenReturn(state);
        for (final var role : new String[]{"user", "admin", "superadmin"}) {
            clearInvocations(SERVICE);
            final var expected = role.equals("superadmin") ? 200 : 403;
            try (final var response = RESOURCES.target("/admin/v1/user-sync").request()
                    .header("X-Test-Role", role).get()) {
                assertEquals(expected, response.getStatus());
            }
            try (final var response = RESOURCES.target("/admin/v1/user-sync").request()
                    .header("X-Test-Role", role).put(Entity.json("{\"mode\":\"AUTO\"}"))) {
                assertEquals(expected, response.getStatus());
            }
            try (final var response = RESOURCES.target("/admin/v1/user-sync/callback-observation/reset").request()
                    .header("X-Test-Role", role).post(Entity.json("{}"))) {
                assertEquals(expected, response.getStatus());
            }
            if (expected == 403) verifyNoInteractions(SERVICE);
            else {
                verify(SERVICE).status();
                verify(SERVICE).setMode(UserSyncMode.AUTO);
                verify(SERVICE).resetCallbackObservation();
            }
            try (final var response = RESOURCES.target("/app/v1/permissions").request()
                    .header("X-Test-Role", role).get()) {
                assertEquals(expected, response.getStatus());
                if (expected == 200) assertTrue(response.readEntity(String.class).contains("\"superadmin\":true"));
            }
        }
    }

    private static ArnoldPrincipal user() {
        return ArnoldPrincipal.builder()
                .id("user-1")
                .type(ArnoldPrincipal.Type.USER)
                .displayName("User One")
                .email("user@example.com")
                .build();
    }

    @Priority(Priorities.AUTHENTICATION)
    private static class TestSecurityContextFilter implements ContainerRequestFilter {
        @Override
        public void filter(final ContainerRequestContext requestContext) {
            requestContext.setSecurityContext(new SecurityContext() {
                @Override
                public Principal getUserPrincipal() {
                    return USER;
                }

                @Override
                public boolean isUserInRole(final String role) {
                    return role.equals(requestContext.getHeaderString("X-Test-Role"));
                }

                @Override
                public boolean isSecure() {
                    return false;
                }

                @Override
                public String getAuthenticationScheme() {
                    return "TEST";
                }
            });
        }
    }
}
