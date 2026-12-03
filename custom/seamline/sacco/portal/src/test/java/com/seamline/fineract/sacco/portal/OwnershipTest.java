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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.seamline.fineract.sacco.mpesa.MpesaStore;
import com.seamline.fineract.sacco.mpesa.PaymentRequest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OwnershipTest {

    private static final long ME = 2;
    private static final long SOMEONE_ELSE = 7;

    @Test
    void the_members_own_record_passes() {
        assertDoesNotThrow(() -> Ownership.require(Optional.of(ME), ME));
    }

    @Test
    void another_members_record_and_a_missing_one_look_the_same() {
        PortalException other = assertThrows(PortalException.class, () -> Ownership.require(Optional.of(SOMEONE_ELSE), ME));
        PortalException missing = assertThrows(PortalException.class, () -> Ownership.require(Optional.empty(), ME));
        assertEquals(404, other.getStatus());
        assertEquals(404, missing.getStatus());
        assertEquals(missing.body(), other.body());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "abc", "-1", "1.5", "12345678901234567890", "1;DROP" })
    void path_ids_that_are_not_ids_are_not_found(String text) {
        assertEquals(404, assertThrows(PortalException.class, () -> Ownership.id(text)).getStatus());
    }

    @Test
    void a_payment_prompt_is_answered_only_to_the_member_who_started_it() {
        PortalAccessStore store = mock(PortalAccessStore.class);
        MpesaStore mpesa = mock(MpesaStore.class);
        PortalPayments payments = new PortalPayments(null, null, mpesa, null, store, null);
        PaymentRequest prompt = new PaymentRequest();
        prompt.setId(40L);
        prompt.setClientId(SOMEONE_ELSE);
        prompt.setStatus(PaymentRequest.PAID);
        prompt.setReceipt("SIMAB12CD3");
        prompt.setAmount(java.math.BigDecimal.TEN);
        when(store.paymentOwner(40L)).thenReturn(Optional.of(SOMEONE_ELSE));
        when(store.paymentOwner(41L)).thenReturn(Optional.empty());
        when(mpesa.findRequest(40L)).thenReturn(Optional.of(prompt));

        assertEquals(404, assertThrows(PortalException.class, () -> payments.status(ME, 40L)).getStatus());
        assertEquals(404, assertThrows(PortalException.class, () -> payments.status(ME, 41L)).getStatus());
        verify(mpesa, never()).findRequest(41L);
        assertEquals("paid", payments.status(SOMEONE_ELSE, 40L).get("status"));
        assertEquals("SIMAB12CD3", payments.status(SOMEONE_ELSE, 40L).get("receipt"));
    }

    @Test
    void prompt_statuses_map_to_the_portals_four() {
        assertEquals("pending", PortalPayments.status(PaymentRequest.SENDING));
        assertEquals("pending", PortalPayments.status(PaymentRequest.WAITING));
        assertEquals("paid", PortalPayments.status(PaymentRequest.PAID));
        assertEquals("cancelled", PortalPayments.status(PaymentRequest.CANCELLED));
        assertEquals("failed", PortalPayments.status(PaymentRequest.FAILED));
        assertEquals("failed", PortalPayments.status(PaymentRequest.EXPIRED));
    }
}
