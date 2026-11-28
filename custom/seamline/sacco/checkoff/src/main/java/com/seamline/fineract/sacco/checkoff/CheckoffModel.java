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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Seam Financials check-off: the values the module works with. Money is BigDecimal at 2 decimals (HALF_UP).
 */
public final class CheckoffModel {

    private CheckoffModel() {}

    /** Where an allocation goes, in priority order. */
    public enum AllocationKind {
        LOAN_ARREARS, LOAN_INSTALMENT, SHARES, DEPOSIT, EXCESS
    }

    /** The kind of Fineract account a posting lands on. */
    public enum PostingTarget {
        LOAN, SAVINGS, SHARES
    }

    /** What a remittance line turned out to be. */
    public enum LineStatus {
        MATCHED_IN_FULL, SHORT_REMITTED, OVER_REMITTED, UNKNOWN_PAYROLL, OTHER_EMPLOYER, DUPLICATE, INVALID
    }

    /** Where a batch is. */
    public enum BatchStatus {
        PREVIEWED, POSTING, POSTED, PARTLY_POSTED, DISCARDED
    }

    /**
     * Where one posting is. IN_PROGRESS means the command was sent and its answer not recorded; posting again looks it
     * up in Fineract's command log by its idempotency key before sending anything.
     */
    public enum PostingStatus {
        PENDING, IN_PROGRESS, POSTED, FAILED
    }

    /** An employer: a value of the Fineract code {@code Employer}; its check-off code is the value's description. */
    public record Employer(long id, String name, String code, boolean active) {
    }

    /** A row of the {@code seam_member_employment} datatable. */
    public record Employment(long clientId, long employerId, String payrollNumber, BigDecimal monthlyDeposit, BigDecimal monthlyShares) {
    }

    /** A member (Fineract client): member number is the client's external id. */
    public record Member(long clientId, String memberNumber, String name, boolean active) {
    }

    /** A savings account. */
    public record AccountRef(long id, String accountNo) {
    }

    /** A share account with its product's unit price and the shares already approved. */
    public record ShareAccountRef(long id, String accountNo, BigDecimal unitPrice, long approvedShares) {
    }

    /** An active loan. */
    public record LoanRef(long id, String accountNo, String product, LocalDate disbursedOn) {
    }

    /** One loan's part of a member's demand for a month. */
    public record LoanDemand(long loanId, String accountNo, String product, LocalDate disbursedOn, BigDecimal instalment,
            BigDecimal arrears) {
    }

    /** A member's demand as the allocator sees it. */
    public record MemberDemand(List<LoanDemand> loans, BigDecimal shares, Long shareAccountId, String shareAccountNo, BigDecimal sharePrice,
            BigDecimal deposit, Long depositAccountId, String depositAccountNo) {

        public MemberDemand {
            loans = loans == null ? List.of() : List.copyOf(loans);
        }

        public BigDecimal total() {
            BigDecimal total = CheckoffAllocator.round(shares).add(CheckoffAllocator.round(deposit));
            for (LoanDemand l : loans) {
                total = total.add(CheckoffAllocator.round(l.arrears())).add(CheckoffAllocator.round(l.instalment()));
            }
            return total;
        }
    }

    /** One demanded item and what was allocated to it (zero when short), or the excess. */
    public record AllocatedItem(AllocationKind kind, PostingTarget target, long accountId, String accountNo, String label,
            BigDecimal demanded, BigDecimal amount) {
    }

    /** The allocation of one member's remittance. Unallocated is money with nowhere to go (no BOSA deposit account). */
    public record AllocationResult(List<AllocatedItem> items, BigDecimal shortfall, BigDecimal excess, BigDecimal unallocated) {

        public AllocationResult {
            items = List.copyOf(items);
        }
    }

    /** One Fineract transaction to make: all of a member's allocations to one account. */
    public record PostingPlan(PostingTarget target, long accountId, String accountNo, BigDecimal amount) {
    }

    /** A stored demand schedule. */
    public record DemandSchedule(long id, long employerId, String employerCode, String employerName, LocalDate month,
            LocalDateTime generatedAt, String generatedBy, List<DemandLine> lines) {

        public DemandSchedule {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /** One member's line on a demand schedule. */
    public record DemandLine(long clientId, String payrollNumber, String memberNumber, String memberName, BigDecimal deposit,
            Long depositAccountId, String depositAccountNo, BigDecimal shares, Long shareAccountId, String shareAccountNo,
            BigDecimal sharePrice, BigDecimal loanInstalments, BigDecimal loanArrears, BigDecimal total, List<LoanDemand> loans) {

        public DemandLine {
            loans = loans == null ? List.of() : List.copyOf(loans);
        }

        public MemberDemand toMemberDemand() {
            return new MemberDemand(loans, shares, shareAccountId, shareAccountNo, sharePrice, deposit, depositAccountId, depositAccountNo);
        }
    }

    /** A stored remittance batch with its lines. */
    public record Batch(long id, String reference, long employerId, String employerCode, String employerName, LocalDate month,
            LocalDate remittanceDate, Long demandScheduleId, String fileName, LocalDateTime uploadedAt, String uploadedBy,
            BatchStatus status, LocalDateTime lastPostedAt, List<Line> lines) {

        public Batch {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /** A line of a remittance file, as allocated. */
    public record Line(long id, int lineNo, String payrollNumber, BigDecimal amount, LineStatus status, Long clientId, String memberNumber,
            String memberName, BigDecimal demanded, BigDecimal unallocated, String note, List<AllocationRow> allocations,
            List<Posting> postings) {

        public Line {
            allocations = allocations == null ? List.of() : List.copyOf(allocations);
            postings = postings == null ? List.of() : List.copyOf(postings);
        }
    }

    /** A stored allocation. */
    public record AllocationRow(int seq, AllocationKind kind, PostingTarget target, long accountId, String accountNo, String label,
            BigDecimal demanded, BigDecimal amount) {
    }

    /** A stored posting. */
    public record Posting(long id, long lineId, int seq, PostingTarget target, long accountId, String accountNo, BigDecimal amount,
            long shares, String receipt, PostingStatus status, int attempt, Long purchaseId, Long fineractTransactionId, String error,
            LocalDateTime postedAt, String postedBy) {
    }
}
