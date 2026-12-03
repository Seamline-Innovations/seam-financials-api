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

/** What a paybill account number asks for (conventions.md, M-Pesa). */
public enum TargetKind {
    /** M1001: overdue loan instalments first (oldest loan first), the rest to BOSA deposits. */
    MEMBER_DEFAULT,
    /** M1001-D: BOSA deposits. */
    DEPOSITS,
    /** M1001-S: FOSA savings. */
    SAVINGS,
    /** M1001-SH: share capital (whole shares; any part of a share goes to BOSA deposits). */
    SHARES,
    /** M1001-L: the member's oldest active loan. */
    OLDEST_LOAN,
    /** A Fineract loan or savings account number. */
    ACCOUNT_NUMBER,
    /** Anything else: M-Pesa suspense until a person allocates it. */
    UNKNOWN
}
