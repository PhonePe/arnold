package com.phonepe.arnold.core.resources;

import com.phonepe.arnold.core.auth.AuthenticatedUser;
import com.phonepe.arnold.core.auth.ArnoldPrincipal;
import com.phonepe.arnold.core.auth.Roles;
import com.phonepe.arnold.core.services.AnalysisExecutionService;
import com.phonepe.arnold.models.ArnoldResponse;
import com.phonepe.arnold.models.admin.ExecutionModelPolicy;
import io.dropwizard.auth.Auth;
import lombok.AllArgsConstructor;

import javax.annotation.security.RolesAllowed;
import javax.inject.Inject;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;

@Path("/admin/v1/execution-models")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@AllArgsConstructor(onConstructor_ = @Inject)
public class AdminExecutionModelsResource {
    private final AnalysisExecutionService service;

    @GET
    @RolesAllowed(Roles.SUPERADMIN)
    public ArnoldResponse<ExecutionModelPolicy.Settings> settings(@Auth final ArnoldPrincipal user) {
        return ArnoldResponse.ok(service.settings(AuthenticatedUser.id(user)));
    }

    @PUT
    @RolesAllowed(Roles.SUPERADMIN)
    public ArnoldResponse<ExecutionModelPolicy.SavedPolicy> update(final ExecutionModelPolicy.UpdateRequest policy) {
        return ArnoldResponse.ok(service.updatePolicy(policy));
    }
}
