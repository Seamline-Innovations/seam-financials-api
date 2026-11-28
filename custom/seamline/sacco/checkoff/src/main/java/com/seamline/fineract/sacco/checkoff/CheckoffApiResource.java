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
package com.seamline.fineract.sacco.checkoff;

import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchSummary;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.DemandView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.EmployerSummary;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.Reconciliation;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.useradministration.domain.AppUser;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.springframework.stereotype.Component;

/**
 * Check-off: /api/v1/seam/checkoff. Reading needs READ_SEAM_CHECKOFF; uploading, posting and discarding need
 * POST_SEAM_CHECKOFF, and each Fineract transaction is also checked against the user's own permissions (loan repayment,
 * savings deposit, share purchase).
 */
@Path("/v1/seam/checkoff")
@Component
@RequiredArgsConstructor
public class CheckoffApiResource {

    private static final String READ = "SEAM_CHECKOFF";
    private static final String POST = "POST_SEAM_CHECKOFF";
    private static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    private final PlatformSecurityContext context;
    private final CheckoffService service;

    @GET
    @Path("employers")
    @Produces(MediaType.APPLICATION_JSON)
    public List<EmployerSummary> employers() {
        reader();
        return service.employers();
    }

    @GET
    @Path("demand")
    @Produces(MediaType.APPLICATION_JSON)
    public DemandView demand(@QueryParam("employerId") Long employerId, @QueryParam("month") String month) {
        AppUser user = reader();
        return CheckoffService.view(service.demand(required(employerId), month(month), user.getUsername()));
    }

    @POST
    @Path("demand/refresh")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public DemandView refreshDemand(DemandRequest body) {
        AppUser user = reader();
        if (body == null) {
            throw new CheckoffException(400, "Choose the employer and month.");
        }
        return CheckoffService.view(service.generateDemand(required(body.employerId()), month(body.month()), user.getUsername()));
    }

    /** Body of a demand refresh. */
    public record DemandRequest(Long employerId, String month) {
    }

    @GET
    @Path("demand/excel")
    @Produces(CheckoffExcel.CONTENT_TYPE)
    public Response demandExcel(@QueryParam("employerId") Long employerId, @QueryParam("month") String month) {
        AppUser user = reader();
        DemandView view = CheckoffService.view(service.demand(required(employerId), month(month), user.getUsername()));
        String name = "Check-off demand " + safe(view.employerCode().isEmpty() ? view.employerName() : view.employerCode()) + " "
                + view.month() + ".xlsx";
        return file(CheckoffExcel.demand(view, CheckoffService.SACCO_NAME), name);
    }

    @GET
    @Path("remittances")
    @Produces(MediaType.APPLICATION_JSON)
    public List<BatchSummary> batches(@QueryParam("employerId") Long employerId) {
        reader();
        return service.batches(employerId);
    }

    @POST
    @Path("remittances")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public BatchView upload(@FormDataParam("file") InputStream file, @FormDataParam("file") FormDataContentDisposition fileDetail,
            @FormDataParam("employerId") String employerId, @FormDataParam("month") String month,
            @FormDataParam("remittanceDate") String remittanceDate) {
        AppUser user = poster();
        if (file == null) {
            throw new CheckoffException(400, "Choose the employer's remittance file (Excel or CSV).");
        }
        byte[] content;
        try {
            content = file.readNBytes((int) MAX_UPLOAD_BYTES + 1);
        } catch (IOException e) {
            throw new CheckoffException(400, "The file could not be read.", e);
        }
        if (content.length == 0) {
            throw new CheckoffException(400, "The file is empty.");
        }
        if (content.length > MAX_UPLOAD_BYTES) {
            throw new CheckoffException(400, "The file is larger than 10 MB.");
        }
        long employer;
        try {
            employer = Long.parseLong(employerId == null ? "" : employerId.trim());
        } catch (NumberFormatException e) {
            throw new CheckoffException(400, "Choose the employer.", e);
        }
        LocalDate date;
        try {
            date = LocalDate.parse(remittanceDate == null ? "" : remittanceDate.trim());
        } catch (DateTimeParseException e) {
            throw new CheckoffException(400, "Give the date the money was received.", e);
        }
        String fileName = fileDetail == null || fileDetail.getFileName() == null ? "remittance"
                : new String(fileDetail.getFileName().getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        return CheckoffService.view(service.upload(employer, month(month), date, fileName, content, user.getUsername()));
    }

    @GET
    @Path("remittances/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public BatchView batch(@PathParam("id") long id) {
        reader();
        return CheckoffService.view(service.batch(id));
    }

    @POST
    @Path("remittances/{id}/post")
    @Produces(MediaType.APPLICATION_JSON)
    public BatchView post(@PathParam("id") long id) {
        AppUser user = poster();
        return CheckoffService.view(service.post(id, user.getUsername()));
    }

    @POST
    @Path("remittances/{id}/discard")
    @Produces(MediaType.APPLICATION_JSON)
    public BatchView discard(@PathParam("id") long id) {
        poster();
        service.discard(id);
        return CheckoffService.view(service.batch(id));
    }

    @GET
    @Path("remittances/{id}/reconciliation")
    @Produces(MediaType.APPLICATION_JSON)
    public Reconciliation reconciliation(@PathParam("id") long id) {
        reader();
        return service.reconcile(id);
    }

    @GET
    @Path("remittances/{id}/reconciliation/excel")
    @Produces(CheckoffExcel.CONTENT_TYPE)
    public Response reconciliationExcel(@PathParam("id") long id) {
        reader();
        Reconciliation r = service.reconcile(id);
        return file(CheckoffExcel.reconciliation(r, CheckoffService.SACCO_NAME),
                "Check-off reconciliation " + r.batch().reference() + ".xlsx");
    }

    private AppUser reader() {
        AppUser user = context.authenticatedUser();
        user.validateHasReadPermission(READ);
        return user;
    }

    private AppUser poster() {
        AppUser user = context.authenticatedUser();
        user.validateHasPermissionTo(POST);
        return user;
    }

    private static long required(Long employerId) {
        if (employerId == null) {
            throw new CheckoffException(400, "Choose the employer.");
        }
        return employerId;
    }

    private static LocalDate month(String month) {
        try {
            return LocalDate.parse((month == null ? "" : month.trim()) + "-01");
        } catch (DateTimeParseException e) {
            throw new CheckoffException(400, "Choose a month (yyyy-MM).", e);
        }
    }

    private static Response file(byte[] content, String name) {
        return Response.ok(content, CheckoffExcel.CONTENT_TYPE).header("Content-Disposition", "attachment; filename=\"" + name + "\"")
                .header("Access-Control-Expose-Headers", "Content-Disposition").build();
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9 _.-]", "");
    }
}
