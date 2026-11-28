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
import com.google.gson.JsonSyntaxException;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Safaricom Daraja, ported from Seam Bima's proven client: OAuth token cached per consumer key (one lock per key), Lipa
 * na M-Pesa Online prompt and status query (password = base64(shortcode + passkey + timestamp), timestamp in East
 * Africa Time), C2B URL registration (ResponseType Completed, so a payment still goes through when our validation
 * address is down) and the sandbox's C2B simulate.
 */
public class DarajaClient {

    private static final ZoneOffset EAST_AFRICA = ZoneOffset.ofHours(3);
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT);
    private static final String STILL_PROCESSING = "4999";
    private static final String BEING_PROCESSED = "500.001.1001";
    private static final String ALREADY_REGISTERED = "500.003.1001";
    private static final Map<String, ReentrantLock> TOKEN_LOCKS = new ConcurrentHashMap<>();
    private static final Map<String, Token> TOKENS = new ConcurrentHashMap<>();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final MpesaProperties properties;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final Gson gson = new Gson();

    private record Token(String value, Instant expiresAt) {
    }

    public record StkAccepted(String merchantRequestId, String checkoutRequestId) {
    }

    /** A prompt's outcome as the status query reports it (it carries no receipt). */
    public record StkStatus(String resultCode, String resultDescription) {
    }

    public DarajaClient(MpesaProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public StkAccepted stkPush(String phone, BigDecimal amount, String accountReference, String description) {
        Map<String, Object> body = stkBody(properties.getShortCode(), properties.getPasskey(), timestamp());
        body.put("TransactionType", "CustomerPayBillOnline");
        body.put("Amount", amount.setScale(0, RoundingMode.CEILING).longValueExact());
        body.put("PartyA", phone);
        body.put("PartyB", properties.getShortCode());
        body.put("PhoneNumber", phone);
        body.put("CallBackURL", properties.stkCallbackUrl());
        body.put("AccountReference", clip(accountReference, 12));
        body.put("TransactionDesc", clip(description, 13));
        JsonObject answer = post("mpesa/stkpush/v1/processrequest", body);
        if (!"0".equals(text(answer, "ResponseCode"))) {
            throw new DarajaException(text(answer, "ResponseCode"), text(answer, "ResponseDescription"), false, false);
        }
        return new StkAccepted(text(answer, "MerchantRequestID"), text(answer, "CheckoutRequestID"));
    }

    /** The prompt's outcome when its callback has not come; null while Daraja is still processing it (4999). */
    public StkStatus stkQuery(String checkoutRequestId) {
        Map<String, Object> body = stkBody(properties.getShortCode(), properties.getPasskey(), timestamp());
        body.put("CheckoutRequestID", checkoutRequestId);
        try {
            JsonObject answer = post("mpesa/stkpushquery/v1/query", body);
            String result = text(answer, "ResultCode");
            return result.isEmpty() || STILL_PROCESSING.equals(result) ? null : new StkStatus(result, text(answer, "ResultDesc"));
        } catch (DarajaException e) {
            if (BEING_PROCESSED.equals(e.getCode())) {
                return null;
            }
            throw e;
        }
    }

    /**
     * Tells Safaricom where to send the paybill's payments. True when registered now, false when it already held
     * addresses.
     */
    public boolean registerC2b() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ShortCode", properties.effectiveC2bShortCode());
        body.put("ResponseType", "Completed");
        body.put("ConfirmationURL", properties.c2bConfirmationUrl());
        body.put("ValidationURL", properties.c2bValidationUrl());
        try {
            JsonObject answer = post("mpesa/c2b/v2/registerurl", body);
            String code = text(answer, "ResponseCode");
            if ("0".equals(code) || "00000000".equals(code)) {
                return true;
            }
            if (alreadyRegistered(text(answer, "ResponseDescription"))) {
                return false;
            }
            throw new DarajaException(code, text(answer, "ResponseDescription"), false, false);
        } catch (DarajaException e) {
            if (ALREADY_REGISTERED.equals(e.getCode()) || alreadyRegistered(e.getMessage())) {
                return false;
            }
            throw e;
        }
    }

    /**
     * Sandbox only: Safaricom pretends a customer paid the paybill; the result arrives later at the confirmation
     * address.
     */
    public String simulateC2b(BigDecimal amount, String msisdn, String billReference) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ShortCode", properties.effectiveC2bShortCode());
        body.put("CommandID", "CustomerPayBillOnline");
        body.put("Amount", amount.setScale(0, RoundingMode.CEILING).longValueExact());
        body.put("Msisdn", msisdn);
        body.put("BillRefNumber", billReference);
        JsonObject answer = post("mpesa/c2b/v1/simulate", body);
        String code = text(answer, "ResponseCode");
        if (!code.isEmpty() && !"0".equals(code)) {
            throw new DarajaException(code, text(answer, "ResponseDescription"), false, false);
        }
        String id = text(answer, "OriginatorCoversationID");
        return id.isEmpty() ? text(answer, "ConversationID") : id;
    }

    static Map<String, Object> stkBody(String shortCode, String passkey, String timestamp) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("BusinessShortCode", shortCode);
        body.put("Password", Base64.getEncoder().encodeToString((shortCode + passkey + timestamp).getBytes(StandardCharsets.UTF_8)));
        body.put("Timestamp", timestamp);
        return body;
    }

    String timestamp() {
        return clock.instant().atOffset(EAST_AFRICA).format(TIMESTAMP);
    }

    private static boolean alreadyRegistered(String text) {
        return text != null && text.toLowerCase(Locale.ROOT).contains("already registered");
    }

    private static String clip(String text, int length) {
        return text.length() > length ? text.substring(0, length) : text;
    }

    private URI uri(String path) {
        String base = properties.getDarajaBaseUrl();
        return URI.create((base.endsWith("/") ? base : base + "/") + path);
    }

    private JsonObject post(String path, Map<String, Object> body) {
        String token = token();
        HttpRequest request = HttpRequest.newBuilder(uri(path)).timeout(TIMEOUT).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(gson.toJson(body))).build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            throw new DarajaException(DarajaException.TIMED_OUT, String.valueOf(e.getMessage()), true, false, e);
        } catch (IOException e) {
            // Every failure of the post is "it may have gone": never sent again by itself.
            throw new DarajaException("unreachable", String.valueOf(e.getMessage()), true, false, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DarajaException("unreachable", "interrupted", true, false, e);
        }
        JsonObject answer = parse(response.body());
        if (response.statusCode() >= 400) {
            String code = text(answer, "errorCode");
            throw new DarajaException(code.isEmpty() ? String.valueOf(response.statusCode()) : code, text(answer, "errorMessage"),
                    response.statusCode() >= 500 && !BEING_PROCESSED.equals(code), false);
        }
        return answer;
    }

    private String token() {
        String key = properties.getDarajaBaseUrl() + "|" + properties.getConsumerKey();
        ReentrantLock lock = TOKEN_LOCKS.computeIfAbsent(key, k -> new ReentrantLock());
        try {
            if (!lock.tryLock(30, TimeUnit.SECONDS)) {
                throw new DarajaException(DarajaException.BUSY, "Another request has been fetching Daraja's token for too long.", true,
                        true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DarajaException(DarajaException.BUSY, "interrupted", true, true, e);
        }
        try {
            Token cached = TOKENS.get(key);
            if (cached != null && clock.instant().isBefore(cached.expiresAt())) {
                return cached.value();
            }
            String basic = Base64.getEncoder()
                    .encodeToString((properties.getConsumerKey() + ":" + properties.getConsumerSecret()).getBytes(StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(uri("oauth/v1/generate?grant_type=client_credentials")).timeout(TIMEOUT)
                    .header("Authorization", "Basic " + basic).GET().build();
            HttpResponse<String> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                throw new DarajaException("unreachable", String.valueOf(e.getMessage()), true, true, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DarajaException("unreachable", "interrupted", true, true, e);
            }
            if (response.statusCode() >= 500) {
                throw new DarajaException(String.valueOf(response.statusCode()), "Daraja could not issue a token.", true, true);
            }
            if (response.statusCode() >= 400) {
                throw new DarajaException(DarajaException.CREDENTIALS_REFUSED, "Daraja refused the consumer key and secret.", false, true);
            }
            JsonObject answer = parse(response.body());
            String value = text(answer, "access_token");
            long seconds;
            try {
                seconds = Long.parseLong(text(answer, "expires_in"));
            } catch (NumberFormatException e) {
                seconds = 3599;
            }
            TOKENS.put(key, new Token(value, clock.instant().plusSeconds(Math.max(60, seconds - 60))));
            return value;
        } finally {
            lock.unlock();
        }
    }

    private static JsonObject parse(String body) {
        try {
            JsonElement e = JsonParser.parseString(body == null ? "" : body);
            return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (JsonSyntaxException e) {
            return new JsonObject();
        }
    }

    static String text(JsonObject o, String name) {
        if (o == null || !o.has(name) || o.get(name).isJsonNull()) {
            return "";
        }
        JsonElement v = o.get(name);
        return v.isJsonPrimitive() ? v.getAsString() : v.toString();
    }
}
