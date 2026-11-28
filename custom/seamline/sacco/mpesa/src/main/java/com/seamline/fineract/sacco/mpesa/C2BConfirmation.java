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

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Safaricom Daraja's C2B validation/confirmation body (field names as Safaricom sends them), reduced to what posting
 * needs.
 */
public record C2BConfirmation(String transactionType, String transId, String transTime, String transAmount, String businessShortCode,
        String billRefNumber, String msisdn, String firstName, String middleName, String lastName) {

    public static C2BConfirmation from(JsonObject o) {
        return new C2BConfirmation(DarajaClient.text(o, "TransactionType"), DarajaClient.text(o, "TransID"),
                DarajaClient.text(o, "TransTime"), DarajaClient.text(o, "TransAmount"), DarajaClient.text(o, "BusinessShortCode"),
                DarajaClient.text(o, "BillRefNumber"), DarajaClient.text(o, "MSISDN"), DarajaClient.text(o, "FirstName"),
                DarajaClient.text(o, "MiddleName"), DarajaClient.text(o, "LastName"));
    }

    /** The payment, or null with the reason in {@code error[0]} when it cannot be a real payment. */
    public IncomingPayment toPayment(boolean simulated, String[] error) {
        String id = transId == null ? "" : transId.trim().toUpperCase(Locale.ROOT);
        if (id.length() < 8 || id.length() > 20 || !id.chars().allMatch(Character::isLetterOrDigit)) {
            error[0] = "TransID must be letters and digits.";
            return null;
        }
        BigDecimal amount = StkAnswer.decimal(transAmount);
        if (amount == null || amount.signum() <= 0) {
            error[0] = "TransAmount must be a positive amount.";
            return null;
        }
        OffsetDateTime at = StkAnswer.time(transTime);
        if (at == null) {
            error[0] = "TransTime must be yyyyMMddHHmmss.";
            return null;
        }
        String name = Stream.of(firstName, middleName, lastName).filter(n -> n != null && !n.isBlank()).map(String::trim)
                .collect(Collectors.joining(" "));
        return new IncomingPayment(id, "PAYBILL", simulated, amount, at,
                billRefNumber == null || billRefNumber.isBlank() ? null : billRefNumber.trim(), Phones.mask(msisdn),
                name.isEmpty() ? null : name, businessShortCode == null ? null : businessShortCode.trim(), null);
    }
}
