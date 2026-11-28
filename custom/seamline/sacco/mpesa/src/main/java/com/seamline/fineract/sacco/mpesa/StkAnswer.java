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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Safaricom's answer to a payment prompt, as its callback carries it ({@code Body.stkCallback}). */
public record StkAnswer(String checkoutRequestId, String resultCode, String resultDescription, String receipt, BigDecimal amount,
        OffsetDateTime paidAt) {

    static final DateTimeFormatter DARAJA_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT);

    public static StkAnswer parse(JsonObject body) {
        if (body == null || !body.has("Body") || !body.get("Body").isJsonObject()) {
            return null;
        }
        JsonObject b = body.getAsJsonObject("Body");
        if (!b.has("stkCallback") || !b.get("stkCallback").isJsonObject()) {
            return null;
        }
        JsonObject cb = b.getAsJsonObject("stkCallback");
        String id = DarajaClient.text(cb, "CheckoutRequestID");
        if (id.isEmpty()) {
            return null;
        }
        String receipt = null;
        BigDecimal amount = null;
        OffsetDateTime paidAt = null;
        if (cb.has("CallbackMetadata") && cb.get("CallbackMetadata").isJsonObject() && cb.getAsJsonObject("CallbackMetadata").has("Item")
                && cb.getAsJsonObject("CallbackMetadata").get("Item").isJsonArray()) {
            for (JsonElement e : cb.getAsJsonObject("CallbackMetadata").getAsJsonArray("Item")) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject item = e.getAsJsonObject();
                String value = DarajaClient.text(item, "Value");
                switch (DarajaClient.text(item, "Name")) {
                    case "MpesaReceiptNumber" -> receipt = value;
                    case "Amount" -> amount = decimal(value);
                    case "TransactionDate" -> paidAt = time(value);
                    default -> {
                    }
                }
            }
        }
        return new StkAnswer(id, DarajaClient.text(cb, "ResultCode"), DarajaClient.text(cb, "ResultDesc"), receipt, amount, paidAt);
    }

    static BigDecimal decimal(String text) {
        try {
            return text == null || text.isBlank() ? null : new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** yyyyMMddHHmmss, East Africa Time. */
    static OffsetDateTime time(String text) {
        try {
            return text == null ? null : PaymentPoster.fromNairobi(LocalDateTime.parse(text.trim(), DARAJA_TIME));
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
