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

/** Kenyan mobile numbers as Daraja wants them (2547XXXXXXXX / 2541XXXXXXXX), and masked for display. */
public final class Phones {

    private Phones() {}

    public static String normalise(String text) {
        String digits = (text == null ? "" : text).replaceAll("[^0-9]", "");
        if (digits.startsWith("254")) {
            digits = digits.substring(3);
        } else if (digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        return digits.length() == 9 && (digits.charAt(0) == '7' || digits.charAt(0) == '1') ? "254" + digits : null;
    }

    /**
     * Country prefix and last three digits only (2547******123). Daraja often sends a hash instead of the number:
     * anything else is dropped.
     */
    public static String mask(String msisdn) {
        String d = msisdn == null ? "" : msisdn.trim();
        if (d.length() < 10 || d.length() > 15 || !d.chars().allMatch(Character::isDigit)) {
            return null;
        }
        return d.substring(0, 4) + "*".repeat(d.length() - 7) + d.substring(d.length() - 3);
    }
}
