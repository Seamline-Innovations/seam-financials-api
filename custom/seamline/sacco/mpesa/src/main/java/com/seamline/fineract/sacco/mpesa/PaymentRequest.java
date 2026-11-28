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
import java.time.OffsetDateTime;
import lombok.Data;

/** A payment prompt (STK push) a staff member sent to a member's phone (seam_mpesa_payment_request). */
@Data
public class PaymentRequest {

    public static final String SENDING = "SENDING";
    public static final String WAITING = "WAITING";
    public static final String PAID = "PAID";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";

    private Long id;
    private long clientId;
    private String memberNumber;
    private String memberName;
    /** Where the money goes, as a paybill account number (M1001, M1001-D, M1001-S, or a Fineract account number). */
    private String reference;
    private String targetLabel;
    private BigDecimal amount;
    private String phone;
    private String status;
    private boolean simulated;
    private String simulatedOutcome;
    private String merchantRequestId;
    private String checkoutRequestId;
    private String resultCode;
    private String resultDescription;
    private String receipt;
    private BigDecimal paidAmount;
    private OffsetDateTime paidAt;
    private Long paymentId;
    private String requestedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime answeredAt;
    private OffsetDateTime lastQueriedAt;
}
