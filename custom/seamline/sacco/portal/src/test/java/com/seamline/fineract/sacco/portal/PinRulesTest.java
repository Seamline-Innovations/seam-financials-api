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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PinRulesTest {

    private static final LocalDate BORN = LocalDate.of(1982, 10, 20);

    @ParameterizedTest
    @ValueSource(strings = { "482916", "102938", "135790", "112233", "123457", "012346", "908172" })
    void ordinary_pins_are_fine(String pin) {
        assertNull(PinRules.problem(pin, BORN));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "12345", "1234567", "12a456", " 48291", "48 916", "４８２９１６" })
    void pins_are_exactly_six_digits(String pin) {
        assertEquals("Your PIN must be exactly 6 digits.", PinRules.problem(pin, null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "000000", "111111", "999999" })
    void one_digit_repeated_is_refused(String pin) {
        assertNotNull(PinRules.problem(pin, null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "123456", "654321", "012345", "543210", "234567", "345678", "456789", "987654", "876543" })
    void straight_runs_are_refused(String pin) {
        assertEquals("Your PIN cannot be a straight run of digits, such as 123456 or 654321.", PinRules.problem(pin, null));
    }

    @Test
    void the_date_of_birth_is_refused_only_when_known() {
        assertEquals("Your PIN cannot be your date of birth.", PinRules.problem("201082", BORN));
        assertNull(PinRules.problem("201082", null));
        assertNull(PinRules.problem("201082", LocalDate.of(1982, 10, 21)));
    }

    @Test
    void one_time_pins_satisfy_the_rules_and_vary() {
        SecureRandom random = new SecureRandom();
        String first = PinRules.generate(random, BORN);
        boolean differs = false;
        for (int i = 0; i < 2000; i++) {
            String pin = PinRules.generate(random, BORN);
            assertNull(PinRules.problem(pin, BORN), pin);
            differs |= !pin.equals(first);
        }
        assertTrue(differs, "one-time PINs vary");
    }
}
