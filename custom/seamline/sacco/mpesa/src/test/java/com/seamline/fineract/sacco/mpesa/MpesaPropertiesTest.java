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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MpesaPropertiesTest {

    @Test
    void simulator_needs_nothing_and_production_is_refused() {
        MpesaProperties p = new MpesaProperties();
        assertTrue(p.problems().isEmpty());
        p.setMode(MpesaMode.PRODUCTION);
        assertFalse(p.problems().isEmpty());
    }

    @Test
    void sandbox_refuses_to_start_without_credentials_and_builds_callback_urls_without_mpesa() {
        MpesaProperties p = new MpesaProperties();
        p.setMode(MpesaMode.SANDBOX);
        assertEquals(6, p.problems().size());
        p.setConsumerKey("k");
        p.setConsumerSecret("s");
        p.setShortCode("174379");
        p.setPasskey("pk");
        p.setCallbackToken("abcdefghijklmnopqrstuvwxyz");
        p.setCallbackBaseUrl("https://financials-demo.seamlineinnovations.com");
        assertTrue(p.problems().isEmpty());
        assertEquals(
                "https://financials-demo.seamlineinnovations.com/fineract-provider/api/v1/seam/pay/c2b/abcdefghijklmnopqrstuvwxyz/confirmation",
                p.c2bConfirmationUrl());
        assertFalse(p.stkCallbackUrl().toLowerCase(java.util.Locale.ROOT).contains("mpesa"));
        assertEquals("174379", p.effectiveC2bShortCode());
    }

    @Test
    void stk_password_and_east_africa_timestamp() {
        var body = DarajaClient.stkBody("174379", "pk", "20261128120000");
        assertEquals(
                java.util.Base64.getEncoder().encodeToString("174379pk20261128120000".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                body.get("Password"));
        DarajaClient c = new DarajaClient(new MpesaProperties(),
                java.time.Clock.fixed(java.time.Instant.parse("2026-11-28T21:30:00Z"), java.time.ZoneOffset.UTC));
        assertEquals("20261129003000", c.timestamp());
    }

    @Test
    void simulated_receipts_are_ten_characters_starting_sim() {
        String r = PaymentPrompts.newSimulatedReceipt();
        assertEquals(10, r.length());
        assertTrue(r.startsWith("SIM"));
    }
}
