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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.seamline.fineract.sacco.sasra.data.SasraInputs;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.DepositPosition;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.GlBalance;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.LoanPosition;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Check;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Line;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.SasraReturn;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small balanced ledger, worked by hand, through every return. */
class SasraCalculatorTest {

    private static final LocalDate AS_AT = LocalDate.of(2026, 10, 31);

    /**
     * Assets 10,000,000 + 1,000,000 + 30,000,000 + 2,000,000 + 30,000,000 (loans 30m incl. 1300/1310) - 600,000
     * provision + 500,000 shares = 72,900,000. Liabilities 45m BOSA + 5m FOSA + 1m payables = 51m. Equity 10m shares +
     * 3m statutory + 1m general + 2m retained = 16m. Surplus: prior years 4m (closed nowhere), current year 1.9m. 51 +
     * 16 + 5.9 = 72.9.
     */
    private static Map<String, GlBalance> ledger() {
        Map<String, GlBalance> gl = new LinkedHashMap<>();
        put(gl, "1100", 1, "1000000");
        put(gl, "1110", 1, "10000000");
        put(gl, "1120", 1, "0");
        put(gl, "1130", 1, "0");
        put(gl, "1200", 1, "30000000");
        put(gl, "1210", 1, "2000000");
        put(gl, "1300", 1, "20000000");
        put(gl, "1310", 1, "10000000");
        put(gl, "1320", 1, "0");
        put(gl, "1390", 1, "-600000");
        put(gl, "1400", 1, "500000");
        put(gl, "1500", 1, "0");
        put(gl, "1510", 1, "0");
        put(gl, "1600", 1, "0");
        put(gl, "1900", 1, "0");
        put(gl, "2100", 2, "45000000");
        put(gl, "2110", 2, "5000000");
        put(gl, "2150", 2, "0");
        put(gl, "2200", 2, "0");
        put(gl, "2210", 2, "0");
        put(gl, "2300", 2, "0");
        put(gl, "2400", 2, "1000000");
        put(gl, "2500", 2, "0");
        put(gl, "2900", 2, "0");
        put(gl, "3100", 3, "10000000");
        put(gl, "3200", 3, "3000000");
        put(gl, "3210", 3, "1000000");
        put(gl, "3300", 3, "2000000");
        put(gl, "3400", 3, "0");
        put(gl, "4100", 4, "8900000");
        put(gl, "5300", 5, "3000000");
        return gl;
    }

    private static void put(Map<String, GlBalance> gl, String code, int type, String amount) {
        gl.put(code, new GlBalance(code, code, type, new BigDecimal(amount)));
    }

    private static LoanPosition loan(long id, String product, String outstanding, int days, int instalments) {
        return new LoanPosition(id, "L" + id, id, "M" + id, "Member " + id, product, product, AS_AT.minusYears(1),
                new BigDecimal(outstanding), days, instalments, days > 0 ? AS_AT.minusDays(days) : null, false);
    }

    private static SasraInputs inputs() {
        List<LoanPosition> loans = List.of(loan(1, "DEVL", "10000000", 0, 0), loan(2, "DEVL", "6000000", 15, 1),
                loan(3, "DEVL", "2000000", 90, 3), loan(4, "DEVL", "1000000", 200, 7), loan(5, "DEVL", "1000000", 400, 13),
                loan(6, "EMRL", "10000000", 0, 0));
        List<DepositPosition> deposits = List.of(new DepositPosition(1, "S1", 1L, "BDEP", "BOSA Deposits", 100, new BigDecimal("44000000")),
                new DepositPosition(2, "S2", 2L, "BDEP", "BOSA Deposits", 100, new BigDecimal("1000000")),
                new DepositPosition(3, "S3", 3L, "FSAV", "FOSA Savings", 100, new BigDecimal("4950000")),
                new DepositPosition(4, "S4", 4L, "FSAV", "FOSA Savings", 100, new BigDecimal("50000")));
        return new SasraInputs(AS_AT, ledger(), new BigDecimal("4000000"), new BigDecimal("1900000"), loans, deposits);
    }

    private static SasraReturn find(String code) {
        return SasraCalculator.compute(inputs()).stream().filter(r -> r.code().equals(code)).findFirst().orElseThrow();
    }

    private static Line line(SasraReturn r, String ref) {
        return r.sections().stream().flatMap(s -> s.lines().stream()).filter(l -> l.ref().equals(ref)).findFirst().orElseThrow();
    }

    private static Test test(SasraReturn r, String code) {
        return r.tests().stream().filter(t -> t.code().equals(code)).findFirst().orElseThrow();
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    @org.junit.jupiter.api.Test
    void capitalAdequacy() {
        SasraReturn r = find(SasraCalculator.CAPITAL_ADEQUACY);
        // Sub-total = 10m + 3m + (2m + 4m prior years) + 50% x 1.9m + 0 + 1m = 20.95m; less 0.5m investment = 20.45m
        // core.
        assertMoney("6000000", line(r, "1.1.3").amount());
        assertMoney("950000", line(r, "1.1.4").amount());
        assertMoney("20950000", line(r, "1.1.8").amount());
        assertMoney("20450000", line(r, "1.1.12").amount());
        assertMoney("10450000", line(r, "1.1.13").amount());
        assertMoney("72900000", line(r, "2.8").amount());
        assertMoney("0", line(r, "2.10").amount());
        assertMoney("50000000", line(r, "4.4").amount());
        // 20.45 / 72.9 = 28.05%; 10.45 / 72.9 = 14.33%; 20.45 / 50 = 40.9%.
        assertMoney("0.2805212620", test(r, "core-to-assets").value());
        assertMoney("0.1433470507", test(r, "institutional-to-assets").value());
        assertMoney("0.4090000000", test(r, "core-to-deposits").value());
        assertTrue(test(r, "core-capital").compliant());
        assertEquals("compliant", r.status());
        assertTrue(r.checks().stream().allMatch(Check::passed), () -> r.checks().toString());
    }

    @org.junit.jupiter.api.Test
    void capitalBelowMinimumIsABreach() {
        SasraInputs in = inputs();
        Map<String, GlBalance> gl = new LinkedHashMap<>(in.gl());
        // Move 9m of share capital to BOSA deposits: core falls to 11.45m, institutional unchanged at 10.45m;
        // core/assets 15.7%.
        put(gl, "3100", 3, "1000000");
        put(gl, "2100", 2, "54000000");
        SasraReturn r = SasraCalculator.capitalAdequacy(
                new SasraInputs(AS_AT, gl, in.priorYearsSurplus(), in.currentYearSurplus(), in.loans(), in.deposits()),
                new SasraCalculator.Ledger(gl));
        assertMoney("11450000", line(r, "1.1.12").amount());
        assertTrue(test(r, "core-capital").compliant());
        put(gl, "3300", 3, "-8000000");
        put(gl, "2100", 2, "64000000");
        r = SasraCalculator.capitalAdequacy(
                new SasraInputs(AS_AT, gl, in.priorYearsSurplus(), in.currentYearSurplus(), in.loans(), in.deposits()),
                new SasraCalculator.Ledger(gl));
        assertMoney("1450000", line(r, "1.1.12").amount());
        assertFalse(test(r, "core-capital").compliant());
        assertEquals("breach", r.status());
    }

    @org.junit.jupiter.api.Test
    void liquidity() {
        SasraReturn r = find(SasraCalculator.LIQUIDITY);
        // Liquid: 1m cash + 12m banks + 30m securities = 43m. Reg base: 5m FOSA + 1m payables = 6m -> 716.67%.
        // Form base: 50m deposits + 1m = 51m -> 84.31%.
        assertMoney("43000000", line(r, "5").amount());
        assertMoney("6000000", line(r, "8.2").amount());
        assertMoney("7.1666666666", test(r, "liquidity").value());
        assertMoney("0.8431372549", test(r, "liquidity-all-deposits").value());
        assertTrue(test(r, "liquidity-all-deposits").informational());
        assertEquals("compliant", r.status());
    }

    @org.junit.jupiter.api.Test
    void liquidityBelowFifteenPercentIsABreach() {
        Map<String, GlBalance> gl = ledger();
        put(gl, "1200", 1, "0");
        put(gl, "1110", 1, "0");
        put(gl, "1210", 1, "0");
        put(gl, "1600", 1, "42000000");
        // Liquid 1m against 6m = 16.67%: compliant. Raise FOSA to 10m (BOSA down) -> 1m / 11m = 9.09%: breach.
        assertTrue(test(SasraCalculator.liquidity(inputs(), new SasraCalculator.Ledger(gl)), "liquidity").compliant());
        put(gl, "2110", 2, "10000000");
        put(gl, "2100", 2, "40000000");
        SasraReturn r = SasraCalculator.liquidity(inputs(), new SasraCalculator.Ledger(gl));
        assertMoney("0.0909090909", test(r, "liquidity").value());
        assertEquals("breach", r.status());
    }

    @org.junit.jupiter.api.Test
    void riskClassificationAndProvisioning() {
        SasraReturn r = find(SasraCalculator.RISK_CLASSIFICATION);
        // Required: 1% x 20m + 5% x 6m + 25% x 2m + 50% x 1m + 100% x 1m = 200k + 300k + 500k + 500k + 1m = 2.5m. Held
        // 600k.
        Test cover = test(r, "provision-cover");
        assertMoney("2500000", cover.minimum());
        assertMoney("600000", cover.value());
        assertFalse(cover.compliant());
        assertEquals("breach", r.status());
        assertEquals(6, r.loans().size());
        assertEquals("Loss", r.loans().get(0).loanClass());
        assertTrue(r.checks().stream().allMatch(Check::passed), () -> r.checks().toString());
    }

    @org.junit.jupiter.api.Test
    void loansThatDoNotAgreeWithTheLedgerAreUnreconciled() {
        SasraInputs in = inputs();
        List<LoanPosition> loans = new java.util.ArrayList<>(in.loans());
        loans.add(loan(7, "DEVL", "1", 0, 0));
        SasraReturn r = SasraCalculator.riskClassification(
                new SasraInputs(AS_AT, in.gl(), in.priorYearsSurplus(), in.currentYearSurplus(), loans, in.deposits()),
                new SasraCalculator.Ledger(in.gl()));
        assertEquals("unreconciled", r.status());
    }

    @org.junit.jupiter.api.Test
    void depositsByRangeAndType() {
        SasraReturn r = find(SasraCalculator.DEPOSITS);
        assertEquals("information", r.status());
        assertMoney("50000000", r.headline().value());
        var rows = r.tables().get(0).rows();
        // Row order: band x (Non-withdrawable, Savings, Term). 50,000 FOSA -> "50,000 to 100,000" Savings (row index
        // 4).
        assertMoney("1", rows.get(4).cells().get(3).number());
        assertMoney("50000", rows.get(4).cells().get(4).number());
        // 1m BOSA -> "300,000 to 1,000,000" Non-withdrawable (index 9); 44m -> "Over 1,000,000" (index 12).
        assertMoney("1000000", rows.get(9).cells().get(4).number());
        assertMoney("44000000", rows.get(12).cells().get(4).number());
        assertTrue(rows.get(rows.size() - 1).total());
    }

    @org.junit.jupiter.api.Test
    void unbalancedLedgerFailsTheCheck() {
        Map<String, GlBalance> gl = ledger();
        put(gl, "1100", 1, "1000001");
        assertFalse(SasraCalculator.balanceSheetCheck(new SasraCalculator.Ledger(gl)).passed());
        assertTrue(SasraCalculator.balanceSheetCheck(new SasraCalculator.Ledger(ledger())).passed());
    }
}
