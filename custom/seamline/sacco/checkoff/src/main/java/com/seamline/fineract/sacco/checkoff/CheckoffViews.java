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
import java.util.List;
import java.util.Map;

/** What the API answers (JSON). Dates are ISO strings; months are yyyy-MM with a display name. */
public final class CheckoffViews {

    private CheckoffViews() {}

    /** The last remittance received from an employer. */
    public record LastBatch(long id, String reference, String monthName, String remittanceDate, String status) {
    }

    /** An employer with its members on check-off. */
    public record EmployerSummary(long id, String name, String code, boolean active, int members, LastBatch lastBatch) {
    }

    /** One loan's demand. */
    public record LoanView(long loanId, String accountNo, String product, String disbursedOn, BigDecimal instalment, BigDecimal arrears) {
    }

    /** One member's demand. */
    public record DemandLineView(long clientId, String payrollNumber, String memberNumber, String memberName, BigDecimal deposit,
            BigDecimal shares, BigDecimal loanInstalments, BigDecimal loanArrears, BigDecimal total, List<LoanView> loans,
            boolean noDepositAccount) {

        public DemandLineView {
            loans = List.copyOf(loans);
        }
    }

    /** Schedule totals. */
    public record DemandTotals(int members, BigDecimal deposit, BigDecimal shares, BigDecimal loanInstalments, BigDecimal loanArrears,
            BigDecimal total) {
    }

    /** A demand schedule. */
    public record DemandView(long id, long employerId, String employerName, String employerCode, String month, String monthName,
            String generatedAt, String generatedBy, List<DemandLineView> lines, DemandTotals totals) {

        public DemandView {
            lines = List.copyOf(lines);
        }
    }

    /** A batch in the list. */
    public record BatchSummary(long id, String reference, long employerId, String employerName, String employerCode, String monthName,
            String remittanceDate, String fileName, String uploadedAt, String uploadedBy, String status, int lines, BigDecimal remitted,
            BigDecimal unallocated, BigDecimal posted, int failed) {
    }

    /** An allocation. */
    public record AllocationView(String kind, String label, String accountNo, BigDecimal demanded, BigDecimal amount) {
    }

    /** A posting. */
    public record PostingView(String target, String accountNo, BigDecimal amount, long shares, String receipt, String status,
            Long fineractTransactionId, String error, String postedAt) {
    }

    /** A remittance line. */
    public record BatchLineView(long id, int lineNo, String payrollNumber, String memberNumber, String memberName, BigDecimal amount,
            BigDecimal demanded, BigDecimal unallocated, String status, String note, List<AllocationView> allocations,
            List<PostingView> postings) {

        public BatchLineView {
            allocations = List.copyOf(allocations);
            postings = List.copyOf(postings);
        }
    }

    /** Batch totals. */
    public record BatchTotals(int lines, BigDecimal remitted, BigDecimal demanded, BigDecimal unallocated, BigDecimal toPost,
            BigDecimal posted, int failedPostings, int pendingPostings, Map<String, Integer> byStatus) {

        public BatchTotals {
            byStatus = Map.copyOf(byStatus);
        }
    }

    /** A remittance batch. */
    public record BatchView(long id, String reference, long employerId, String employerName, String employerCode, String month,
            String monthName, String remittanceDate, String fileName, String uploadedAt, String uploadedBy, String status,
            String lastPostedAt, BatchTotals totals, List<BatchLineView> lines) {

        public BatchView {
            lines = List.copyOf(lines);
        }
    }

    /** One member's reconciliation. */
    public record ReconciliationRow(String payrollNumber, String memberNumber, String memberName, BigDecimal demanded, BigDecimal remitted,
            BigDecimal posted, BigDecimal notPosted, BigDecimal difference, String status, String postingStatus, String problem) {
    }

    /** Reconciliation totals. */
    public record ReconciliationTotals(BigDecimal demanded, BigDecimal receivedInFile, BigDecimal remittedForMembers, BigDecimal posted,
            BigDecimal notPosted, BigDecimal unallocated, BigDecimal difference) {
    }

    /** A line no member account received. */
    public record UnallocatedLine(int lineNo, String payrollNumber, BigDecimal amount, BigDecimal unallocated, String status,
            String memberNumber, String memberName, String note) {
    }

    /** A batch reconciled against its demand schedule. */
    public record Reconciliation(BatchView batch, List<ReconciliationRow> rows, ReconciliationTotals totals,
            List<UnallocatedLine> unallocated) {

        public Reconciliation {
            rows = List.copyOf(rows);
            unallocated = List.copyOf(unallocated);
        }
    }
}
