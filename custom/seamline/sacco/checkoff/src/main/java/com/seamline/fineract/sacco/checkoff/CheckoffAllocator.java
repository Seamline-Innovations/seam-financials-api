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

import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocatedItem;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationKind;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationResult;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LoanDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.MemberDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingPlan;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingTarget;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Splits what an employer remitted for one member over that member's demand, in the SACCO's priority order: loan
 * arrears (oldest loan first), then this month's loan instalments (oldest loan first), then the share contribution
 * (whole shares only), then the BOSA deposit contribution. Anything over the demand goes to BOSA deposits. A shortfall
 * leaves the lowest-priority items short. Amounts are rounded HALF_UP to cents first; after that all arithmetic is
 * exact.
 */
public final class CheckoffAllocator {

    private static final BigDecimal CENT = new BigDecimal("0.01");

    private CheckoffAllocator() {}

    public static BigDecimal round(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
    }

    public static AllocationResult allocate(BigDecimal remitted, MemberDemand demand) {
        BigDecimal[] remaining = { round(remitted) };
        if (remaining[0].signum() < 0) {
            throw new IllegalArgumentException("A remittance cannot be negative.");
        }

        List<AllocatedItem> items = new ArrayList<>();
        List<LoanDemand> loans = new ArrayList<>(demand.loans());
        loans.sort(Comparator.comparing((LoanDemand l) -> l.disbursedOn() == null ? LocalDate.MAX : l.disbursedOn())
                .thenComparingLong(LoanDemand::loanId));

        for (LoanDemand loan : loans) {
            BigDecimal want = round(loan.arrears());
            if (want.signum() > 0) {
                items.add(new AllocatedItem(AllocationKind.LOAN_ARREARS, PostingTarget.LOAN, loan.loanId(), loan.accountNo(),
                        loan.product() + " arrears", want, take(remaining, want)));
            }
        }
        for (LoanDemand loan : loans) {
            BigDecimal want = round(loan.instalment());
            if (want.signum() > 0) {
                items.add(new AllocatedItem(AllocationKind.LOAN_INSTALMENT, PostingTarget.LOAN, loan.loanId(), loan.accountNo(),
                        loan.product() + " instalment", want, take(remaining, want)));
            }
        }

        BigDecimal shareDemand = round(demand.shares());
        if (shareDemand.signum() > 0 && demand.shareAccountId() != null) {
            BigDecimal price = demand.sharePrice() != null && demand.sharePrice().signum() > 0 ? demand.sharePrice() : CENT;
            BigDecimal affordable = remaining[0].min(shareDemand);
            BigDecimal wholeShares = affordable.divide(price, 0, RoundingMode.DOWN);
            BigDecimal amount = round(wholeShares.multiply(price));
            remaining[0] = remaining[0].subtract(amount);
            items.add(new AllocatedItem(AllocationKind.SHARES, PostingTarget.SHARES, demand.shareAccountId(), nz(demand.shareAccountNo()),
                    "Share capital", shareDemand, amount));
        }

        BigDecimal depositDemand = round(demand.deposit());
        if (depositDemand.signum() > 0 && demand.depositAccountId() != null) {
            items.add(new AllocatedItem(AllocationKind.DEPOSIT, PostingTarget.SAVINGS, demand.depositAccountId(),
                    nz(demand.depositAccountNo()), "BOSA deposit", depositDemand, take(remaining, depositDemand)));
        }

        BigDecimal demanded = BigDecimal.ZERO.setScale(2);
        BigDecimal allocated = BigDecimal.ZERO.setScale(2);
        for (AllocatedItem i : items) {
            demanded = demanded.add(i.demanded());
            allocated = allocated.add(i.amount());
        }
        BigDecimal excess = BigDecimal.ZERO.setScale(2);
        BigDecimal unallocated = BigDecimal.ZERO.setScale(2);
        if (remaining[0].signum() > 0) {
            if (demand.depositAccountId() != null) {
                excess = remaining[0];
                items.add(new AllocatedItem(AllocationKind.EXCESS, PostingTarget.SAVINGS, demand.depositAccountId(),
                        nz(demand.depositAccountNo()), "Extra to BOSA deposits", BigDecimal.ZERO.setScale(2), excess));
            } else {
                unallocated = remaining[0];
            }
        }
        return new AllocationResult(items, demanded.subtract(allocated), excess, unallocated);
    }

    /**
     * Groups allocations into one Fineract transaction per account: a loan repayment, a share purchase, or a savings
     * deposit.
     */
    public static List<PostingPlan> toPostings(List<AllocatedItem> items) {
        Map<String, PostingPlan> plans = new LinkedHashMap<>();
        for (AllocatedItem i : items) {
            if (i.amount().signum() <= 0) {
                continue;
            }
            String key = i.target() + ":" + i.accountId();
            PostingPlan existing = plans.get(key);
            plans.put(key, existing == null ? new PostingPlan(i.target(), i.accountId(), i.accountNo(), i.amount())
                    : new PostingPlan(i.target(), i.accountId(), i.accountNo(), existing.amount().add(i.amount())));
        }
        return List.copyOf(plans.values());
    }

    private static BigDecimal take(BigDecimal[] remaining, BigDecimal want) {
        BigDecimal take = remaining[0].min(want.max(BigDecimal.ZERO));
        remaining[0] = remaining[0].subtract(take);
        return take;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
