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
package com.seamline.fineract.sacco.sasra.data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Everything the returns are computed from, read from the tenant database for one date.
 *
 * @param asAt
 *            the return date
 * @param gl
 *            each detail GL account's balance at the end of the as-at date, by GL code
 * @param priorYearsSurplus
 *            income less expenses posted before 1 January of the as-at year (not yet closed to retained earnings in the
 *            ledger)
 * @param currentYearSurplus
 *            income less expenses posted from 1 January of the as-at year to the as-at date
 * @param loans
 *            every loan with principal outstanding at the end of the as-at date
 * @param deposits
 *            every savings or deposit account open at the end of the as-at date
 */
public record SasraInputs(LocalDate asAt, Map<String, GlBalance> gl, BigDecimal priorYearsSurplus, BigDecimal currentYearSurplus,
        List<LoanPosition> loans, List<DepositPosition> deposits) {

    /** Fineract's GL account classification (acc_gl_account.classification_enum). */
    public static final int ASSET = 1;
    public static final int LIABILITY = 2;
    public static final int EQUITY = 3;
    public static final int INCOME = 4;
    public static final int EXPENSE = 5;

    /**
     * A GL account's balance in its natural sign: debit balance positive for assets and expenses, credit balance
     * positive for liabilities, equity and income. A contra asset (loan loss provision, accumulated depreciation) is
     * therefore negative.
     */
    public record GlBalance(String code, String name, int type, BigDecimal balance) {
    }

    /** One loan at the end of the as-at date. */
    public record LoanPosition(long loanId, String accountNo, Long clientId, String memberNumber, String memberName,
            String productShortName, String productName, LocalDate disbursedOn, BigDecimal outstandingPrincipal, int daysInArrears,
            int instalmentsInArrears, LocalDate oldestUnpaidDueDate, boolean rescheduled) {
    }

    /**
     * One member savings or deposit account at the end of the as-at date. depositType is Fineract's (100 savings, 200
     * fixed, 300 recurring).
     */
    public record DepositPosition(long accountId, String accountNo, Long clientId, String productShortName, String productName,
            int depositType, BigDecimal balance) {
    }
}
