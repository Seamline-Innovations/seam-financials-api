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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/**
 * One M-Pesa receipt (seam_mpesa_payment; the receipt is unique, so it is stored, and posted, at most once). Status:
 * RECEIVED (stored, not posted), POSTED (every line is in Fineract), IN_SUSPENSE (unmatched, waiting for a person to
 * allocate it), FAILED (nothing of the failed attempt was kept; retrying posts it whole).
 */
@Data
public class MpesaPayment {

    public static final String RECEIVED = "RECEIVED";
    public static final String POSTED = "POSTED";
    public static final String IN_SUSPENSE = "IN_SUSPENSE";
    public static final String FAILED = "FAILED";

    private Long id;
    private String receipt;
    /** PAYBILL or STK_PUSH. */
    private String source;
    private boolean simulated;
    private BigDecimal amount;
    private OffsetDateTime paidAt;
    /** The Nairobi date of the payment: the Fineract transaction date. */
    private LocalDate paidOn;
    private String accountReference;
    private String phone;
    private String payerName;
    private String shortCode;
    private String status;
    private boolean planned;
    private Long clientId;
    private String memberNumber;
    private String memberName;
    private String note;
    private String lastError;
    private int attempts;
    private OffsetDateTime nextAttemptAt;
    private OffsetDateTime receivedAt;
    private OffsetDateTime postedAt;
    private Long paymentRequestId;
    private String allocatedReference;
    private String allocatedBy;
    private OffsetDateTime allocatedAt;
    private List<PostingLine> lines = new ArrayList<>();

    /** In suspense, or failed (a failed attempt keeps nothing in Fineract, so a person may send it elsewhere). */
    public boolean isAllocatable() {
        return IN_SUSPENSE.equals(status) || FAILED.equals(status);
    }
}
