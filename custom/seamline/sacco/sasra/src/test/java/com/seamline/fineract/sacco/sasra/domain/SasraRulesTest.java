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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SasraRulesTest {

    @ParameterizedTest
    @CsvSource({ "0, PERFORMING", "1, WATCH", "30, WATCH", "31, SUBSTANDARD", "180, SUBSTANDARD", "181, DOUBTFUL", "360, DOUBTFUL",
            "361, LOSS", "2000, LOSS" })
    void classifiesByDaysAtEveryBoundary(int days, LoanClass expected) {
        assertEquals(expected, SasraRules.byDays(days));
    }

    @ParameterizedTest
    @CsvSource({ "0, PERFORMING", "1, WATCH", "2, SUBSTANDARD", "6, SUBSTANDARD", "7, DOUBTFUL", "12, DOUBTFUL", "13, LOSS" })
    void classifiesByInstalmentsOutstanding(int instalments, LoanClass expected) {
        assertEquals(expected, SasraRules.byInstalments(instalments));
    }

    @Test
    void theWorseOfDaysAndInstalmentsApplies() {
        // 29 days but two instalments outstanding (a short month): substandard by instalments.
        assertEquals(LoanClass.SUBSTANDARD, SasraRules.classify(29, 2));
        // 200 days with one instalment outstanding (a bullet loan): doubtful by days.
        assertEquals(LoanClass.DOUBTFUL, SasraRules.classify(200, 1));
        assertEquals(LoanClass.PERFORMING, SasraRules.classify(0, 0));
    }

    @ParameterizedTest
    @CsvSource({ "PERFORMING, 0.01", "WATCH, 0.05", "SUBSTANDARD, 0.25", "DOUBTFUL, 0.50", "LOSS, 1.00" })
    void provisionRatesAreRegulation44(LoanClass c, BigDecimal rate) {
        assertEquals(0, rate.compareTo(c.getProvisionRate()));
    }

    @Test
    void requiredProvisionIsPrincipalTimesRateRoundedHalfUp() {
        assertEquals(new BigDecimal("1000.00"), SasraRules.requiredProvision(new BigDecimal("100000"), LoanClass.PERFORMING));
        assertEquals(new BigDecimal("6172.84"), SasraRules.requiredProvision(new BigDecimal("24691.35"), LoanClass.SUBSTANDARD));
        // 0.05 x 10.10 = 0.505 rounds half up to 0.51
        assertEquals(new BigDecimal("0.51"), SasraRules.requiredProvision(new BigDecimal("10.10"), LoanClass.WATCH));
        assertEquals(new BigDecimal("55555.55"), SasraRules.requiredProvision(new BigDecimal("55555.55"), LoanClass.LOSS));
    }

    @Test
    void ratioIsNeverRoundedUpToMeetAMinimum() {
        BigDecimal justBelow = SasraRules.ratio(new BigDecimal("99999999999"), new BigDecimal("1000000000000"));
        assertFalse(SasraRules.complies(justBelow, new BigDecimal("0.10")));
        assertTrue(SasraRules.complies(SasraRules.ratio(new BigDecimal("10"), new BigDecimal("100")), new BigDecimal("0.10")));
        assertNull(SasraRules.ratio(BigDecimal.ONE, BigDecimal.ZERO));
        assertFalse(SasraRules.complies(null, BigDecimal.ZERO));
    }

    @Test
    void currentYearSurplusCountsHalfButADeficitInFull() {
        assertEquals(new BigDecimal("500.00"), SasraRules.currentYearSurplusForCoreCapital(new BigDecimal("1000")));
        assertEquals(new BigDecimal("-1000"), SasraRules.currentYearSurplusForCoreCapital(new BigDecimal("-1000")));
    }

    @ParameterizedTest
    @CsvSource({ "0, BELOW_50K", "49999.99, BELOW_50K", "50000, TO_100K", "100000, TO_100K", "100000.01, TO_300K", "300000, TO_300K",
            "1000000, TO_1M", "1000000.01, OVER_1M" })
    void depositBands(BigDecimal balance, DepositBand expected) {
        assertEquals(expected, DepositBand.of(balance));
    }
}
