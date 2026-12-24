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

import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.provider.github.GitHubIntegration;
import com.phonepe.arnold.core.services.GroupAnalysisService;
import com.phonepe.arnold.models.ArnoldResponse;
import com.phonepe.arnold.models.analysis.GroupAnalysisResponse;
import lombok.AllArgsConstructor;

import javax.annotation.security.RolesAllowed;
import javax.inject.Inject;
import javax.validation.Valid;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import javax.ws.rs.*;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

@Path("/group-analysis-callbacks/v1/{runId}")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@AllArgsConstructor(onConstructor_ = @Inject)
public class GroupAnalysisCallbackResource {
    private final GroupAnalysisService service;
    private final GitHubIntegration github;

    @GET
    @RolesAllowed("analysis_callback_write")
    public ArnoldResponse<GroupAnalysisResponse.Manifest> manifest(@PathParam("runId") final String runId,
            @NotBlank @QueryParam("executionId") final String executionId) {
        return ArnoldResponse.ok(service.manifest(runId, executionId));
    }

    @GET
    @Path("/github-token")
    @RolesAllowed("analysis_callback_write")
    public Response githubToken(@PathParam("runId") final String runId,
                                @NotBlank @QueryParam("executionId") final String executionId,
                                @Min(1) @QueryParam("repositoryId") final long repositoryId) {
        final var member = service.manifest(runId, executionId).run().members().stream()
                .filter(row -> row.projectId() == repositoryId && row.mergeRequestId().startsWith("github:"))
                .findFirst().orElseThrow(() -> ArnoldError.raise(ArnoldErrorCode.NOT_FOUND_ERROR).build());
        final var token = github.installationToken(member.repositoryPath(), repositoryId);
        return Response.ok(ArnoldResponse.ok(token)).header("Cache-Control", "no-store").build();
    }

    @GET
    @Path("/fresh")
    @RolesAllowed("analysis_callback_write")
    public ArnoldResponse<Boolean> fresh(@PathParam("runId") final String runId,
            @NotBlank @QueryParam("executionId") final String executionId) {
        return ArnoldResponse.ok(service.fresh(runId, executionId));
    }

    @PUT
    @RolesAllowed("analysis_callback_write")
    public ArnoldResponse<GroupAnalysisResponse> update(@PathParam("runId") final String runId,
            @Valid final GroupAnalysisResponse.Update request) {
        return ArnoldResponse.ok(service.update(runId, request));
    }
}
