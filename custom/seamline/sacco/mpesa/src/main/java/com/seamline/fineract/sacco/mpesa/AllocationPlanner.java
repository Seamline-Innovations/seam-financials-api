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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Splits a payment over a member's accounts. Pure (no I/O), so the rules are tested directly. The lines always add up
 * to the amount.
 */
public final class AllocationPlanner {

    private AllocationPlanner() {}

    public static AllocationPlan plan(BigDecimal amount, TargetKind kind, MemberAccounts member, Long accountId) {
        return plan(amount, kind, member, accountId, null);
    }

    /**
     * {@code accountType} (LOAN or SAVINGS) says which numbering {@code accountId} is in; loans and savings ids
     * overlap.
     */
    public static AllocationPlan plan(BigDecimal amount, TargetKind kind, MemberAccounts member, Long accountId, String accountType) {
        if (amount == null || amount.signum() <= 0) {
            return AllocationPlan.suspense("the amount is not positive.");
        }
        return switch (kind) {
            case DEPOSITS -> member.deposits().map(d -> new AllocationPlan(List.of(deposit(d, amount)), null))
                    .orElseGet(() -> AllocationPlan.suspense(member.memberNumber() + " has no active BOSA deposits account."));
            case SAVINGS -> member.fosaSavings().map(s -> new AllocationPlan(List.of(deposit(s, amount)), null))
                    .orElseGet(() -> AllocationPlan.suspense(member.memberNumber() + " has no active FOSA savings account."));
            case SHARES -> member.shares().map(sh -> sharesThenRest(amount, sh, member))
                    .orElseGet(() -> AllocationPlan.suspense(member.memberNumber() + " has no active share capital account."));
            case OLDEST_LOAN -> member.loansOldestFirst().stream().findFirst().map(l -> loanThenRest(amount, l, member))
                    .orElseGet(() -> AllocationPlan.suspense(member.memberNumber() + " has no active loan."));
            case ACCOUNT_NUMBER -> specific(amount, member, accountId, accountType);
            case MEMBER_DEFAULT -> memberDefault(amount, member);
            case UNKNOWN -> AllocationPlan.suspense("the account number matches no member or account.");
        };
    }

    private static AllocationPlan specific(BigDecimal amount, MemberAccounts member, Long accountId, String accountType) {
        Optional<LoanInfo> loan = AccountReference.SAVINGS.equals(accountType) ? Optional.empty()
                : member.loans().stream().filter(l -> accountId != null && l.id() == accountId).findFirst();
        if (loan.isPresent()) {
            return loanThenRest(amount, loan.get(), member);
        }
        if (AccountReference.LOAN.equals(accountType)) {
            return AllocationPlan.suspense("the loan is not an active loan of the member.");
        }
        return member.savings().stream().filter(s -> accountId != null && s.id() == accountId).findFirst()
                .map(s -> new AllocationPlan(List.of(deposit(s, amount)), null))
                .orElseGet(() -> AllocationPlan.suspense("the account is not an active loan or savings account of the member."));
    }

    /** Overdue instalments first, oldest loan first; the rest to BOSA deposits (FOSA savings if there is none). */
    private static AllocationPlan memberDefault(BigDecimal amount, MemberAccounts member) {
        List<PlannedLine> lines = new ArrayList<>();
        BigDecimal left = amount;
        for (LoanInfo loan : member.loansOldestFirst()) {
            BigDecimal overdue = money(loan.overdue());
            if (left.signum() <= 0) {
                break;
            }
            if (overdue.signum() <= 0) {
                continue;
            }
            BigDecimal pay = left.min(overdue);
            lines.add(repay(loan, pay, "overdue"));
            left = left.subtract(pay);
        }
        if (left.signum() > 0) {
            Optional<SavingsInfo> rest = member.deposits().or(member::fosaSavings);
            if (rest.isPresent()) {
                lines.add(deposit(rest.get(), left));
            } else if (!lines.isEmpty()) {
                // No deposits or savings account: the rest pays the oldest overdue loan ahead.
                lines.set(0, lines.get(0).withAmount(lines.get(0).amount().add(left)));
            } else {
                return AllocationPlan.suspense(member.memberNumber() + " has no overdue loan and no active deposits or savings account.");
            }
        }
        return new AllocationPlan(lines, null);
    }

    /**
     * A loan takes up to what is outstanding; any excess goes to BOSA deposits (else FOSA savings, else the loan is
     * overpaid).
     */
    private static AllocationPlan loanThenRest(BigDecimal amount, LoanInfo loan, MemberAccounts member) {
        BigDecimal outstanding = money(loan.outstanding());
        Optional<SavingsInfo> rest = member.deposits().or(member::fosaSavings);
        if (rest.isEmpty() || amount.compareTo(outstanding) <= 0) {
            return new AllocationPlan(List.of(repay(loan, amount, null)), null);
        }
        List<PlannedLine> lines = new ArrayList<>();
        if (outstanding.signum() > 0) {
            lines.add(repay(loan, outstanding, null));
        }
        lines.add(deposit(rest.get(), amount.subtract(outstanding)));
        return new AllocationPlan(lines, null);
    }

    /**
     * Shares are bought whole at the product's unit price; what is left (less than one share) goes to BOSA deposits
     * (else FOSA savings). With nowhere to put the rest, the payment waits in suspense for a person.
     */
    private static AllocationPlan sharesThenRest(BigDecimal amount, ShareInfo shares, MemberAccounts member) {
        BigDecimal price = shares.unitPrice();
        if (price == null || price.signum() <= 0) {
            return AllocationPlan.suspense("the share product has no unit price.");
        }
        BigDecimal whole = amount.divideToIntegralValue(price);
        BigDecimal toShares = money(whole.multiply(price));
        BigDecimal rest = amount.subtract(toShares);
        Optional<SavingsInfo> restAccount = member.deposits().or(member::fosaSavings);
        if (rest.signum() > 0 && restAccount.isEmpty()) {
            return AllocationPlan.suspense("KES " + rest.toPlainString() + " is less than a share and " + member.memberNumber()
                    + " has no deposits or savings account for it.");
        }
        List<PlannedLine> lines = new ArrayList<>();
        if (toShares.signum() > 0) {
            lines.add(new PlannedLine(LineKind.SHARE_PURCHASE, shares.id(), shares.accountNo(),
                    shares.productName() + " " + shares.accountNo() + " (" + whole.toBigInteger() + " shares)", toShares));
        }
        if (rest.signum() > 0) {
            lines.add(deposit(restAccount.get(), rest));
        }
        return new AllocationPlan(lines, null);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static PlannedLine repay(LoanInfo loan, BigDecimal amount, String why) {
        return new PlannedLine(LineKind.LOAN_REPAYMENT, loan.id(), loan.accountNo(),
                loan.productName() + " " + loan.accountNo() + (why == null ? "" : " (" + why + ")"), amount);
    }

    private static PlannedLine deposit(SavingsInfo account, BigDecimal amount) {
        return new PlannedLine(LineKind.SAVINGS_DEPOSIT, account.id(), account.accountNo(),
                account.productName() + " " + account.accountNo(), amount);
    }
}
