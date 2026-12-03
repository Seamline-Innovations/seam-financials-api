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

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Five wrong PINs in a row lock the member's access for 15 minutes; a right PIN resets the count (conventions.md). The
 * count starts again after a lock, so the member has five more tries once it ends.
 */
public final class LockoutPolicy {

    public static final int MAX_ATTEMPTS = 5;
    public static final Duration LOCK = Duration.ofMinutes(15);

    private LockoutPolicy() {}

    public static boolean isLocked(OffsetDateTime lockedUntil, OffsetDateTime now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    /** The access after one more wrong PIN. */
    public static Failure afterWrongPin(int previousAttempts, OffsetDateTime now) {
        int attempts = Math.max(0, previousAttempts) + 1;
        if (attempts >= MAX_ATTEMPTS) {
            return new Failure(0, now.plus(LOCK));
        }
        return new Failure(attempts, null);
    }

    /** {@code attempts} to store and, when this failure locked the access, until when. */
    public record Failure(int attempts, OffsetDateTime lockedUntil) {

        public boolean locked() {
            return lockedUntil != null;
        }
    }
}
