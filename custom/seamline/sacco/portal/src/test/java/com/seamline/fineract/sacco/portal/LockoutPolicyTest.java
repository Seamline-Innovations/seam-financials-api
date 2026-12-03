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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LockoutPolicyTest {

    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 3, 9, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void four_wrong_pins_in_a_row_do_not_lock() {
        int attempts = 0;
        for (int i = 1; i <= 4; i++) {
            LockoutPolicy.Failure f = LockoutPolicy.afterWrongPin(attempts, NOW);
            assertFalse(f.locked());
            assertNull(f.lockedUntil());
            assertEquals(i, f.attempts());
            attempts = f.attempts();
        }
    }

    @Test
    void the_fifth_wrong_pin_locks_for_fifteen_minutes_and_starts_the_count_again() {
        LockoutPolicy.Failure f = LockoutPolicy.afterWrongPin(4, NOW);
        assertTrue(f.locked());
        assertEquals(NOW.plusMinutes(15), f.lockedUntil());
        assertEquals(0, f.attempts());
    }

    @Test
    void a_lock_holds_until_its_time_has_passed() {
        OffsetDateTime until = NOW.plusMinutes(15);
        assertTrue(LockoutPolicy.isLocked(until, NOW));
        assertTrue(LockoutPolicy.isLocked(until, until.minusSeconds(1)));
        assertFalse(LockoutPolicy.isLocked(until, until));
        assertFalse(LockoutPolicy.isLocked(until, until.plusSeconds(1)));
        assertFalse(LockoutPolicy.isLocked(null, NOW));
    }
}
