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

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Member PIN rules (conventions.md, Member portal): exactly 6 digits, not one digit repeated, not a straight run up or
 * down (123456, 654321) and not the member's date of birth as DDMMYY.
 */
public final class PinRules {

    public static final int LENGTH = 6;
    private static final DateTimeFormatter DDMMYY = DateTimeFormatter.ofPattern("ddMMyy");

    private PinRules() {}

    /** Why this PIN cannot be used, in words for the member; null when it can. */
    public static String problem(String pin, LocalDate dateOfBirth) {
        if (pin == null || pin.length() != LENGTH || !pin.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return "Your PIN must be exactly 6 digits.";
        }
        if (pin.chars().allMatch(c -> c == pin.charAt(0))) {
            return "Your PIN cannot be one digit repeated, such as 111111.";
        }
        if (straightRun(pin)) {
            return "Your PIN cannot be a straight run of digits, such as 123456 or 654321.";
        }
        if (dateOfBirth != null && pin.equals(dateOfBirth.format(DDMMYY))) {
            return "Your PIN cannot be your date of birth.";
        }
        return null;
    }

    /** A random one-time PIN (SecureRandom) that itself satisfies the rules. */
    public static String generate(SecureRandom random, LocalDate dateOfBirth) {
        while (true) {
            StringBuilder b = new StringBuilder(LENGTH);
            for (int i = 0; i < LENGTH; i++) {
                b.append((char) ('0' + random.nextInt(10)));
            }
            String pin = b.toString();
            if (problem(pin, dateOfBirth) == null) {
                return pin;
            }
        }
    }

    static boolean straightRun(String pin) {
        int step = pin.charAt(1) - pin.charAt(0);
        if (step != 1 && step != -1) {
            return false;
        }
        for (int i = 2; i < pin.length(); i++) {
            if (pin.charAt(i) - pin.charAt(i - 1) != step) {
                return false;
            }
        }
        return true;
    }
}
