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

import com.phonepe.arnold.core.auth.ArnoldPrincipal;
import com.phonepe.arnold.core.auth.AuthenticatedUser;
import com.phonepe.arnold.core.services.PersonaService;
import com.phonepe.arnold.core.services.impl.PersonaSubscriptionService;
import com.phonepe.arnold.models.ArnoldResponse;
import com.phonepe.arnold.models.persona.SharedSubscriptions;
import com.phonepe.arnold.models.persona.SubscriptionTarget;
import io.dropwizard.auth.Auth;
import lombok.AllArgsConstructor;
import javax.annotation.security.PermitAll;
import javax.annotation.security.RolesAllowed;
import javax.inject.Inject;
import javax.ws.rs.*;
import javax.ws.rs.core.MediaType;
import java.util.List;
import java.util.Map;

@Path("/persona-subscriptions/v1")
@Produces(MediaType.APPLICATION_JSON)
@AllArgsConstructor(onConstructor_ = @Inject)
public class PersonaSubscriptionResource {
    private final PersonaSubscriptionService subscriptions;
    private final PersonaService personas;

    @GET @Path("/mine") @PermitAll
    public ArnoldResponse<List<String>> mine(@Auth ArnoldPrincipal user) {
        return ArnoldResponse.ok(subscriptions.personal(AuthenticatedUser.id(user)));
    }

    @PUT @Path("/mine/{persona}") @PermitAll
    public ArnoldResponse<List<String>> subscribe(@Auth ArnoldPrincipal user, @PathParam("persona") String persona) {
        return ArnoldResponse.ok(subscriptions.editPersonal(AuthenticatedUser.id(user), persona, true));
    }

    @DELETE @Path("/mine/{persona}") @PermitAll
    public ArnoldResponse<List<String>> unsubscribe(@Auth ArnoldPrincipal user, @PathParam("persona") String persona) {
        return ArnoldResponse.ok(subscriptions.editPersonal(AuthenticatedUser.id(user), persona, false));
    }

    @GET @Path("/targets") @RolesAllowed("superadmin")
    public ArnoldResponse<List<SubscriptionTarget>> targets() {
        return ArnoldResponse.ok(subscriptions.targets());
    }

    @GET @Path("/shared/{key}") @RolesAllowed("superadmin")
    public ArnoldResponse<SharedSubscriptions> shared(@PathParam("key") String key) {
        return ArnoldResponse.ok(subscriptions.shared(key));
    }

    @PUT @Path("/shared/{key}/{persona}") @RolesAllowed("superadmin")
    public ArnoldResponse<SharedSubscriptions> add(@Auth ArnoldPrincipal user, @PathParam("key") String key,
                                                   @PathParam("persona") String persona) {
        return ArnoldResponse.ok(subscriptions.editShared(AuthenticatedUser.id(user), key, persona, true));
    }

    @DELETE @Path("/shared/{key}/{persona}") @RolesAllowed("superadmin")
    public ArnoldResponse<SharedSubscriptions> remove(@Auth ArnoldPrincipal user, @PathParam("key") String key,
                                                      @PathParam("persona") String persona) {
        return ArnoldResponse.ok(subscriptions.editShared(AuthenticatedUser.id(user), key, persona, false));
    }

    @GET @Path("/counts/{persona}") @PermitAll
    public ArnoldResponse<Map<String, Long>> counts(@Auth ArnoldPrincipal user, @PathParam("persona") String persona) {
        personas.get(AuthenticatedUser.id(user), persona);
        return ArnoldResponse.ok(subscriptions.counts(persona));
    }
}
