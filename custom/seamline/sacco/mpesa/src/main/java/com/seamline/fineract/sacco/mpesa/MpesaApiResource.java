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
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.useradministration.domain.AppUser;

/**
 * Staff API: /api/v1/seam/mpesa/... (Fineract sign-in; READ_SEAM_MPESA to read,
 * STKPUSH/SIMULATE/ALLOCATE/CONFIGURE_SEAM_MPESA to act).
 */
@Path("/v1/seam/mpesa")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class MpesaApiResource {

    private static final String ENTITY = "SEAM_MPESA";
    private final PlatformSecurityContext security;
    private final MpesaStore store;
    private final MemberDirectory directory;
    private final PaymentPoster poster;
    private final PaymentPrompts prompts;
    private final DarajaClient daraja;
    private final MpesaProperties properties;
    private final Clock clock;
    private final SystemContext system;
    private final Gson gson = new GsonBuilder().serializeNulls().create();

    public MpesaApiResource(PlatformSecurityContext security, MpesaStore store, MemberDirectory directory, PaymentPoster poster,
            PaymentPrompts prompts, DarajaClient daraja, MpesaProperties properties, Clock clock, SystemContext system) {
        this.system = system;
        this.security = security;
        this.store = store;
        this.directory = directory;
        this.poster = poster;
        this.prompts = prompts;
        this.daraja = daraja;
        this.properties = properties;
        this.clock = clock;
    }

    private AppUser read() {
        AppUser user = security.authenticatedUser();
        user.validateHasReadPermission(ENTITY);
        return user;
    }

    private AppUser act(String action) {
        AppUser user = security.authenticatedUser();
        String code = action + "_" + ENTITY;
        user.validateHasPermissionTo(code, List.of("ALL_FUNCTIONS", "ALL_FUNCTIONS_WRITE", code));
        return user;
    }

    @GET
    @Path("status")
    public String status() {
        read();
        LocalDate today = PaymentPoster.nairobiDate(OffsetDateTime.now(clock));
        Map<String, Object> byStatus = new LinkedHashMap<>();
        long count = 0;
        BigDecimal amount = BigDecimal.ZERO;
        for (Map<String, Object> row : store.totalsByStatus(today)) {
            long n = ((Number) row.get("n")).longValue();
            BigDecimal a = (BigDecimal) row.get("amount");
            byStatus.put((String) row.get("status"), Map.of("count", n, "amount", a));
            count += n;
            amount = amount.add(a);
        }
        Map<String, Object> suspense = store.totalsFor(MpesaPayment.IN_SUSPENSE);
        Map<String, Object> failed = store.totalsFor(MpesaPayment.FAILED);
        Map<String, Object> m = new LinkedHashMap<>();
        boolean simulator = properties.getMode() == MpesaMode.SIMULATOR;
        m.put("mode", simulator ? "Simulator" : "Sandbox");
        m.put("paybill", simulator ? null : properties.effectiveC2bShortCode());
        m.put("stkShortCode", simulator ? null : properties.getShortCode());
        m.put("today", Map.of("date", today.toString(), "count", count, "amount", amount, "byStatus", byStatus));
        m.put("suspense", Map.of("count", ((Number) suspense.get("n")).longValue(), "amount", suspense.get("amount")));
        m.put("failed", Map.of("count", ((Number) failed.get("n")).longValue(), "amount", failed.get("amount")));
        return gson.toJson(m);
    }

    @GET
    @Path("members")
    public String members(@QueryParam("q") String q) {
        AppUser user = read();
        String hierarchy = user.getOffice() == null ? "." : user.getOffice().getHierarchy();
        return gson.toJson(directory.search(q, hierarchy).stream().map(Views::member).toList());
    }

    @GET
    @Path("members/{clientId}/targets")
    public String targets(@PathParam("clientId") long clientId) {
        read();
        MemberSummary member = directory.findById(clientId).orElseThrow(() -> PaymentPoster.invalid("No such member."));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("member", Views.member(member));
        m.put("phone", Phones.normalise(member.mobile()));
        m.put("targets", Views.targets(MemberDirectory.targets(directory.accounts(member))));
        return gson.toJson(m);
    }

    @GET
    @Path("payments")
    public String payments(@QueryParam("status") String status, @QueryParam("source") String source, @QueryParam("from") String from,
            @QueryParam("to") String to, @QueryParam("member") String member, @QueryParam("limit") Integer limit) {
        read();
        List<String> statuses = status == null || status.isBlank() ? List.of()
                : Arrays.stream(status.split(",")).map(s -> s.trim().toUpperCase(Locale.ROOT)).filter(s -> !s.isEmpty()).toList();
        int max = limit == null ? 100 : Math.max(1, Math.min(500, limit));
        return gson.toJson(store.listPayments(statuses, source == null || source.isBlank() ? null : source.toUpperCase(Locale.ROOT),
                date(from), date(to), member, max).stream().map(Views::payment).toList());
    }

    @GET
    @Path("payments/{id}")
    public String payment(@PathParam("id") long id) {
        read();
        return gson.toJson(Views.payment(store.find(id).orElseThrow(() -> PaymentPoster.invalid("No such payment."))));
    }

    @GET
    @Path("requests")
    public String requests(@QueryParam("status") String status, @QueryParam("limit") Integer limit) {
        read();
        List<PaymentRequest> rows = store.listRequests(status == null ? null : status.toUpperCase(Locale.ROOT),
                limit == null ? 50 : Math.max(1, Math.min(500, limit)));
        Map<Long, String> statuses = store
                .paymentStatuses(rows.stream().map(PaymentRequest::getPaymentId).filter(Objects::nonNull).toList());
        return gson.toJson(
                rows.stream().map(r -> Views.request(r, r.getPaymentId() == null ? null : statuses.get(r.getPaymentId()), null)).toList());
    }

    @GET
    @Path("requests/{id}")
    public String request(@PathParam("id") long id) {
        read();
        PaymentRequest r = store.findRequest(id).orElseThrow(() -> PaymentPoster.invalid("No such payment request."));
        MpesaPayment p = r.getPaymentId() == null ? null : store.find(r.getPaymentId()).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("request", Views.request(r, p == null ? null : p.getStatus(), p == null ? null : p.getNote()));
        m.put("payment", p == null ? null : Views.payment(p));
        return gson.toJson(m);
    }

    @POST
    @Path("requests")
    public String sendPrompt(String body) {
        AppUser user = act("STKPUSH");
        JsonObject o = json(body);
        PaymentPrompts.PromptCommand command = new PaymentPrompts.PromptCommand(o.has("clientId") ? o.get("clientId").getAsLong() : null,
                DarajaClient.text(o, "reference"), StkAnswer.decimal(DarajaClient.text(o, "amount")), DarajaClient.text(o, "phone"),
                DarajaClient.text(o, "simulateOutcome"));
        try {
            return gson.toJson(Views.request(prompts.send(command, user.getUsername()), null, null));
        } catch (MpesaRequestException e) {
            throw PaymentPoster.invalid(e.getMessage(), e);
        }
    }

    @POST
    @Path("simulate-paybill")
    public String simulatePaybill(String body) {
        act("SIMULATE");
        JsonObject o = json(body);
        BigDecimal amount = StkAnswer.decimal(DarajaClient.text(o, "amount"));
        if (amount == null || amount.compareTo(BigDecimal.ONE) < 0 || amount.compareTo(BigDecimal.valueOf(250_000)) > 0
                || amount.stripTrailingZeros().scale() > 0) {
            throw PaymentPoster.invalid("Enter a whole-shilling amount between KES 1 and KES 250,000.");
        }
        String phone = Phones.normalise(DarajaClient.text(o, "phone"));
        if (phone == null) {
            throw PaymentPoster.invalid("Enter a Safaricom number such as 0712 345 678.");
        }
        String reference = DarajaClient.text(o, "accountNumber").trim();
        Map<String, Object> m = new LinkedHashMap<>();
        if (properties.getMode() == MpesaMode.SANDBOX) {
            try {
                m.put("mode", "Sandbox");
                m.put("conversationId", daraja.simulateC2b(amount, phone, reference));
                m.put("message",
                        "Sent to the Daraja sandbox. The payment appears in the list when Safaricom confirms it (usually within a minute).");
                return gson.toJson(m);
            } catch (DarajaException e) {
                throw PaymentPoster.invalid("The Daraja sandbox refused the simulation: " + e.getMessage(), e);
            }
        }
        // Simulator: the same confirmation path as a real paybill payment, with a SIM receipt. Posted as the system
        // user, like a callback.
        // A receipt may be given to replay a confirmation already sent (it must be a simulated one): nothing new is
        // posted.
        String replay = DarajaClient.text(o, "receipt").trim().toUpperCase(Locale.ROOT);
        if (!replay.isEmpty() && !replay.matches("^SIM[A-Z0-9]{7}$")) {
            throw PaymentPoster.invalid("Only a simulated receipt (SIM and 7 letters or digits) can be replayed.");
        }
        C2BConfirmation c = new C2BConfirmation("Pay Bill", replay.isEmpty() ? PaymentPrompts.newSimulatedReceipt() : replay,
                OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.ofHours(3)).format(StkAnswer.DARAJA_TIME),
                amount.toPlainString(), "SIMULATOR", reference, phone, "Simulated", null, "Payer");
        String[] error = new String[1];
        IncomingPayment incoming = c.toPayment(true, error);
        if (incoming == null) {
            throw PaymentPoster.invalid(error[0]);
        }
        PaymentPoster.Ingested ingested = system.asSystem(properties.getTenant(), () -> poster.ingest(incoming));
        m.put("mode", "Simulator");
        m.put("duplicate", ingested.duplicate());
        m.put("payment", Views.payment(ingested.payment()));
        return gson.toJson(m);
    }

    @POST
    @Path("payments/{id}/allocate")
    public String allocate(@PathParam("id") long id, String body) {
        act("ALLOCATE");
        JsonObject o = json(body);
        if (!o.has("clientId")) {
            throw PaymentPoster.invalid("Pick the member.");
        }
        try {
            return gson.toJson(Views.payment(poster.allocate(id, o.get("clientId").getAsLong(), DarajaClient.text(o, "reference"))));
        } catch (MpesaRequestException e) {
            throw PaymentPoster.invalid(e.getMessage(), e);
        }
    }

    @POST
    @Path("payments/{id}/retry")
    public String retry(@PathParam("id") long id) {
        act("ALLOCATE");
        MpesaPayment p = store.find(id).orElseThrow(() -> PaymentPoster.invalid("No such payment."));
        if (!MpesaPayment.FAILED.equals(p.getStatus())) {
            throw PaymentPoster.invalid("Only a failed payment can be retried; this one is " + p.getStatus() + ".");
        }
        return gson.toJson(Views.payment(poster.process(id)));
    }

    @POST
    @Path("register-urls")
    public String registerUrls() {
        act("CONFIGURE");
        if (properties.getMode() != MpesaMode.SANDBOX) {
            throw PaymentPoster.invalid("Registering paybill addresses with Safaricom is only for Sandbox mode; the simulator needs none.");
        }
        try {
            boolean registered = daraja.registerC2b();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("shortCode", properties.effectiveC2bShortCode());
            m.put("registered", registered);
            m.put("message", registered ? "Safaricom now sends this paybill's payments here."
                    : "Safaricom already held addresses for this paybill.");
            return gson.toJson(m);
        } catch (DarajaException e) {
            throw PaymentPoster.invalid("Safaricom refused the registration: " + e.getMessage(), e);
        }
    }

    private static JsonObject json(String body) {
        try {
            var e = JsonParser.parseString(body == null || body.isBlank() ? "{}" : body);
            if (e.isJsonObject()) {
                return e.getAsJsonObject();
            }
        } catch (RuntimeException ignored) {
            // falls through to the error below
        }
        throw PaymentPoster.invalid("The request body must be a JSON object.");
    }

    private static LocalDate date(String text) {
        try {
            return text == null || text.isBlank() ? null : LocalDate.parse(text.trim());
        } catch (RuntimeException e) {
            throw PaymentPoster.invalid("Dates are yyyy-MM-dd.", e);
        }
    }
}
