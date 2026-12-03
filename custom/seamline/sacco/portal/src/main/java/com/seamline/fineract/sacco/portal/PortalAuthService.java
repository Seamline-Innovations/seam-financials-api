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
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Member sign-in (member number + 6-digit PIN), sessions, PIN changes, and staff issuing or disabling access. PINs are
 * stored only as BCrypt hashes, session tokens only as SHA-256. Every sign-in costs one BCrypt check whether or not the
 * member number exists, and the answer never says which.
 */
@Slf4j
public class PortalAuthService {

    public static final String WRONG = "Member number or PIN is wrong.";
    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

    private final PortalAccessStore store;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();
    /** Checked against when there is no PIN to check, so an unknown member number takes as long as a known one. */
    private final String dummyHash;

    public PortalAuthService(PortalAccessStore store, TransactionTemplate transactions, Clock clock) {
        this.store = store;
        this.transactions = transactions;
        this.clock = clock;
        this.dummyHash = encoder.encode(SessionTokens.newToken(random));
    }

    public record SignedIn(String token, long clientId, boolean mustChangePin) {
    }

    private enum Result {
        OK, WRONG, LOCKED, LOCKED_NOW, REFUSED
    }

    private record Outcome(Result result, OffsetDateTime lockedUntil, boolean mustChangePin) {
    }

    public SignedIn login(String memberNo, String pin, String ip) {
        String number = normalise(memberNo);
        String given = pin == null ? "" : pin.trim();
        Optional<PortalAccessStore.Member> member = number.isEmpty() ? Optional.empty() : store.memberByNumber(number);
        Optional<PortalAccessStore.Access> access = member.flatMap(m -> store.access(m.clientId()));
        boolean usable = member.isPresent() && member.get().active() && access.isPresent() && access.get().enabled()
                && access.get().pinHash() != null;
        String hash = usable ? access.get().pinHash() : dummyHash;
        boolean matches = encoder.matches(given, hash); // always exactly one BCrypt check
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (!usable) {
            store.audit(member.map(PortalAccessStore.Member::clientId).orElse(null), member.isPresent() ? "login-refused" : "login-unknown",
                    ip, member.isPresent() ? refusal(member.get(), access.orElse(null)) : null, now);
            throw PortalException.unauthorized(WRONG);
        }
        long clientId = member.get().clientId();
        Outcome outcome = transactions.execute(s -> {
            PortalAccessStore.Access current = store.lockAccess(clientId).orElse(null);
            if (current == null || !current.enabled() || !hash.equals(current.pinHash())) {
                return new Outcome(Result.REFUSED, null, false); // changed while the PIN was being checked
            }
            if (LockoutPolicy.isLocked(current.lockedUntil(), now)) {
                return new Outcome(Result.LOCKED, current.lockedUntil(), false);
            }
            if (!matches) {
                LockoutPolicy.Failure f = LockoutPolicy.afterWrongPin(current.failedAttempts(), now);
                store.recordFailure(clientId, f);
                return new Outcome(f.locked() ? Result.LOCKED_NOW : Result.WRONG, f.lockedUntil(), false);
            }
            store.recordSignIn(clientId, now);
            return new Outcome(Result.OK, null, current.mustChangePin());
        });
        switch (outcome.result()) {
            case REFUSED -> {
                store.audit(clientId, "login-refused", ip, "access changed during sign-in", now);
                throw PortalException.unauthorized(WRONG);
            }
            case LOCKED -> {
                store.audit(clientId, "login-while-locked", ip, null, now);
                throw locked(outcome.lockedUntil());
            }
            case LOCKED_NOW -> {
                store.audit(clientId, "locked", ip, LockoutPolicy.MAX_ATTEMPTS + " wrong PINs in a row", now);
                store.deleteSessions(clientId);
                throw locked(outcome.lockedUntil());
            }
            case WRONG -> {
                store.audit(clientId, "login-failed", ip, null, now);
                throw PortalException.unauthorized(WRONG);
            }
            default -> {
                String token = SessionTokens.newToken(random);
                store.deleteExpiredSessions(now);
                store.insertSession(SessionTokens.hash(token), clientId, now);
                store.audit(clientId, "login", ip, outcome.mustChangePin() ? "one-time PIN: must set own PIN" : null, now);
                return new SignedIn(token, clientId, outcome.mustChangePin());
            }
        }
    }

    /** The session for a Bearer token, kept alive by this request; empty when the token is unknown or ended. */
    public Optional<CurrentMember.Session> authenticate(String token) {
        if (!SessionTokens.wellFormed(token)) {
            return Optional.empty();
        }
        String hash = SessionTokens.hash(token);
        Optional<PortalAccessStore.SessionRow> row = store.session(hash);
        if (row.isEmpty()) {
            return Optional.empty();
        }
        PortalAccessStore.SessionRow s = row.get();
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (SessionTokens.isExpired(s.createdAt(), s.lastSeenAt(), now) || !s.enabled()
                || s.clientStatus() != PortalAccessStore.CLIENT_ACTIVE) {
            store.deleteSession(hash);
            return Optional.empty();
        }
        store.touchSession(hash, now);
        return Optional.of(new CurrentMember.Session(s.clientId(), hash, s.mustChangePin()));
    }

    public void changePin(CurrentMember.Session session, String currentPin, String newPin, String ip) {
        long clientId = session.clientId();
        OffsetDateTime now = OffsetDateTime.now(clock);
        PortalAccessStore.Access access = store.access(clientId).filter(PortalAccessStore.Access::enabled)
                .orElseThrow(() -> PortalException.unauthorized("Sign in to continue."));
        String current = currentPin == null ? "" : currentPin.trim();
        if (access.pinHash() == null || !encoder.matches(current, access.pinHash())) {
            Outcome outcome = transactions.execute(s -> {
                PortalAccessStore.Access locked = store.lockAccess(clientId).orElseThrow();
                LockoutPolicy.Failure f = LockoutPolicy.afterWrongPin(locked.failedAttempts(), now);
                store.recordFailure(clientId, f);
                return new Outcome(f.locked() ? Result.LOCKED_NOW : Result.WRONG, f.lockedUntil(), false);
            });
            if (outcome.result() == Result.LOCKED_NOW) {
                store.audit(clientId, "locked", ip, LockoutPolicy.MAX_ATTEMPTS + " wrong PINs in a row (changing PIN)", now);
                store.deleteSessions(clientId);
                throw locked(outcome.lockedUntil());
            }
            store.audit(clientId, "pin-change-failed", ip, "current PIN wrong", now);
            throw PortalException.badRequest("Your current PIN is wrong.");
        }
        String chosen = newPin == null ? "" : newPin.trim();
        String problem = PinRules.problem(chosen, store.member(clientId).map(PortalAccessStore.Member::dateOfBirth).orElse(null));
        if (problem == null && chosen.equals(current)) {
            problem = "Choose a PIN different from the one you have now.";
        }
        if (problem != null) {
            store.audit(clientId, "pin-change-failed", ip, "new PIN breaks a rule", now);
            throw PortalException.badRequest(problem);
        }
        String hash = encoder.encode(chosen);
        transactions.executeWithoutResult(s -> {
            store.setOwnPin(clientId, hash);
            store.deleteOtherSessions(clientId, session.tokenHash());
        });
        store.audit(clientId, "pin-changed", ip, access.mustChangePin() ? "own PIN set after a one-time PIN" : null, now);
    }

    public void logout(CurrentMember.Session session, String ip) {
        store.deleteSession(session.tokenHash());
        store.audit(session.clientId(), "logout", ip, null, OffsetDateTime.now(clock));
    }

    /**
     * Staff issue a one-time PIN: enables and unlocks access, ends the member's sessions, and returns the PIN (shown
     * once, never stored in clear).
     */
    public String issuePin(PortalAccessStore.Member member, String actor) {
        String pin = PinRules.generate(random, member.dateOfBirth());
        String hash = encoder.encode(pin);
        OffsetDateTime now = OffsetDateTime.now(clock);
        transactions.executeWithoutResult(s -> {
            store.issue(member.clientId(), hash, actor, now);
            store.deleteSessions(member.clientId());
        });
        store.audit(member.clientId(), "pin-issued", null, "by " + actor, now);
        return pin;
    }

    public void disable(long clientId, String actor) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        transactions.executeWithoutResult(s -> {
            store.disable(clientId);
            store.deleteSessions(clientId);
        });
        store.audit(clientId, "disabled", null, "by " + actor, now);
    }

    /** Staff view: {enabled, status: none|pin-issued|active|locked|disabled, lastSignIn, lockedUntil}. */
    public Map<String, Object> status(long clientId) {
        Optional<PortalAccessStore.Access> access = store.access(clientId);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Map<String, Object> m = new LinkedHashMap<>();
        PortalAccessStore.Access a = access.orElse(null);
        boolean locked = a != null && LockoutPolicy.isLocked(a.lockedUntil(), now);
        String status = a == null || a.pinHash() == null ? "none"
                : !a.enabled() ? "disabled" : locked ? "locked" : a.mustChangePin() ? "pin-issued" : "active";
        m.put("enabled", a != null && a.enabled());
        m.put("status", status);
        m.put("lastSignIn", a == null || a.lastSignIn() == null ? null : a.lastSignIn().toString());
        m.put("lockedUntil", locked ? a.lockedUntil().toString() : null);
        return m;
    }

    static String normalise(String memberNo) {
        return memberNo == null ? "" : memberNo.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static PortalException locked(OffsetDateTime until) {
        String time = until.atZoneSameInstant(NAIROBI).format(CLOCK_TIME);
        return PortalException.unauthorized("Too many wrong PINs. Sign-in is locked until " + time + "; try again then.")
                .with("lockedUntil", until.toString());
    }

    private static String refusal(PortalAccessStore.Member member, PortalAccessStore.Access access) {
        if (!member.active()) {
            return "member not active";
        }
        if (access == null || access.pinHash() == null) {
            return "no portal access issued";
        }
        return "portal access disabled";
    }
}
