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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class PortalAuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");
    private static final long CLIENT = 2;
    private static final String PIN = "482916";
    private static final String HASH = new BCryptPasswordEncoder().encode(PIN);

    private PortalAccessStore store;
    private PortalAuthService auth;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        store = mock(PortalAccessStore.class);
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(i -> ((TransactionCallback<Object>) i.getArgument(0)).doInTransaction(null));
        doAnswer(i -> {
            ((Consumer<TransactionStatus>) i.getArgument(0)).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
        auth = new PortalAuthService(store, transactions, Clock.fixed(NOW, ZoneOffset.UTC));
        when(store.memberByNumber("M1001"))
                .thenReturn(Optional.of(new PortalAccessStore.Member(CLIENT, "M1001", 300, LocalDate.of(1982, 10, 20))));
    }

    private void access(int failedAttempts, OffsetDateTime lockedUntil, boolean mustChange) {
        PortalAccessStore.Access a = new PortalAccessStore.Access(CLIENT, HASH, mustChange, true, failedAttempts, lockedUntil, null,
                "teller", null);
        when(store.access(CLIENT)).thenReturn(Optional.of(a));
        when(store.lockAccess(CLIENT)).thenReturn(Optional.of(a));
    }

    @Test
    void the_right_pin_signs_in_resets_the_count_and_stores_only_the_token_hash() {
        access(3, null, true);
        PortalAuthService.SignedIn s = auth.login(" m 1001 ", PIN, "10.0.0.1");
        assertTrue(s.mustChangePin());
        assertEquals(CLIENT, s.clientId());
        verify(store).recordSignIn(eq(CLIENT), any());
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(store).insertSession(stored.capture(), eq(CLIENT), any());
        assertEquals(SessionTokens.hash(s.token()), stored.getValue());
    }

    @Test
    void a_wrong_pin_and_an_unknown_member_number_get_the_same_answer() {
        access(0, null, false);
        PortalException wrong = assertThrows(PortalException.class, () -> auth.login("M1001", "102938", null));
        PortalException unknown = assertThrows(PortalException.class, () -> auth.login("M9999", PIN, null));
        assertEquals(401, wrong.getStatus());
        assertEquals(wrong.body(), unknown.body());
        assertEquals(PortalAuthService.WRONG, unknown.getMessage());
        verify(store).recordFailure(eq(CLIENT), eq(new LockoutPolicy.Failure(1, null)));
        verify(store).audit(isNull(), eq("login-unknown"), any(), any(), any());
    }

    @Test
    void the_fifth_wrong_pin_locks_and_says_until_when() {
        access(4, null, false);
        PortalException e = assertThrows(PortalException.class, () -> auth.login("M1001", "102938", null));
        assertEquals(401, e.getStatus());
        assertTrue(e.getMessage().contains("locked until 09:15"), e.getMessage()); // Nairobi time
        OffsetDateTime until = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).plusMinutes(15);
        verify(store).recordFailure(CLIENT, new LockoutPolicy.Failure(0, until));
        verify(store).deleteSessions(CLIENT);
        assertEquals(until.toString(), e.body().get("lockedUntil"));
    }

    @Test
    void while_locked_even_the_right_pin_is_refused() {
        access(0, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).plusMinutes(5), false);
        PortalException e = assertThrows(PortalException.class, () -> auth.login("M1001", PIN, null));
        assertEquals(401, e.getStatus());
        assertTrue(e.getMessage().startsWith("Too many wrong PINs."));
        verify(store, never()).recordSignIn(anyLong(), any());
        verify(store, never()).insertSession(anyString(), anyLong(), any());
    }

    @Test
    void after_the_lock_ends_the_right_pin_signs_in() {
        access(0, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusSeconds(1), false);
        assertFalse(auth.login("M1001", PIN, null).mustChangePin());
    }

    @Test
    void disabled_access_and_inactive_members_are_refused_like_a_wrong_pin() {
        when(store.access(CLIENT)).thenReturn(Optional.of(new PortalAccessStore.Access(CLIENT, HASH, false, false, 0, null, null, null, null)));
        assertEquals(PortalAuthService.WRONG, assertThrows(PortalException.class, () -> auth.login("M1001", PIN, null)).getMessage());
        access(0, null, false);
        when(store.memberByNumber("M1001")).thenReturn(Optional.of(new PortalAccessStore.Member(CLIENT, "M1001", 600, null)));
        assertEquals(PortalAuthService.WRONG, assertThrows(PortalException.class, () -> auth.login("M1001", PIN, null)).getMessage());
        verify(store, never()).insertSession(anyString(), anyLong(), any());
    }

    @Test
    void a_new_pin_must_keep_the_rules_and_differ_from_the_current_one() {
        access(0, null, true);
        when(store.member(CLIENT)).thenReturn(Optional.of(new PortalAccessStore.Member(CLIENT, "M1001", 300, LocalDate.of(1982, 10, 20))));
        CurrentMember.Session session = new CurrentMember.Session(CLIENT, "h", true);
        assertEquals("Your PIN cannot be your date of birth.",
                assertThrows(PortalException.class, () -> auth.changePin(session, PIN, "201082", null)).getMessage());
        assertEquals(400, assertThrows(PortalException.class, () -> auth.changePin(session, PIN, PIN, null)).getStatus());
        assertEquals("Your current PIN is wrong.",
                assertThrows(PortalException.class, () -> auth.changePin(session, "102938", "135790", null)).getMessage());
        auth.changePin(session, PIN, "135790", null);
        verify(store).setOwnPin(eq(CLIENT), any());
        verify(store).deleteOtherSessions(CLIENT, "h");
    }
}
