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

import com.phonepe.arnold.core.auth.AuthenticatedUser;
import com.phonepe.arnold.core.services.MergeRequestGroupService;
import com.phonepe.arnold.core.services.GroupAnalysisService;
import com.phonepe.arnold.models.analysis.GroupAnalysisResponse;
import com.phonepe.arnold.models.ArnoldResponse;
import com.phonepe.arnold.models.mergequeue.CreateMergeRequestGroupRequest;
import com.phonepe.arnold.models.mergequeue.MergeRequestGroupCollectionResponse;
import com.phonepe.arnold.models.mergequeue.MergeRequestGroupResponse;
import com.phonepe.arnold.models.mergequeue.UpdateMergeRequestGroupRequest;
import com.phonepe.arnold.core.auth.ArnoldPrincipal;
import io.dropwizard.auth.Auth;
import lombok.AllArgsConstructor;

import javax.annotation.security.PermitAll;
import javax.inject.Inject;
import javax.validation.Valid;
import javax.validation.constraints.PositiveOrZero;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import com.phonepe.arnold.models.analysis.PersonaSelection;
import java.util.List;

@Path("/merge-request-groups/v1")
@Produces(MediaType.APPLICATION_JSON)
@AllArgsConstructor(onConstructor_ = @Inject)
public class MergeRequestGroupResource {
    private final MergeRequestGroupService service;
    private final GroupAnalysisService analyses;

    @POST
    @Path("/{groupId}/analyses/preview")
    @PermitAll
    @Consumes(MediaType.APPLICATION_JSON)
    public ArnoldResponse<PersonaSelection> preview(
            @Auth final ArnoldPrincipal user, @PathParam("groupId") final String groupId,
            @Valid @javax.validation.constraints.NotNull final GroupAnalysisResponse.StartRequest request) {
        return ArnoldResponse.ok(analyses.preview(AuthenticatedUser.id(user), groupId, request));
    }

    @POST
    @Path("/{groupId}/analyses")
    @PermitAll
    @Consumes(MediaType.APPLICATION_JSON)
    public ArnoldResponse<GroupAnalysisResponse> analyze(
            @Auth final ArnoldPrincipal user, @PathParam("groupId") final String groupId,
            @Valid @javax.validation.constraints.NotNull final GroupAnalysisResponse.StartRequest request) {
        return ArnoldResponse.ok(analyses.start(AuthenticatedUser.id(user), groupId, request));
    }

    @GET
    @PermitAll
    public ArnoldResponse<MergeRequestGroupCollectionResponse> list(@Auth final ArnoldPrincipal user) {
        return ArnoldResponse.ok(service.list(AuthenticatedUser.id(user)));
    }

    @GET
    @Path("/{groupId}")
    @PermitAll
    public ArnoldResponse<MergeRequestGroupResponse> get(@PathParam("groupId") final String groupId) {
        return ArnoldResponse.ok(service.get(groupId));
    }

    @POST
    @PermitAll
    @Consumes(MediaType.APPLICATION_JSON)
    public ArnoldResponse<MergeRequestGroupCollectionResponse> create(
            @Auth final ArnoldPrincipal user,
            @Valid final CreateMergeRequestGroupRequest request) {
        return ArnoldResponse.ok(service.create(AuthenticatedUser.id(user), request));
    }

    @PUT
    @Path("/{groupId}")
    @PermitAll
    public ArnoldResponse<MergeRequestGroupResponse> update(
            @Auth final ArnoldPrincipal user,
            @PathParam("groupId") final String groupId,
            @Valid final UpdateMergeRequestGroupRequest request) {
        return ArnoldResponse.ok(service.update(AuthenticatedUser.id(user), groupId, request));
    }

    @DELETE
    @Path("/{groupId}")
    @PermitAll
    public ArnoldResponse<Void> delete(
            @Auth final ArnoldPrincipal user,
            @PathParam("groupId") final String groupId,
            @PositiveOrZero @QueryParam("version") final long version) {
        service.delete(AuthenticatedUser.id(user), groupId, version);
        return ArnoldResponse.ok(null);
    }

    /**
     * @deprecated use {@link #list(ServiceUserPrincipal)} instead.
     */
    @GET
    @Path("/mine")
    @Deprecated
    public ArnoldResponse<MergeRequestGroupCollectionResponse> mine(@Auth final ArnoldPrincipal user) {
        return list(user);
    }

    /**
     * @deprecated use {@link #analyze(ServiceUserPrincipal, String, GroupAnalysisResponse.StartRequest)} instead.
     */
    @POST
    @Path("/mine/{groupId}/analyses")
    @Deprecated
    public ArnoldResponse<GroupAnalysisResponse> analyzeMine(
            @Auth final ArnoldPrincipal user, @PathParam("groupId") final String groupId,
            @Valid final GroupAnalysisResponse.StartRequest request) {
        return analyze(user, groupId, request);
    }
}
