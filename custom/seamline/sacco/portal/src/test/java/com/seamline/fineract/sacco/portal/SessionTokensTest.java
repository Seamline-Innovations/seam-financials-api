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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SessionTokensTest {

    private static final OffsetDateTime SIGNED_IN = OffsetDateTime.of(2026, 12, 3, 6, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void tokens_are_32_random_bytes_in_url_safe_base64() {
        SecureRandom random = new SecureRandom();
        String token = SessionTokens.newToken(random);
        assertEquals(43, token.length());
        assertEquals(32, Base64.getUrlDecoder().decode(token).length);
        assertTrue(SessionTokens.wellFormed(token));
        assertNotEquals(token, SessionTokens.newToken(random));
    }

    @Test
    void only_the_sha256_is_stored() {
        // FIPS 180-2 test vector
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", SessionTokens.hash("abc"));
        String token = SessionTokens.newToken(new SecureRandom());
        String hash = SessionTokens.hash(token);
        assertEquals(64, hash.length());
        assertFalse(hash.contains(token));
        assertEquals(hash, SessionTokens.hash(token));
    }

    @Test
    void malformed_tokens_are_refused_before_any_lookup() {
        assertFalse(SessionTokens.wellFormed(null));
        assertFalse(SessionTokens.wellFormed(""));
        assertFalse(SessionTokens.wellFormed("abc"));
        assertFalse(SessionTokens.wellFormed("a".repeat(42) + "="));
        assertFalse(SessionTokens.wellFormed("a".repeat(42) + "/"));
        assertTrue(SessionTokens.wellFormed("a".repeat(41) + "-_"));
    }

    @Test
    void sessions_end_after_ten_idle_minutes() {
        OffsetDateTime lastSeen = SIGNED_IN.plusMinutes(30);
        assertFalse(SessionTokens.isExpired(SIGNED_IN, lastSeen, lastSeen.plusMinutes(9).plusSeconds(59)));
        assertTrue(SessionTokens.isExpired(SIGNED_IN, lastSeen, lastSeen.plusMinutes(10)));
        assertTrue(SessionTokens.isExpired(SIGNED_IN, lastSeen, lastSeen.plusHours(1)));
    }

    @Test
    void sessions_end_twelve_hours_after_sign_in_however_busy() {
        OffsetDateTime almost = SIGNED_IN.plusHours(12).minusSeconds(1);
        assertFalse(SessionTokens.isExpired(SIGNED_IN, almost.minusSeconds(5), almost));
        OffsetDateTime limit = SIGNED_IN.plusHours(12);
        assertTrue(SessionTokens.isExpired(SIGNED_IN, limit.minusSeconds(5), limit));
        assertTrue(SessionTokens.isExpired(null, limit, limit));
    }
}
