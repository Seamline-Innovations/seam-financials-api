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
package com.seamline.fineract.sacco.sasra.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The prudential rules as numbers. Every value is cited in custom/seamline/docs/sasra-returns.md (Sacco Societies
 * (Deposit-Taking Sacco Business) Regulations, 2010, Legal Notice 95 of 2010); change it there first.
 */
public final class SasraRules {

    /** Reg. 9(a): core capital of not less than ten million shillings. */
    public static final BigDecimal MINIMUM_CORE_CAPITAL = new BigDecimal("10000000");
    /** Reg. 9(b): core capital of not less than ten percent of total assets. */
    public static final BigDecimal CORE_CAPITAL_TO_TOTAL_ASSETS = new BigDecimal("0.10");
    /** Reg. 9(c): institutional capital of not less than eight percent of total assets. */
    public static final BigDecimal INSTITUTIONAL_CAPITAL_TO_TOTAL_ASSETS = new BigDecimal("0.08");
    /** Reg. 9(d): core capital of not less than eight percent of total deposits. */
    public static final BigDecimal CORE_CAPITAL_TO_TOTAL_DEPOSITS = new BigDecimal("0.08");
    /** Reg. 13(2): fifteen per cent of savings deposits and short term liabilities in liquid assets. */
    public static final BigDecimal LIQUIDITY = new BigDecimal("0.15");
    /** Form 1 line 1.1.4: 50% of the current year's surplus to date (a deficit counts in full). */
    public static final BigDecimal CURRENT_YEAR_SURPLUS_SHARE = new BigDecimal("0.50");

    private static final int RATIO_SCALE = 10;

    private SasraRules() {}

    /** Class by days the oldest unpaid instalment is past due (0 = up to date). */
    public static LoanClass byDays(int daysInArrears) {
        if (daysInArrears <= 0) {
            return LoanClass.PERFORMING;
        }
        if (daysInArrears <= 30) {
            return LoanClass.WATCH;
        }
        if (daysInArrears <= 180) {
            return LoanClass.SUBSTANDARD;
        }
        if (daysInArrears <= 360) {
            return LoanClass.DOUBTFUL;
        }
        return LoanClass.LOSS;
    }

    /** Class by the number of instalments past due and not fully paid. */
    public static LoanClass byInstalments(int instalmentsInArrears) {
        if (instalmentsInArrears <= 0) {
            return LoanClass.PERFORMING;
        }
        if (instalmentsInArrears == 1) {
            return LoanClass.WATCH;
        }
        if (instalmentsInArrears <= 6) {
            return LoanClass.SUBSTANDARD;
        }
        if (instalmentsInArrears <= 12) {
            return LoanClass.DOUBTFUL;
        }
        return LoanClass.LOSS;
    }

    /** Reg. 41(3) gives each class by days unpaid "or" instalments outstanding: the worse of the two applies. */
    public static LoanClass classify(int daysInArrears, int instalmentsInArrears) {
        LoanClass byDays = byDays(daysInArrears);
        LoanClass byInstalments = byInstalments(instalmentsInArrears);
        return byDays.compareTo(byInstalments) >= 0 ? byDays : byInstalments;
    }

    /** Required provision: outstanding principal × the class rate (reg. 44(1)), rounded HALF_UP to cents. */
    public static BigDecimal requiredProvision(BigDecimal outstandingPrincipal, LoanClass loanClass) {
        return money(outstandingPrincipal.multiply(loanClass.getProvisionRate()));
    }

    public static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * numerator / denominator, truncated (never rounded up) to 10 places so a ratio is never shown as meeting a minimum
     * it misses; null when the denominator is not positive (the ratio cannot be computed).
     */
    public static BigDecimal ratio(BigDecimal numerator, BigDecimal denominator) {
        return denominator.signum() > 0 ? numerator.divide(denominator, RATIO_SCALE, RoundingMode.DOWN) : null;
    }

    /** A ratio complies when it can be computed and is at least the minimum. */
    public static boolean complies(BigDecimal ratio, BigDecimal minimum) {
        return ratio != null && ratio.compareTo(minimum) >= 0;
    }

    /** Form 1 line 1.1.4: half of a current-year surplus, all of a deficit. */
    public static BigDecimal currentYearSurplusForCoreCapital(BigDecimal currentYearSurplus) {
        return currentYearSurplus.signum() > 0 ? money(currentYearSurplus.multiply(CURRENT_YEAR_SURPLUS_SHARE)) : currentYearSurplus;
    }
}
