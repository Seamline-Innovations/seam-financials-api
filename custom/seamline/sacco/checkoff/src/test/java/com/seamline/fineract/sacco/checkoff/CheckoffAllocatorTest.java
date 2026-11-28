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
package com.seamline.fineract.sacco.checkoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocatedItem;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationKind;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationResult;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LoanDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.MemberDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingPlan;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingTarget;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class CheckoffAllocatorTest {

    private static final long SHARES = 50;
    private static final long BOSA = 60;

    private static BigDecimal m(String v) {
        return new BigDecimal(v).setScale(2);
    }

    private static LoanDemand loan(long id, String disbursed, String instalment, String arrears) {
        return new LoanDemand(id, "L" + id, "DEVL", LocalDate.parse(disbursed), m(instalment), m(arrears));
    }

    private static MemberDemand demand(List<LoanDemand> loans, String shares, String deposit) {
        return new MemberDemand(loans, m(shares), SHARES, "S50", m("100"), m(deposit), BOSA, "B60");
    }

    private static BigDecimal amount(AllocationResult r, AllocationKind kind, long account) {
        return r.items().stream().filter(i -> i.kind() == kind && i.accountId() == account).map(AllocatedItem::amount).findFirst()
                .orElse(BigDecimal.ZERO.setScale(2));
    }

    @Test
    void exactRemittanceMatchesEveryItem() {
        MemberDemand d = demand(List.of(loan(1, "2025-01-10", "4500.00", "0")), "1000", "3000");
        AllocationResult r = CheckoffAllocator.allocate(m("8500"), d);
        assertEquals(m("4500"), amount(r, AllocationKind.LOAN_INSTALMENT, 1));
        assertEquals(m("1000"), amount(r, AllocationKind.SHARES, SHARES));
        assertEquals(m("3000"), amount(r, AllocationKind.DEPOSIT, BOSA));
        assertEquals(m("0"), r.shortfall());
        assertEquals(m("0"), r.excess());
        assertEquals(m("8500"), d.total());
    }

    @Test
    void arrearsComeFirstOldestLoanFirstThenInstalments() {
        LoanDemand newer = loan(2, "2026-03-01", "2000", "1500");
        LoanDemand older = loan(1, "2024-06-01", "3000", "500");
        AllocationResult r = CheckoffAllocator.allocate(m("2500"), demand(List.of(newer, older), "1000", "3000"));
        List<AllocatedItem> items = r.items();
        assertEquals(AllocationKind.LOAN_ARREARS, items.get(0).kind());
        assertEquals(1, items.get(0).accountId());
        assertEquals(m("500"), items.get(0).amount());
        assertEquals(m("1500"), amount(r, AllocationKind.LOAN_ARREARS, 2));
        assertEquals(m("500"), amount(r, AllocationKind.LOAN_INSTALMENT, 1));
        assertEquals(m("0"), amount(r, AllocationKind.LOAN_INSTALMENT, 2));
        assertEquals(m("0"), amount(r, AllocationKind.SHARES, SHARES));
        assertEquals(m("0"), amount(r, AllocationKind.DEPOSIT, BOSA));
        assertEquals(m("8500"), r.shortfall());
    }

    @Test
    void shortfallLeavesDepositShortBeforeShares() {
        AllocationResult r = CheckoffAllocator.allocate(m("4800"), demand(List.of(loan(1, "2025-01-10", "3000", "0")), "1000", "3000"));
        assertEquals(m("3000"), amount(r, AllocationKind.LOAN_INSTALMENT, 1));
        assertEquals(m("1000"), amount(r, AllocationKind.SHARES, SHARES));
        assertEquals(m("800"), amount(r, AllocationKind.DEPOSIT, BOSA));
        assertEquals(m("2200"), r.shortfall());
    }

    @Test
    void sharesBuyWholeSharesOnlyAndTheRestFillsDeposits() {
        AllocationResult r = CheckoffAllocator.allocate(m("950"), demand(List.of(), "1000", "3000"));
        assertEquals(m("900"), amount(r, AllocationKind.SHARES, SHARES));
        assertEquals(m("50"), amount(r, AllocationKind.DEPOSIT, BOSA));
        assertEquals(m("3050"), r.shortfall());
    }

    @Test
    void excessGoesToBosaDepositsAndPostsAsOneDeposit() {
        AllocationResult r = CheckoffAllocator.allocate(m("5000"), demand(List.of(), "1000", "3000"));
        assertEquals(m("1000"), r.excess());
        assertEquals(m("1000"), amount(r, AllocationKind.EXCESS, BOSA));
        List<PostingPlan> postings = CheckoffAllocator.toPostings(r.items());
        assertEquals(2, postings.size());
        assertEquals(PostingTarget.SHARES, postings.get(0).target());
        assertEquals(m("1000"), postings.get(0).amount());
        assertEquals(PostingTarget.SAVINGS, postings.get(1).target());
        assertEquals(m("4000"), postings.get(1).amount());
    }

    @Test
    void arrearsAndInstalmentOnOneLoanPostAsOneRepayment() {
        AllocationResult r = CheckoffAllocator.allocate(m("4000"), demand(List.of(loan(7, "2025-01-10", "2500", "1500")), "0", "0"));
        List<PostingPlan> postings = CheckoffAllocator.toPostings(r.items());
        assertEquals(1, postings.size());
        assertEquals(PostingTarget.LOAN, postings.get(0).target());
        assertEquals(m("4000"), postings.get(0).amount());
    }

    @Test
    void amountsRoundHalfUpToCents() {
        MemberDemand d = new MemberDemand(
                List.of(new LoanDemand(1, "L1", "EMRL", LocalDate.parse("2025-05-05"), new BigDecimal("1234.565"), BigDecimal.ZERO)),
                m("0"), null, null, m("0"), m("500"), BOSA, "B60");
        AllocationResult r = CheckoffAllocator.allocate(new BigDecimal("1734.565"), d);
        assertEquals(new BigDecimal("1234.57"), amount(r, AllocationKind.LOAN_INSTALMENT, 1));
        assertEquals(new BigDecimal("500.00"), amount(r, AllocationKind.DEPOSIT, BOSA));
        assertEquals(m("0"), r.excess());
        assertEquals(m("0"), r.shortfall());
        assertEquals(new BigDecimal("1734.57"), d.total());
    }

    @Test
    void noBosaAccountLeavesExtraUnallocated() {
        MemberDemand d = new MemberDemand(List.of(), m("0"), null, null, m("0"), m("0"), null, null);
        AllocationResult r = CheckoffAllocator.allocate(m("700"), d);
        assertEquals(m("700"), r.unallocated());
        assertEquals(0, r.items().size());
    }

    @Test
    void zeroRemittanceAllocatesNothing() {
        AllocationResult r = CheckoffAllocator.allocate(m("0"), demand(List.of(loan(1, "2025-01-10", "1000", "0")), "1000", "1000"));
        assertEquals(m("3000"), r.shortfall());
        assertEquals(0, CheckoffAllocator.toPostings(r.items()).size());
    }

    @Test
    void negativeRemittanceIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> CheckoffAllocator.allocate(m("-1"), demand(List.of(), "0", "0")));
    }

    @Test
    void remittanceFileFindsHeaderAndSkipsTotals() {
        List<RemittanceFile.Row> rows = RemittanceFile.parse(List.of(new RemittanceFile.RawRow(1, List.of("Seam Financials Demo SACCO")),
                new RemittanceFile.RawRow(6, List.of("#", "Payroll No", "Member No", "Total demanded", "Amount deducted")),
                new RemittanceFile.RawRow(7, List.of("1", "MV-001", "M1001", "8500", "8,500.00")),
                new RemittanceFile.RawRow(8, List.of("2", "MV-002", "M1002", "4000", "")),
                new RemittanceFile.RawRow(9, List.of("3", "MV-003", "M1003", "4000", "abc")),
                new RemittanceFile.RawRow(10, List.of("", "", "TOTAL", "16500", "8500"))));
        assertEquals(2, rows.size());
        assertEquals("MV-001", rows.get(0).payrollNumber());
        assertEquals(m("8500"), rows.get(0).amount());
        assertEquals(7, rows.get(0).lineNo());
        assertEquals("\"abc\" is not an amount.", rows.get(1).error());
    }
}
