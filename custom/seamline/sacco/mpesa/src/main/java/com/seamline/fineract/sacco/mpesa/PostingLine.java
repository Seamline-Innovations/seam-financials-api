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

/** One Fineract transaction a payment became (seam_mpesa_posting_line). */
@Data
public class PostingLine {

    private Long id;
    private Long paymentId;
    private int seq;
    private LineKind kind;
    private Long accountId;
    private String accountNo;
    private String label;
    private BigDecimal amount;
    /** PENDING or POSTED. */
    private String status;
    private String fineractTransactionId;
    private OffsetDateTime postedAt;
    private String postedBy;
}
