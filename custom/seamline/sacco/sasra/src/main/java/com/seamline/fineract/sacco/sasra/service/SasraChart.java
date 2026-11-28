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
package com.seamline.fineract.sacco.sasra.service;

import java.util.List;

/**
 * Where each return line comes from in the chart of accounts (custom/seamline/docs/conventions.md; GL codes are the
 * stable keys). One place, so an auditor can trace every figure and a change to the chart is a change here.
 */
public final class SasraChart {

    public static final String CASH_IN_HAND = "1100";
    public static final String CASH_AT_BANK = "1110";
    public static final String MPESA_CLEARING = "1120";
    public static final String CHECKOFF_RECEIVABLE = "1130";
    public static final String GOVERNMENT_SECURITIES = "1200";
    public static final String FIXED_DEPOSITS_WITH_BANKS = "1210";
    public static final String LOANS_DEVELOPMENT = "1300";
    public static final String LOANS_EMERGENCY = "1310";
    public static final String LOANS_SCHOOL_FEES = "1320";
    public static final String LOAN_LOSS_PROVISION = "1390";
    public static final String INVESTMENT_IN_OTHER_INSTITUTIONS = "1400";
    public static final String PROPERTY_AND_EQUIPMENT = "1500";
    public static final String ACCUMULATED_DEPRECIATION = "1510";

    public static final String BOSA_DEPOSITS = "2100";
    public static final String FOSA_SAVINGS = "2110";
    public static final String INTEREST_PAYABLE_ON_DEPOSITS = "2150";
    public static final String MPESA_SUSPENSE = "2200";
    public static final String CHECKOFF_SUSPENSE = "2210";
    public static final String EXTERNAL_BORROWINGS = "2300";
    public static final String ACCOUNTS_PAYABLE = "2400";
    public static final String DIVIDENDS_PAYABLE = "2500";
    /** Fineract's inter-account transfer and share application suspense; normally nil. */
    public static final String TRANSFER_SUSPENSE = "2900";

    public static final String SHARE_CAPITAL = "3100";
    public static final String STATUTORY_RESERVE = "3200";
    public static final String GENERAL_RESERVE = "3210";
    public static final String RETAINED_EARNINGS = "3300";
    public static final String REVALUATION_RESERVE = "3400";

    /**
     * Liability accounts the returns place on a line; any other liability carrying a balance is reported by a check.
     */
    public static final List<String> MAPPED_LIABILITIES = List.of(BOSA_DEPOSITS, FOSA_SAVINGS, INTEREST_PAYABLE_ON_DEPOSITS, MPESA_SUSPENSE,
            CHECKOFF_SUSPENSE, EXTERNAL_BORROWINGS, ACCOUNTS_PAYABLE, DIVIDENDS_PAYABLE, TRANSFER_SUSPENSE);

    /** Every GL code the returns rely on; a missing one is reported, never silently treated as zero. */
    public static final List<String> EXPECTED = List.of("1100", "1110", "1120", "1130", "1200", "1210", "1300", "1310", "1320", "1390",
            "1400", "1500", "1510", "1600", "2100", "2110", "2150", "2200", "2210", "2300", "2400", "2500", "3100", "3200", "3210", "3300",
            "3400");

    private SasraChart() {}
}
