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
package com.seamline.fineract.sacco.mpesa;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Daraja's callbacks: /api/v1/seam/pay/... with no sign-in (permitted by {@link MpesaCallbackSecurityConfiguration}),
 * each on a secret path token compared in constant time; a wrong token is answered 404 so the path does not reveal
 * itself. Off in Simulator mode (the simulator calls the same code directly). Work runs inside Fineract as its system
 * user.
 */
@Slf4j
@Path("/v1/seam/pay")
@Consumes({ MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN, MediaType.WILDCARD })
@Produces(MediaType.APPLICATION_JSON)
public class MpesaCallbackApiResource {

    private static final Map<String, String> ACCEPTED = Map.of("ResultCode", "0", "ResultDesc", "Accepted");
    /** C2B00012: invalid account number. */
    private static final Map<String, String> INVALID_ACCOUNT = Map.of("ResultCode", "C2B00012", "ResultDesc", "Rejected");
    private static final Map<String, String> REJECTED = Map.of("ResultCode", "C2B00016", "ResultDesc", "Rejected");

    private final MpesaProperties properties;
    private final PaymentPrompts prompts;
    private final PaymentPoster poster;
    private final SystemContext system;
    private final Gson gson = new Gson();

    public MpesaCallbackApiResource(MpesaProperties properties, PaymentPrompts prompts, PaymentPoster poster, SystemContext system) {
        this.properties = properties;
        this.prompts = prompts;
        this.poster = poster;
        this.system = system;
    }

    static boolean authorised(String token, MpesaProperties p) {
        return p.getMode() != MpesaMode.SIMULATOR && p.getCallbackToken() != null && p.getCallbackToken().length() >= 24 && token != null
                && MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), p.getCallbackToken().getBytes(StandardCharsets.UTF_8));
    }

    @POST
    @Path("stk/{token}/callback")
    public Response stkCallback(@PathParam("token") String token, String body) {
        if (!authorised(token, properties)) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        StkAnswer answer = StkAnswer.parse(object(body));
        if (answer != null) {
            try {
                system.asSystem(properties.getTenant(), () -> {
                    prompts.answer(answer);
                    return null;
                });
            } catch (RuntimeException e) {
                // The answer is recorded before posting; a posting failure is retried by the worker. Daraja is told it
                // was received.
                log.error("M-Pesa prompt callback could not be handled", e);
            }
        }
        return ok(ACCEPTED);
    }

    @POST
    @Path("c2b/{token}/validation")
    public Response validation(@PathParam("token") String token, String body) {
        if (!authorised(token, properties)) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        if (!properties.isRejectUnknownAccounts()) {
            return ok(ACCEPTED);
        }
        C2BConfirmation c = C2BConfirmation.from(object(body));
        try {
            BigDecimal amount = StkAnswer.decimal(c.transAmount());
            PaymentPoster.Resolution r = system.asSystem(properties.getTenant(),
                    () -> poster.resolve(c.billRefNumber(), amount == null || amount.signum() <= 0 ? BigDecimal.ONE : amount));
            return ok(r.member() == null ? INVALID_ACCOUNT : ACCEPTED);
        } catch (RuntimeException e) {
            return ok(ACCEPTED); // never refuse a member's money because we could not check
        }
    }

    @POST
    @Path("c2b/{token}/confirmation")
    public Response confirmation(@PathParam("token") String token, String body) {
        if (!authorised(token, properties)) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        String[] error = new String[1];
        IncomingPayment incoming = C2BConfirmation.from(object(body)).toPayment(false, error);
        if (incoming == null) {
            log.warn("M-Pesa confirmation rejected: {}", error[0]);
            return ok(REJECTED);
        }
        try {
            system.asSystem(properties.getTenant(), () -> poster.ingest(incoming));
        } catch (RuntimeException e) {
            // Not stored: Daraja is told, so it sends the confirmation again.
            log.error("M-Pesa confirmation could not be stored", e);
            return Response.status(Response.Status.SERVICE_UNAVAILABLE).build();
        }
        return ok(ACCEPTED);
    }

    private Response ok(Map<String, String> result) {
        return Response.ok(gson.toJson(result), MediaType.APPLICATION_JSON).build();
    }

    private static JsonObject object(String body) {
        try {
            JsonElement e = JsonParser.parseString(body == null ? "" : body);
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }
}
