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
package com.seamline.fineract.sacco.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class LoanLimitsTest {

    private static final BigDecimal DEVL_MAX = bd("5000000");

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, bd(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
        assertEquals(2, actual.scale());
    }

    @Test
    void development_loan_is_three_times_deposits_less_what_is_owed_on_it() {
        assertMoney("300000", LoanLimits.maximum("DEVL", DEVL_MAX, bd("100000"), BigDecimal.ZERO));
        assertMoney("180000", LoanLimits.maximum("DEVL", DEVL_MAX, bd("100000"), bd("120000")));
        assertMoney("149998.50", LoanLimits.maximum("devl", DEVL_MAX, bd("50000"), bd("0.50").add(bd("1"))));
        assertMoney("300000", LoanLimits.maximum("DEVL", DEVL_MAX, bd("100000"), null));
    }

    @Test
    void development_loan_never_goes_below_zero_or_above_the_product_maximum() {
        assertMoney("0", LoanLimits.maximum("DEVL", DEVL_MAX, bd("100000"), bd("450000")));
        assertMoney("0", LoanLimits.maximum("DEVL", DEVL_MAX, null, null));
        assertMoney("5000000", LoanLimits.maximum("DEVL", DEVL_MAX, bd("4000000"), BigDecimal.ZERO));
        assertMoney("900000", LoanLimits.maximum("DEVL", null, bd("300000"), BigDecimal.ZERO));
    }

    @Test
    void other_loans_are_up_to_the_product_maximum() {
        assertMoney("300000", LoanLimits.maximum("EMRL", bd("300000"), bd("1000"), bd("999999")));
        assertMoney("500000", LoanLimits.maximum("SCHL", bd("500000"), BigDecimal.ZERO, BigDecimal.ZERO));
    }

    @Test
    void development_loans_need_two_guarantors_others_none() {
        assertEquals(2, LoanLimits.minimumGuarantors("DEVL"));
        assertEquals(2, LoanLimits.minimumGuarantors(" devl "));
        assertEquals(0, LoanLimits.minimumGuarantors("EMRL"));
        assertEquals(0, LoanLimits.minimumGuarantors(null));
    }

    @Test
    void guarantees_share_the_loan_and_add_up_to_it() {
        assertEquals(List.of(bd("50000.00"), bd("50000.00")), LoanRequestService.split(bd("100000.00"), 2));
        List<BigDecimal> three = LoanRequestService.split(bd("100000.00"), 3);
        assertEquals(List.of(bd("33333.33"), bd("33333.33"), bd("33333.34")), three);
        assertEquals(0, three.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(bd("100000")));
        assertEquals(List.of(), LoanRequestService.split(bd("100"), 0));
    }

    @Test
    void limits_are_shown_without_rounding_up() {
        assertEquals("529,101.86", LoanRequestService.kes(bd("529101.86")));
        assertEquals("300,000", LoanRequestService.kes(bd("300000.00")));
    }
}
