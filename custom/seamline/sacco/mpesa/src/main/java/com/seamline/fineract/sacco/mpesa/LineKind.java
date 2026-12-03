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

/** The Fineract transaction a posting line becomes. */
public enum LineKind {
    LOAN_REPAYMENT, SAVINGS_DEPOSIT,
    /**
     * Share capital: Fineract's apply-additional-shares then approve (whole shares at the product's unit price), and a
     * journal moving the debit from the share product's fund source GL to M-Pesa clearing.
     */
    SHARE_PURCHASE,
    /** Journal: Dr M-Pesa clearing (1120), Cr M-Pesa suspense (2200). */
    SUSPENSE_IN,
    /** Journal: Dr M-Pesa suspense (2200), Cr M-Pesa clearing (1120), when the receipt is allocated. */
    SUSPENSE_OUT
}
