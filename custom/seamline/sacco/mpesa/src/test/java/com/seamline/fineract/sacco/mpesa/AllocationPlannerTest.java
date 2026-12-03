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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AllocationPlannerTest {

    private static final SavingsInfo BDEP = new SavingsInfo(10, "000000010", "BOSA Deposits", "BDEP");
    private static final SavingsInfo FSAV = new SavingsInfo(11, "000000011", "FOSA Savings", "FSAV");
    private static final LoanInfo OLD = new LoanInfo(20, "000000020", "Development Loan", "DEVL", LocalDate.of(2025, 1, 10), bd("80000"),
            bd("3500.50"));
    private static final LoanInfo NEW = new LoanInfo(21, "000000021", "Emergency Loan", "EMRL", LocalDate.of(2026, 6, 1), bd("12000"),
            bd("2000"));
    private static final LoanInfo CURRENT = new LoanInfo(22, "000000022", "School Fees Loan", "SCHL", LocalDate.of(2026, 9, 1), bd("5000"),
            bd("0"));

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static MemberAccounts member(List<LoanInfo> loans, List<SavingsInfo> savings) {
        return new MemberAccounts(1, "M1001", "Jane Wanjiru", 1, loans, savings);
    }

    private static void assertSumsTo(AllocationPlan plan, String amount) {
        assertEquals(0, plan.total().compareTo(bd(amount)), "lines add up to the payment");
    }

    @Test
    void default_rule_pays_overdue_oldest_loan_first_then_deposits() {
        // NEW listed first: order must come from the disbursement date, not the list.
        AllocationPlan plan = AllocationPlanner.plan(bd("10000"), TargetKind.MEMBER_DEFAULT,
                member(List.of(NEW, OLD, CURRENT), List.of(FSAV, BDEP)), null);
        assertFalse(plan.isSuspense());
        assertEquals(3, plan.lines().size());
        assertEquals(20L, plan.lines().get(0).accountId());
        assertEquals(0, plan.lines().get(0).amount().compareTo(bd("3500.50")));
        assertEquals(21L, plan.lines().get(1).accountId());
        assertEquals(0, plan.lines().get(1).amount().compareTo(bd("2000")));
        assertEquals(LineKind.SAVINGS_DEPOSIT, plan.lines().get(2).kind());
        assertEquals(10L, plan.lines().get(2).accountId());
        assertEquals(0, plan.lines().get(2).amount().compareTo(bd("4499.50")));
        assertSumsTo(plan, "10000");
    }

    @Test
    void default_rule_short_payment_covers_part_of_oldest_overdue_only() {
        AllocationPlan plan = AllocationPlanner.plan(bd("1000"), TargetKind.MEMBER_DEFAULT, member(List.of(OLD, NEW), List.of(BDEP)), null);
        assertEquals(1, plan.lines().size());
        assertEquals(20L, plan.lines().get(0).accountId());
        assertSumsTo(plan, "1000");
    }

    @Test
    void default_rule_with_nothing_overdue_goes_to_deposits() {
        AllocationPlan plan = AllocationPlanner.plan(bd("2500"), TargetKind.MEMBER_DEFAULT, member(List.of(CURRENT), List.of(BDEP)), null);
        assertEquals(1, plan.lines().size());
        assertEquals(10L, plan.lines().get(0).accountId());
    }

    @Test
    void default_rule_without_deposits_uses_fosa_then_overpays_loan_then_suspense() {
        assertEquals(11L, AllocationPlanner.plan(bd("100"), TargetKind.MEMBER_DEFAULT, member(List.of(), List.of(FSAV)), null).lines()
                .get(0).accountId());
        AllocationPlan noSavings = AllocationPlanner.plan(bd("5000"), TargetKind.MEMBER_DEFAULT, member(List.of(OLD), List.of()), null);
        assertEquals(1, noSavings.lines().size());
        assertSumsTo(noSavings, "5000");
        assertTrue(AllocationPlanner.plan(bd("5000"), TargetKind.MEMBER_DEFAULT, member(List.of(CURRENT), List.of()), null).isSuspense());
    }

    @Test
    void deposits_and_savings_suffixes() {
        AllocationPlan d = AllocationPlanner.plan(bd("700"), TargetKind.DEPOSITS, member(List.of(OLD), List.of(BDEP, FSAV)), null);
        assertEquals(10L, d.lines().get(0).accountId());
        AllocationPlan s = AllocationPlanner.plan(bd("700"), TargetKind.SAVINGS, member(List.of(OLD), List.of(BDEP, FSAV)), null);
        assertEquals(11L, s.lines().get(0).accountId());
        assertTrue(AllocationPlanner.plan(bd("700"), TargetKind.SAVINGS, member(List.of(), List.of(BDEP)), null).isSuspense());
    }

    @Test
    void oldest_loan_takes_up_to_outstanding_and_excess_goes_to_deposits() {
        AllocationPlan within = AllocationPlanner.plan(bd("3000"), TargetKind.OLDEST_LOAN, member(List.of(CURRENT, OLD), List.of(BDEP)),
                null);
        assertEquals(1, within.lines().size());
        assertEquals(20L, within.lines().get(0).accountId());
        AllocationPlan over = AllocationPlanner.plan(bd("6000"), TargetKind.ACCOUNT_NUMBER, member(List.of(CURRENT), List.of(BDEP)), 22L);
        assertEquals(2, over.lines().size());
        assertEquals(0, over.lines().get(0).amount().compareTo(bd("5000")));
        assertEquals(0, over.lines().get(1).amount().compareTo(bd("1000")));
        assertSumsTo(over, "6000");
        assertTrue(AllocationPlanner.plan(bd("6000"), TargetKind.OLDEST_LOAN, member(List.of(), List.of(BDEP)), null).isSuspense());
    }

    @Test
    void specific_account_must_belong_to_the_member() {
        assertEquals(11L, AllocationPlanner.plan(bd("50"), TargetKind.ACCOUNT_NUMBER, member(List.of(), List.of(FSAV)), 11L).lines().get(0)
                .accountId());
        assertTrue(AllocationPlanner.plan(bd("50"), TargetKind.ACCOUNT_NUMBER, member(List.of(), List.of(FSAV)), 99L).isSuspense());
    }

    @Test
    void loan_and_savings_ids_overlap_so_the_type_decides() {
        SavingsInfo sameIdAsLoan = new SavingsInfo(22, "000000022", "FOSA Savings", "FSAV");
        MemberAccounts m = member(List.of(CURRENT), List.of(BDEP, sameIdAsLoan));
        assertEquals(LineKind.SAVINGS_DEPOSIT,
                AllocationPlanner.plan(bd("50"), TargetKind.ACCOUNT_NUMBER, m, 22L, AccountReference.SAVINGS).lines().get(0).kind());
        assertEquals(LineKind.LOAN_REPAYMENT,
                AllocationPlanner.plan(bd("50"), TargetKind.ACCOUNT_NUMBER, m, 22L, AccountReference.LOAN).lines().get(0).kind());
    }

    @Test
    void staff_targets_name_loans_and_other_savings_unambiguously() {
        SavingsInfo other = new SavingsInfo(12, "000000012", "Holiday Savings", "HSAV");
        List<PaymentTarget> targets = MemberDirectory.targets(member(List.of(OLD), List.of(BDEP, FSAV, other)));
        assertEquals(List.of("M1001", "M1001-D", "M1001-S", "L000000020", "S000000012"),
                targets.stream().map(PaymentTarget::reference).toList());
        targets.forEach(t -> assertTrue(t.reference().length() <= 12, "fits Daraja's AccountReference"));
        assertEquals(TargetKind.ACCOUNT_NUMBER, AccountReference.parse(targets.get(3).reference()).kind());
    }

    @Test
    void zero_or_unknown_is_suspense() {
        assertTrue(AllocationPlanner.plan(BigDecimal.ZERO, TargetKind.DEPOSITS, member(List.of(), List.of(BDEP)), null).isSuspense());
        assertTrue(AllocationPlanner.plan(bd("10"), TargetKind.UNKNOWN, member(List.of(), List.of(BDEP)), null).isSuspense());
    }

    private static final ShareInfo SHC = new ShareInfo(30, "000000030", "Share Capital", bd("100"));

    @Test
    void shares_take_whole_shares_and_the_rest_goes_to_deposits() {
        MemberAccounts m = new MemberAccounts(1, "M1001", "Jane Wanjiru", 1, List.of(OLD), List.of(FSAV, BDEP), SHC);
        AllocationPlan plan = AllocationPlanner.plan(bd("1050"), TargetKind.SHARES, m, null);
        assertFalse(plan.isSuspense());
        assertEquals(2, plan.lines().size());
        assertEquals(LineKind.SHARE_PURCHASE, plan.lines().get(0).kind());
        assertEquals(30L, plan.lines().get(0).accountId());
        assertEquals(0, plan.lines().get(0).amount().compareTo(bd("1000")));
        assertEquals(10L, plan.lines().get(1).accountId());
        assertEquals(0, plan.lines().get(1).amount().compareTo(bd("50")));
        assertSumsTo(plan, "1050");

        AllocationPlan exact = AllocationPlanner.plan(bd("2000"), TargetKind.SHARES, m, null);
        assertEquals(1, exact.lines().size());
        assertEquals(LineKind.SHARE_PURCHASE, exact.lines().get(0).kind());
    }

    @Test
    void shares_without_a_share_account_or_a_home_for_the_rest_wait_in_suspense() {
        assertTrue(AllocationPlanner.plan(bd("1000"), TargetKind.SHARES, member(List.of(), List.of(BDEP)), null).isSuspense());
        MemberAccounts sharesOnly = new MemberAccounts(1, "M1001", "Jane Wanjiru", 1, List.of(), List.of(), SHC);
        assertTrue(AllocationPlanner.plan(bd("150"), TargetKind.SHARES, sharesOnly, null).isSuspense());
        assertFalse(AllocationPlanner.plan(bd("300"), TargetKind.SHARES, sharesOnly, null).isSuspense());
    }

    @Test
    void staff_targets_offer_share_capital() {
        MemberAccounts m = new MemberAccounts(1, "M1001", "Jane Wanjiru", 1, List.of(), List.of(BDEP), SHC);
        List<PaymentTarget> targets = MemberDirectory.targets(m);
        assertEquals(List.of("M1001", "M1001-D", "M1001-SH"), targets.stream().map(PaymentTarget::reference).toList());
        assertEquals(TargetKind.SHARES, AccountReference.parse(targets.get(2).reference()).kind());
    }
}
