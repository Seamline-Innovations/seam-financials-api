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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** The deployment's environment variables (Spring's canonical form, dashes removed) bind to seam.mpesa.*. */
class MpesaPropertiesBindingTest {

    private static MpesaProperties bind(Map<String, Object> env) {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
        return new Binder(ConfigurationPropertySources.from(sources)).bind("seam.mpesa", MpesaProperties.class)
                .orElseGet(MpesaProperties::new);
    }

    @Test
    void kubernetes_secret_variables_bind_and_mode_is_case_insensitive() {
        MpesaProperties p = bind(Map.of("SEAM_MPESA_MODE", "Sandbox", "SEAM_MPESA_DARAJABASEURL", "https://sandbox.safaricom.co.ke/",
                "SEAM_MPESA_CONSUMERKEY", "key", "SEAM_MPESA_CONSUMERSECRET", "secret", "SEAM_MPESA_SHORTCODE", "174379",
                "SEAM_MPESA_PASSKEY", "pk", "SEAM_MPESA_C2BSHORTCODE", "600999", "SEAM_MPESA_CALLBACKBASEURL",
                "https://financials-demo.seamlineinnovations.com", "SEAM_MPESA_CALLBACKTOKEN", "abcdefghijklmnopqrstuvwxyz0123"));
        assertEquals(MpesaMode.SANDBOX, p.getMode());
        assertEquals("key", p.getConsumerKey());
        assertEquals("secret", p.getConsumerSecret());
        assertEquals("174379", p.getShortCode());
        assertEquals("pk", p.getPasskey());
        assertEquals("600999", p.getC2bShortCode());
        assertEquals("https://financials-demo.seamlineinnovations.com", p.getCallbackBaseUrl());
        assertEquals("abcdefghijklmnopqrstuvwxyz0123", p.getCallbackToken());
        assertEquals(List.of(), p.problems());
        assertEquals(MpesaMode.SANDBOX, bind(Map.of("SEAM_MPESA_MODE", "sandbox")).getMode());
    }

    @Test
    void nothing_set_means_simulator() {
        MpesaProperties p = bind(Map.of());
        assertEquals(MpesaMode.SIMULATOR, p.getMode());
        assertTrue(p.problems().isEmpty());
    }
}
