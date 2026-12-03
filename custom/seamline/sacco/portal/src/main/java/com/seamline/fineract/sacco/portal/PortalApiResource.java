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

import com.google.gson.JsonObject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.fineract.infrastructure.core.service.DateUtils;

/**
 * Member API: /api/v1/seam/portal/... (conventions.md, Member portal). Outside Fineract's sign-in: the portal's own
 * filter chain signs the member in ({@link PortalAuthFilter}); everything here is scoped to {@link CurrentMember}.
 */
@Path("/v1/seam/portal")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class PortalApiResource {

    private static final int DEFAULT_STATEMENT_DAYS = 90;
    private static final int MAX_STATEMENT_DAYS = 3 * 366;

    private final PortalAuthService auth;
    private final PortalReader reader;
    private final PortalPayments payments;
    private final LoanRequestService loanRequests;

    public PortalApiResource(PortalAuthService auth, PortalReader reader, PortalPayments payments, LoanRequestService loanRequests) {
        this.auth = auth;
        this.reader = reader;
        this.payments = payments;
        this.loanRequests = loanRequests;
    }

    @POST
    @Path("auth/login")
    public String login(String body) {
        JsonObject o = PortalJson.object(body);
        String memberNo = PortalJson.text(o, "memberNo");
        String pin = PortalJson.text(o, "pin");
        if (memberNo == null || memberNo.isBlank() || pin == null || pin.isBlank()) {
            throw PortalException.badRequest("Enter your member number and PIN.");
        }
        PortalAuthService.SignedIn signedIn = auth.login(memberNo, pin, CurrentMember.ip());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("token", signedIn.token());
        m.put("mustChangePin", signedIn.mustChangePin());
        m.put("member", reader.me(signedIn.clientId()));
        return PortalJson.GSON.toJson(m);
    }

    @POST
    @Path("auth/change-pin")
    public Response changePin(String body) {
        JsonObject o = PortalJson.object(body);
        auth.changePin(CurrentMember.session(), PortalJson.text(o, "currentPin"), PortalJson.text(o, "newPin"), CurrentMember.ip());
        return Response.noContent().build();
    }

    @POST
    @Path("auth/logout")
    public Response logout() {
        auth.logout(CurrentMember.session(), CurrentMember.ip());
        return Response.noContent().build();
    }

    @GET
    @Path("me")
    public String me() {
        return PortalJson.GSON.toJson(reader.me(CurrentMember.clientId()));
    }

    @GET
    @Path("summary")
    public String summary() {
        return PortalJson.GSON.toJson(reader.summary(CurrentMember.clientId(), today()));
    }

    @GET
    @Path("savings/{accountId}/statement")
    public String statement(@PathParam("accountId") String accountId, @QueryParam("from") String from, @QueryParam("to") String to) {
        long clientId = CurrentMember.clientId();
        long id = Ownership.id(accountId);
        Ownership.require(reader.savingsOwner(id), clientId);
        LocalDate end = to == null || to.isBlank() ? today() : date(to);
        LocalDate start = from == null || from.isBlank() ? end.minusDays(DEFAULT_STATEMENT_DAYS) : date(from);
        if (start.isAfter(end)) {
            throw PortalException.badRequest("The start date is after the end date.");
        }
        if (ChronoUnit.DAYS.between(start, end) > MAX_STATEMENT_DAYS) {
            throw PortalException.badRequest("A statement can cover at most three years.");
        }
        return PortalJson.GSON.toJson(reader.savingsStatement(clientId, id, start, end));
    }

    @GET
    @Path("loans/{loanId}")
    public String loan(@PathParam("loanId") String loanId) {
        long clientId = CurrentMember.clientId();
        long id = Ownership.id(loanId);
        Ownership.require(reader.loanOwner(id), clientId);
        return PortalJson.GSON.toJson(reader.loanDetail(clientId, id, today()));
    }

    @GET
    @Path("shares/statement")
    public String sharesStatement() {
        return PortalJson.GSON.toJson(reader.sharesStatement(CurrentMember.clientId()));
    }

    @POST
    @Path("pay")
    public String pay(String body) {
        return PortalJson.GSON.toJson(payments.pay(CurrentMember.clientId(), PortalJson.object(body), CurrentMember.ip()));
    }

    @GET
    @Path("pay/{paymentId}")
    public String payment(@PathParam("paymentId") String paymentId) {
        return PortalJson.GSON.toJson(payments.status(CurrentMember.clientId(), Ownership.id(paymentId)));
    }

    @GET
    @Path("loan-products")
    public String loanProducts() {
        return PortalJson.GSON.toJson(reader.loanProducts(CurrentMember.clientId(), today()));
    }

    @POST
    @Path("loan-requests")
    public String requestLoan(String body) {
        return PortalJson.GSON.toJson(loanRequests.request(CurrentMember.clientId(), PortalJson.object(body), today(), CurrentMember.ip()));
    }

    @GET
    @Path("loan-requests")
    public String loanRequests() {
        return PortalJson.GSON.toJson(reader.loanRequests(CurrentMember.clientId(), today()));
    }

    private static LocalDate today() {
        return DateUtils.getBusinessLocalDate();
    }

    private static LocalDate date(String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw PortalException.badRequest("Dates are written yyyy-MM-dd.", e);
        }
    }
}
