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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Portal sessions: an opaque random token (32 bytes, URL-safe base64) the member's phone sends as a Bearer token. Only
 * its SHA-256 is stored. A session ends 10 minutes after its last request and at most 12 hours after sign-in.
 */
public final class SessionTokens {

    public static final Duration IDLE = Duration.ofMinutes(10);
    public static final Duration MAXIMUM = Duration.ofHours(12);
    /** 32 bytes in URL-safe base64 without padding are 43 characters. */
    private static final Pattern SHAPE = Pattern.compile("^[A-Za-z0-9_-]{43}$");

    private SessionTokens() {}

    public static String newToken(SecureRandom random) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Lower-case hex SHA-256 of the token, as stored in seam_portal_session.token_hash. */
    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** Whether the text can be a token at all (checked before any database work). */
    public static boolean wellFormed(String token) {
        return token != null && SHAPE.matcher(token).matches();
    }

    public static boolean isExpired(OffsetDateTime createdAt, OffsetDateTime lastSeenAt, OffsetDateTime now) {
        return createdAt == null || lastSeenAt == null || !lastSeenAt.plus(IDLE).isAfter(now) || !createdAt.plus(MAXIMUM).isAfter(now);
    }
}
