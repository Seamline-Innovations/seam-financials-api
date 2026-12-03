/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package com.seamline.fineract.sacco.portal;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.portfolio.client.exception.ClientNotFoundException;
import org.apache.fineract.useradministration.domain.AppUser;

/**
 * Staff API for members' portal access: /api/v1/seam/portal-access/{clientId} (Fineract sign-in; READ_SEAM_PORTALACCESS
 * to read, ISSUEPIN_SEAM_PORTALACCESS and DISABLE_SEAM_PORTALACCESS to act). Members outside the staff member's office
 * hierarchy are not found.
 */
@Path("/v1/seam/portal-access")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class PortalAccessApiResource {

    private static final String ENTITY = "SEAM_PORTALACCESS";

    private final PlatformSecurityContext security;
    private final PortalAuthService auth;
    private final PortalAccessStore store;
    private final PortalProperties properties;

    public PortalAccessApiResource(PlatformSecurityContext security, PortalAuthService auth, PortalAccessStore store,
            PortalProperties properties) {
        this.security = security;
        this.auth = auth;
        this.store = store;
        this.properties = properties;
    }

    @GET
    @Path("{clientId}")
    public String status(@PathParam("clientId") long clientId) {
        AppUser user = security.authenticatedUser();
        user.validateHasReadPermission(ENTITY);
        member(user, clientId);
        Map<String, Object> m = auth.status(clientId);
        m.put("portalUrl", properties.getUrl());
        return PortalJson.GSON.toJson(m);
    }

    @POST
    @Path("{clientId}/issue-pin")
    public String issuePin(@PathParam("clientId") long clientId) {
        AppUser user = act("ISSUEPIN");
        PortalAccessStore.Member member = member(user, clientId);
        if (!member.active() || member.memberNo() == null || member.memberNo().isBlank()) {
            throw new PlatformApiDataValidationException("error.msg.seam.portal",
                    "Portal access is only for active members with a member number.", List.of());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("oneTimePin", auth.issuePin(member, user.getUsername()));
        m.put("portalUrl", properties.getUrl());
        return PortalJson.GSON.toJson(m);
    }

    @POST
    @Path("{clientId}/disable")
    public Response disable(@PathParam("clientId") long clientId) {
        AppUser user = act("DISABLE");
        member(user, clientId);
        auth.disable(clientId, user.getUsername());
        return Response.noContent().build();
    }

    private AppUser act(String action) {
        AppUser user = security.authenticatedUser();
        String code = action + "_" + ENTITY;
        user.validateHasPermissionTo(code, List.of("ALL_FUNCTIONS", "ALL_FUNCTIONS_WRITE", code));
        return user;
    }

    /** The member, if the staff member's office hierarchy covers theirs. */
    private PortalAccessStore.Member member(AppUser user, long clientId) {
        String mine = user.getOffice() == null ? "." : user.getOffice().getHierarchy();
        String theirs = store.officeHierarchy(clientId).orElse(null);
        if (theirs == null || mine != null && !theirs.startsWith(mine)) {
            throw new ClientNotFoundException(clientId);
        }
        return store.member(clientId).orElseThrow(() -> new ClientNotFoundException(clientId));
    }
}
