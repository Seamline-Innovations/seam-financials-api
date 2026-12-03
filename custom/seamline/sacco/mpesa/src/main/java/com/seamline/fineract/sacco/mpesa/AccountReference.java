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

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed paybill account number: {@code memberNumber} for member targets, {@code accountNumber} for a Fineract
 * account.
 */
public record AccountReference(TargetKind kind, String normalised, String memberNumber, String accountNumber, String accountType) {

    public static final String LOAN = "LOAN";
    public static final String SAVINGS = "SAVINGS";

    /**
     * Member number (M + 4 to 6 digits) with an optional -D/-S/-SH/-L suffix; the dash is optional ("M1001D").
     */
    private static final Pattern MEMBER = Pattern.compile("^(M[0-9]{4,6})(?:-?(SH|[DSL]))?$");
    /**
     * A Fineract account number: digits (Fineract pads them to nine). Loans and savings are numbered separately, so the
     * same digits can name one of each: L or S in front says which (the staff screens always send it).
     */
    private static final Pattern FINERACT_ACCOUNT = Pattern.compile("^([LS])?([0-9]{1,20})$");

    /** Case-insensitive, spaces ignored. */
    public static AccountReference parse(String text) {
        String normalised = (text == null ? "" : text).replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        if (normalised.isEmpty()) {
            return new AccountReference(TargetKind.UNKNOWN, normalised, null, null, null);
        }
        Matcher m = MEMBER.matcher(normalised);
        if (m.matches()) {
            String suffix = m.group(2) == null ? "" : m.group(2);
            TargetKind kind = switch (suffix) {
                case "D" -> TargetKind.DEPOSITS;
                case "S" -> TargetKind.SAVINGS;
                case "SH" -> TargetKind.SHARES;
                case "L" -> TargetKind.OLDEST_LOAN;
                default -> TargetKind.MEMBER_DEFAULT;
            };
            return new AccountReference(kind, normalised, m.group(1), null, null);
        }
        Matcher a = FINERACT_ACCOUNT.matcher(normalised);
        if (a.matches()) {
            String type = a.group(1) == null ? null : "L".equals(a.group(1)) ? LOAN : SAVINGS;
            return new AccountReference(TargetKind.ACCOUNT_NUMBER, normalised, null, a.group(2), type);
        }
        return new AccountReference(TargetKind.UNKNOWN, normalised, null, null, null);
    }
}
