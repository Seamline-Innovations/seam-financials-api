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

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seam.mpesa.*}, bound from the environment (e.g. SEAM_MPESA_MODE, SEAM_MPESA_CONSUMER_KEY). Secrets (consumer
 * key and secret, passkey, callback token) never live in a file in the repository. Simulator needs none of them;
 * Sandbox refuses to start without them.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "seam.mpesa")
public class MpesaProperties {

    private MpesaMode mode = MpesaMode.SIMULATOR;
    private String darajaBaseUrl = "https://sandbox.safaricom.co.ke/";
    private String consumerKey = "";
    private String consumerSecret = "";
    /** Lipa na M-Pesa Online short code for payment prompts (sandbox 174379). */
    private String shortCode = "";
    private String passkey = "";
    /** The paybill members pay into (C2B; the sandbox gives a 600xxx code). Defaults to the prompt short code. */
    private String c2bShortCode = "";
    /** The public https address Safaricom calls back; the callback paths are added to it. */
    private String callbackBaseUrl = "";
    /**
     * The secret path segment in every callback address (Safaricom does not sign callbacks). At least 24 characters.
     */
    private String callbackToken = "";
    /** When true the validation callback refuses payments whose account number matches no member or account. */
    private boolean rejectUnknownAccounts;
    /** Unmatched receipts are journalled into M-Pesa suspense (Dr 1120, Cr 2200) and out again when allocated. */
    private boolean suspenseJournal = true;
    private long suspenseOfficeId = 1L;
    private String currency = "KES";
    private String paymentTypeName = "M-Pesa";
    private String clearingGlCode = "1120";
    private String suspenseGlCode = "2200";
    /** The tenant the background worker serves (callbacks carry their own tenant header). */
    private String tenant = "default";
    private boolean workerEnabled = true;
    private int simulatorAnswerSeconds = 4;
    private int stkQueryAfterSeconds = 45;
    private int stkExpireSeconds = 180;

    public String effectiveC2bShortCode() {
        return c2bShortCode == null || c2bShortCode.isBlank() ? shortCode : c2bShortCode;
    }

    public String stkCallbackUrl() {
        return base() + "fineract-provider/api/v1/seam/pay/stk/" + callbackToken + "/callback";
    }

    public String c2bValidationUrl() {
        return base() + "fineract-provider/api/v1/seam/pay/c2b/" + callbackToken + "/validation";
    }

    public String c2bConfirmationUrl() {
        return base() + "fineract-provider/api/v1/seam/pay/c2b/" + callbackToken + "/confirmation";
    }

    private String base() {
        return callbackBaseUrl.endsWith("/") ? callbackBaseUrl : callbackBaseUrl + "/";
    }

    /** Why the module must not start in this configuration; empty when it may. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (mode == MpesaMode.PRODUCTION) {
            problems.add("seam.mpesa.mode PRODUCTION is not enabled in this phase: use SIMULATOR or SANDBOX.");
            return problems;
        }
        if (mode != MpesaMode.SANDBOX) {
            return problems;
        }
        require(problems, "consumer-key", consumerKey);
        require(problems, "consumer-secret", consumerSecret);
        require(problems, "short-code", shortCode);
        require(problems, "passkey", passkey);
        if (callbackToken == null || callbackToken.length() < 24 || callbackToken.contains("/")) {
            problems.add("seam.mpesa.callback-token must be a secret of at least 24 characters with no '/' in SANDBOX mode.");
        }
        URI uri = parse(callbackBaseUrl);
        if (uri == null || !"https".equals(uri.getScheme()) || uri.getHost() == null || "localhost".equals(uri.getHost())) {
            problems.add("seam.mpesa.callback-base-url must be the public https address in SANDBOX mode (Daraja cannot call localhost).");
        } else if (callbackBaseUrl.toLowerCase(Locale.ROOT).contains("mpesa")) {
            problems.add("seam.mpesa.callback-base-url must not contain the word \"mpesa\": Daraja rejects such addresses.");
        }
        return problems;
    }

    private static void require(List<String> problems, String key, String value) {
        if (value == null || value.isBlank()) {
            problems.add("seam.mpesa." + key + " is required in SANDBOX mode.");
        }
    }

    private static URI parse(String text) {
        try {
            return text == null || text.isBlank() ? null : URI.create(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
