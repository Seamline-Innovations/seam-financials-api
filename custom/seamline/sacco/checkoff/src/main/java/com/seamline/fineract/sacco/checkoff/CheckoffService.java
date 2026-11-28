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

import com.seamline.fineract.sacco.checkoff.CheckoffModel.AccountRef;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocatedItem;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationResult;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationRow;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Batch;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.BatchStatus;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.DemandLine;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.DemandSchedule;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Employer;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Employment;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Line;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LineStatus;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LoanDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LoanRef;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Member;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.MemberDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Posting;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingPlan;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingStatus;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingTarget;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.ShareAccountRef;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.AllocationView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchLineView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchSummary;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchTotals;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.DemandLineView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.DemandTotals;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.DemandView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.EmployerSummary;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.LastBatch;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.LoanView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.PostingView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.Reconciliation;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.ReconciliationRow;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.ReconciliationTotals;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.UnallocatedLine;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.exception.AbstractPlatformException;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Demand schedules, remittance batches, posting and reconciliation. */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoffService {

    public static final String SACCO_NAME = "Seam Financials Demo SACCO";
    /** Shares a member must hold to be fully paid up (conventions: KES 100 x 200); share contributions stop there. */
    public static final long FULLY_PAID_UP_SHARES = 200;
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_KEY = DateTimeFormatter.ofPattern("yyyy-MM", Locale.ROOT);
    private static final String IDEMPOTENCY_PREFIX = "seam-checkoff:";

    private final CheckoffFineractReader fineract;
    private final CheckoffRepository repository;
    private final CheckoffPoster poster;
    private final PlatformTransactionManager transactionManager;

    // ---------------- employers ----------------

    public List<EmployerSummary> employers() {
        List<Employer> employers = fineract.employers();
        Map<Long, Long> counts = fineract.employment(null).stream()
                .collect(Collectors.groupingBy(Employment::employerId, Collectors.counting()));
        Map<Long, Batch> latest = new HashMap<>();
        for (Object[] row : repository.listBatches(null, 500)) {
            Batch b = (Batch) row[0];
            if (b.status() != BatchStatus.DISCARDED) {
                latest.merge(b.employerId(), b,
                        (x, y) -> x.month().isAfter(y.month()) || (x.month().equals(y.month()) && x.id() > y.id()) ? x : y);
            }
        }
        return employers.stream().map(e -> {
            Batch last = latest.get(e.id());
            return new EmployerSummary(e.id(), e.name(), e.code(), e.active(), counts.getOrDefault(e.id(), 0L).intValue(),
                    last == null ? null
                            : new LastBatch(last.id(), last.reference(), monthName(last.month()), last.remittanceDate().toString(),
                                    last.status().name()));
        }).toList();
    }

    private Employer employer(long employerId) {
        return fineract.employers().stream().filter(e -> e.id() == employerId).findFirst()
                .orElseThrow(() -> new CheckoffException(404, "That employer is not in the Employer list."));
    }

    // ---------------- demand ----------------

    public DemandSchedule demand(long employerId, LocalDate month, String user) {
        return repository.findSchedule(employerId, month).orElseGet(() -> generateDemand(employerId, month, user));
    }

    public DemandSchedule generateDemand(long employerId, LocalDate month, String user) {
        Employer employer = employer(employerId);
        repository.findSchedule(employerId, month).ifPresent(existing -> {
            if (repository.scheduleInUse(existing.id())) {
                throw new CheckoffException(409, "A remittance has already been received against this schedule, so it is kept as sent. "
                        + "Discard that batch first to refresh it.");
            }
        });

        List<Employment> employment = fineract.employment(employerId);
        Set<Long> ids = employment.stream().map(Employment::clientId).collect(Collectors.toSet());
        Map<Long, Member> members = fineract.members(ids);
        Map<Long, AccountRef> deposits = fineract.depositAccounts(ids);
        Map<Long, ShareAccountRef> shares = fineract.shareAccounts(ids);
        Map<Long, List<LoanRef>> loans = fineract.activeLoans(ids);
        Map<Long, BigDecimal[]> loanDemand = fineract
                .loanDemand(loans.values().stream().flatMap(List::stream).map(LoanRef::id).collect(Collectors.toSet()), month);

        List<DemandLine> lines = new ArrayList<>();
        for (Employment e : employment) {
            Member m = members.get(e.clientId());
            if (m == null || !m.active()) {
                continue;
            }
            List<LoanDemand> memberLoans = new ArrayList<>();
            for (LoanRef loan : loans.getOrDefault(e.clientId(), List.of())) {
                BigDecimal[] d = loanDemand.get(loan.id());
                if (d != null && (d[0].signum() > 0 || d[1].signum() > 0)) {
                    memberLoans.add(new LoanDemand(loan.id(), loan.accountNo(), loan.product(), loan.disbursedOn(),
                            CheckoffAllocator.round(d[0]), CheckoffAllocator.round(d[1])));
                }
            }
            ShareAccountRef share = shares.get(e.clientId());
            BigDecimal shareDemand = BigDecimal.ZERO.setScale(2);
            BigDecimal price = BigDecimal.ZERO.setScale(2);
            if (share != null) {
                price = CheckoffAllocator.round(share.unitPrice());
                shareDemand = CheckoffAllocator.round(e.monthlyShares());
                if (price.signum() > 0) {
                    BigDecimal toFullyPaid = price.multiply(BigDecimal.valueOf(Math.max(0, FULLY_PAID_UP_SHARES - share.approvedShares())));
                    shareDemand = shareDemand.min(CheckoffAllocator.round(toFullyPaid));
                }
            }
            AccountRef deposit = deposits.get(e.clientId());
            BigDecimal depositDemand = CheckoffAllocator.round(e.monthlyDeposit());
            BigDecimal instalments = memberLoans.stream().map(LoanDemand::instalment).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
            BigDecimal arrears = memberLoans.stream().map(LoanDemand::arrears).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
            lines.add(new DemandLine(e.clientId(), e.payrollNumber(), m.memberNumber(), m.name(), depositDemand,
                    deposit == null ? null : deposit.id(), deposit == null ? null : deposit.accountNo(), shareDemand,
                    share == null ? null : share.id(), share == null ? null : share.accountNo(), price, instalments, arrears,
                    depositDemand.add(shareDemand).add(instalments).add(arrears), memberLoans));
        }
        lines.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.payrollNumber(), b.payrollNumber()));
        DemandSchedule schedule = new DemandSchedule(0, employerId, employer.code(), employer.name(), month, now(), user, lines);
        Long id = tx().execute(status -> repository.saveSchedule(schedule));
        return repository.findSchedule(Objects.requireNonNull(id)).orElseThrow();
    }

    // ---------------- remittance upload ----------------

    @SuppressWarnings("checkstyle:MethodLength")
    public Batch upload(long employerId, LocalDate month, LocalDate remittanceDate, String fileName, byte[] content, String user) {
        if (remittanceDate.isAfter(DateUtils.getBusinessLocalDate())) {
            throw new CheckoffException(400, "The remittance date cannot be in the future.");
        }
        List<RemittanceFile.Row> rows = RemittanceFile.read(content, fileName);
        String hash = sha256(content);
        repository.findActiveBatchWithFile(employerId, hash).ifPresent(ref -> {
            throw new CheckoffException(409,
                    "This file was already uploaded as batch " + ref + ". Open that batch, or discard it to upload again.");
        });

        List<Employer> employers = fineract.employers();
        Employer employer = employers.stream().filter(e -> e.id() == employerId).findFirst()
                .orElseThrow(() -> new CheckoffException(404, "That employer is not in the Employer list."));
        DemandSchedule schedule = demand(employerId, month, user);
        List<Employment> employment = fineract.employment(null);
        Map<String, Employment> onEmployer = new HashMap<>();
        Map<String, Employment> elsewhere = new HashMap<>();
        for (Employment e : employment) {
            (e.employerId() == employerId ? onEmployer : elsewhere).putIfAbsent(RemittanceFile.normalisePayroll(e.payrollNumber()), e);
        }
        Map<String, DemandLine> demandByPayroll = new HashMap<>();
        schedule.lines().forEach(l -> demandByPayroll.putIfAbsent(RemittanceFile.normalisePayroll(l.payrollNumber()), l));
        Set<Long> otherIds = new HashSet<>();
        for (RemittanceFile.Row r : rows) {
            String key = RemittanceFile.normalisePayroll(r.payrollNumber());
            if (!demandByPayroll.containsKey(key) && onEmployer.containsKey(key)) {
                otherIds.add(onEmployer.get(key).clientId());
            } else if (!onEmployer.containsKey(key) && elsewhere.containsKey(key)) {
                otherIds.add(elsewhere.get(key).clientId());
            }
        }
        Map<Long, Member> others = fineract.members(otherIds);
        Map<Long, AccountRef> otherDeposits = fineract.depositAccounts(otherIds);
        Map<Long, String> employerNames = employers.stream().collect(Collectors.toMap(Employer::id, Employer::name, (a, b) -> a));

        int sequence = repository.countBatches(employerId, month) + 1;
        String reference = "CO-" + (employer.code().isEmpty() ? String.valueOf(employer.id()) : employer.code()) + "-"
                + month.format(DateTimeFormatter.ofPattern("yyyyMM", Locale.ROOT)) + "-" + sequence;

        Set<String> seen = new HashSet<>();
        List<CheckoffRepository.NewLine> lines = new ArrayList<>();
        BigDecimal zero = BigDecimal.ZERO.setScale(2);
        for (RemittanceFile.Row row : rows) {
            String key = RemittanceFile.normalisePayroll(row.payrollNumber());
            if (row.error() != null) {
                lines.add(line(row, LineStatus.INVALID, null, null, null, zero, zero, row.error(), List.of(), List.of()));
                continue;
            }
            if (!seen.add(key)) {
                lines.add(line(row, LineStatus.DUPLICATE, null, null, null, zero, row.amount(),
                        "This payroll number appears earlier in the file. Only the first line is allocated; check with the employer.",
                        List.of(), List.of()));
                continue;
            }
            MemberDemand demand;
            Long clientId;
            String memberNo;
            String memberName;
            String note = null;
            DemandLine d = demandByPayroll.get(key);
            if (d != null) {
                clientId = d.clientId();
                memberNo = d.memberNumber();
                memberName = d.memberName();
                demand = d.toMemberDemand();
            } else if (onEmployer.containsKey(key)) {
                Employment joined = onEmployer.get(key);
                Member m = others.get(joined.clientId());
                AccountRef bosa = otherDeposits.get(joined.clientId());
                clientId = joined.clientId();
                memberNo = m == null ? null : m.memberNumber();
                memberName = m == null ? null : m.name();
                note = "Not on the demand schedule sent for this month; the whole amount goes to BOSA deposits.";
                demand = new MemberDemand(List.of(), zero, null, null, zero, zero, bosa == null ? null : bosa.id(),
                        bosa == null ? null : bosa.accountNo());
            } else if (elsewhere.containsKey(key)) {
                Employment other = elsewhere.get(key);
                Member m = others.get(other.clientId());
                lines.add(line(row, LineStatus.OTHER_EMPLOYER, other.clientId(), m == null ? null : m.memberNumber(),
                        m == null ? null : m.name(), zero, row.amount(),
                        "This payroll number belongs to a member on " + employerNames.getOrDefault(other.employerId(), "another employer")
                                + ". Nothing is posted until someone resolves it.",
                        List.of(), List.of()));
                continue;
            } else {
                lines.add(line(row, LineStatus.UNKNOWN_PAYROLL, null, null, null, zero, row.amount(),
                        "No member on this employer has this payroll number. Nothing is posted until someone resolves it.", List.of(),
                        List.of()));
                continue;
            }

            AllocationResult result = CheckoffAllocator.allocate(row.amount(), demand);
            BigDecimal demanded = demand.total();
            int cmp = row.amount().compareTo(demanded);
            LineStatus status = cmp == 0 ? LineStatus.MATCHED_IN_FULL : cmp < 0 ? LineStatus.SHORT_REMITTED : LineStatus.OVER_REMITTED;
            if (result.unallocated().signum() > 0) {
                note = (note == null ? "" : note + " ") + "The member has no active BOSA deposit account for the extra money.";
            }
            List<AllocationRow> allocations = new ArrayList<>();
            int seq = 0;
            for (AllocatedItem i : result.items()) {
                allocations.add(
                        new AllocationRow(++seq, i.kind(), i.target(), i.accountId(), i.accountNo(), i.label(), i.demanded(), i.amount()));
            }
            List<Posting> postings = new ArrayList<>();
            int postSeq = 0;
            for (PostingPlan p : CheckoffAllocator.toPostings(result.items())) {
                postSeq++;
                long shareCount = p.target() == PostingTarget.SHARES && demand.sharePrice() != null && demand.sharePrice().signum() > 0
                        ? p.amount().divide(demand.sharePrice(), 0, java.math.RoundingMode.DOWN).longValue()
                        : 0;
                postings.add(new Posting(0, 0, postSeq, p.target(), p.accountId(), p.accountNo(), p.amount(), shareCount,
                        reference + "-L" + row.lineNo() + "-" + postSeq, PostingStatus.PENDING, 1, null, null, null, null, null));
            }
            lines.add(line(row, status, clientId, memberNo, memberName, demanded, result.unallocated(), note, allocations, postings));
        }

        Long id = tx().execute(s -> repository.insertBatch(reference, employerId, employer.code(), employer.name(), month, remittanceDate,
                schedule.id(), fileName == null ? "" : Path.of(fileName).getFileName().toString(), hash, now(), user, lines));
        return batch(Objects.requireNonNull(id));
    }

    private static CheckoffRepository.NewLine line(RemittanceFile.Row row, LineStatus status, Long clientId, String memberNo,
            String memberName, BigDecimal demanded, BigDecimal unallocated, String note, List<AllocationRow> allocations,
            List<Posting> postings) {
        return new CheckoffRepository.NewLine(new Line(0, row.lineNo(), row.payrollNumber(), row.amount(), status, clientId, memberNo,
                memberName, demanded, unallocated, note, allocations, postings));
    }

    public Batch batch(long id) {
        return repository.findBatch(id).orElseThrow(() -> new CheckoffException(404, "No such batch."));
    }

    public List<BatchSummary> batches(Long employerId) {
        return repository.listBatches(employerId, 200).stream().map(r -> {
            Batch b = (Batch) r[0];
            return new BatchSummary(b.id(), b.reference(), b.employerId(), b.employerName(), b.employerCode(), monthName(b.month()),
                    b.remittanceDate().toString(), b.fileName(), iso(b.uploadedAt()), b.uploadedBy(), b.status().name(), (Integer) r[1],
                    (BigDecimal) r[2], (BigDecimal) r[3], (BigDecimal) r[4], (Integer) r[5]);
        }).toList();
    }

    public void discard(long id) {
        Batch batch = batch(id);
        boolean touched = batch.lines().stream().flatMap(l -> l.postings().stream())
                .anyMatch(p -> p.status() == PostingStatus.POSTED || p.status() == PostingStatus.IN_PROGRESS);
        if (touched) {
            throw new CheckoffException(409, "Money from this batch is already on member accounts, so it cannot be discarded.");
        }
        repository.setBatchStatus(id, BatchStatus.DISCARDED);
    }

    // ---------------- posting ----------------

    /**
     * Posts every allocation not yet posted, one Fineract transaction per member account. Safe to run again: posted
     * lines are skipped, failed ones retried under a new idempotency key, and a posting whose answer was lost is first
     * looked up in Fineract's command log.
     */
    public Batch post(long id, String user) {
        Batch before = batch(id);
        if (!repository.claimForPosting(id, now())) {
            return switch (before.status()) {
                case POSTED -> before; // nothing left to do: posting again changes nothing
                case DISCARDED -> throw new CheckoffException(409, "This batch was discarded.");
                default -> throw new CheckoffException(409, "This batch is being posted right now. Wait a moment and refresh.");
            };
        }
        try {
            long paymentTypeId = fineract.paymentTypeId().orElseThrow(
                    () -> new CheckoffException(409, "Fineract has no 'Check-off' payment type. Ask the administrator to add it."));
            for (Line line : before.lines()) {
                for (Posting p : line.postings()) {
                    if (p.status() != PostingStatus.POSTED) {
                        postOne(before, line, p, paymentTypeId, user);
                    }
                }
            }
        } finally {
            Batch after = batch(id);
            List<Posting> all = after.lines().stream().flatMap(l -> l.postings().stream()).toList();
            BatchStatus status = all.stream().allMatch(p -> p.status() == PostingStatus.POSTED) ? BatchStatus.POSTED
                    : all.stream().allMatch(p -> p.status() == PostingStatus.PENDING) ? BatchStatus.PREVIEWED : BatchStatus.PARTLY_POSTED;
            repository.releasePosting(id, status, now());
        }
        return batch(id);
    }

    @SuppressWarnings({ "checkstyle:IllegalCatch" })
    private void postOne(Batch batch, Line line, Posting p, long paymentTypeId, String user) {
        String note = "Check-off " + batch.employerName() + " " + monthName(batch.month()) + " (" + batch.reference() + ", line "
                + line.lineNo() + ")";
        String key = IDEMPOTENCY_PREFIX + p.receipt() + ":" + p.attempt();
        try {
            if (p.status() == PostingStatus.IN_PROGRESS && p.target() != PostingTarget.SHARES) {
                var done = poster.alreadyProcessed(key);
                if (done.isPresent()) {
                    repository.markPosted(p.id(), done.get().resourceId(), user, now());
                    return;
                }
            }
            repository.markInProgress(p.id());
            CheckoffPoster.Outcome outcome = switch (p.target()) {
                case LOAN -> poster.repayLoan(p.accountId(), batch.remittanceDate(), p.amount(), paymentTypeId, p.receipt(), note, key);
                case SAVINGS -> poster.deposit(p.accountId(), batch.remittanceDate(), p.amount(), paymentTypeId, p.receipt(), note, key);
                case SHARES -> postShares(batch, p, key);
            };
            if (outcome.awaitingApproval()) {
                repository.markUnknown(p.id(), "Waiting for a checker to approve it in Fineract.");
            } else {
                repository.markPosted(p.id(), outcome.resourceId(), user, now());
            }
        } catch (AbstractPlatformException e) {
            repository.markFailed(p.id(), message(e));
        } catch (CheckoffException e) {
            repository.markFailed(p.id(), e.getMessage());
        } catch (DataAccessException e) {
            log.warn("Check-off posting {} got no clear answer", p.receipt(), e);
            repository.markUnknown(p.id(),
                    "No clear answer from Fineract. Post again: anything already on the member's account is found and "
                            + "not posted twice.");
        } catch (RuntimeException e) {
            log.warn("Check-off posting {} failed", p.receipt(), e);
            repository.markFailed(p.id(), e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private CheckoffPoster.Outcome postShares(Batch batch, Posting p, String key) {
        if (p.shares() <= 0) {
            throw new CheckoffException(400, "No whole shares to buy.");
        }
        Long purchase = p.purchaseId();
        if (purchase != null && fineract.purchaseApproved(purchase)) {
            return new CheckoffPoster.Outcome(purchase, false);
        }
        if (purchase == null) {
            purchase = fineract.pendingPurchase(p.accountId(), batch.remittanceDate(), p.shares()).orElse(null);
        }
        if (purchase == null) {
            CheckoffPoster.Outcome applied = poster.applyShares(p.accountId(), batch.remittanceDate(), p.shares(), key + ":apply");
            if (applied.awaitingApproval()) {
                return applied;
            }
            purchase = fineract.pendingPurchase(p.accountId(), batch.remittanceDate(), p.shares()).orElseThrow(
                    () -> new CheckoffException(409, "Fineract took the share purchase but it could not be found to approve."));
        }
        repository.setPurchaseId(p.id(), purchase); // remembered before approval, so a retry approves rather than buys
                                                    // again
        CheckoffPoster.Outcome approved = poster.approveShares(p.accountId(), purchase, key + ":approve");
        return approved.awaitingApproval() ? approved : new CheckoffPoster.Outcome(purchase, false);
    }

    static String message(AbstractPlatformException e) {
        String text = e.getDefaultUserMessage();
        if (e instanceof PlatformApiDataValidationException v && v.getErrors() != null && !v.getErrors().isEmpty()) {
            ApiParameterError first = v.getErrors().get(0);
            String code = first.getUserMessageGlobalisationCode() == null ? "" : first.getUserMessageGlobalisationCode();
            if (code.contains("purchase.transaction.date.cannot.be.before.existing.transactions")) {
                return "Shares cannot be bought on a date before the member's last share purchase. Use a later remittance date.";
            }
            if (code.contains("exceeding.maximum.limit")) {
                return "This purchase would take the member over the most shares the product allows.";
            }
            if (first.getDefaultUserMessage() != null) {
                text = first.getDefaultUserMessage();
            }
        }
        if (text == null) {
            return e.getClass().getSimpleName();
        }
        return text.startsWith("Failed data validation due to: ") ? text.substring("Failed data validation due to: ".length()) : text;
    }

    // ---------------- reconciliation ----------------

    public Reconciliation reconcile(long id) {
        Batch batch = batch(id);
        DemandSchedule schedule = batch.demandScheduleId() == null ? null : repository.findSchedule(batch.demandScheduleId()).orElse(null);
        Map<Long, Line> allocated = new LinkedHashMap<>();
        for (Line l : batch.lines()) {
            if (l.clientId() != null && (l.status() == LineStatus.MATCHED_IN_FULL || l.status() == LineStatus.SHORT_REMITTED
                    || l.status() == LineStatus.OVER_REMITTED)) {
                allocated.putIfAbsent(l.clientId(), l);
            }
        }
        List<ReconciliationRow> rows = new ArrayList<>();
        for (DemandLine d : schedule == null ? List.<DemandLine>of() : schedule.lines()) {
            rows.add(row(d.payrollNumber(), d.memberNumber(), d.memberName(), d.total(), allocated.remove(d.clientId())));
        }
        for (Line l : allocated.values()) {
            rows.add(row(l.payrollNumber(), l.memberNumber(), l.memberName(), BigDecimal.ZERO.setScale(2), l));
        }
        List<UnallocatedLine> unallocated = batch.lines().stream()
                .filter(l -> l.unallocated().signum() > 0 || l.status() == LineStatus.INVALID).map(l -> new UnallocatedLine(l.lineNo(),
                        l.payrollNumber(), l.amount(), l.unallocated(), l.status().name(), l.memberNumber(), l.memberName(), l.note()))
                .toList();
        BigDecimal zero = BigDecimal.ZERO.setScale(2);
        BigDecimal demanded = rows.stream().map(ReconciliationRow::demanded).reduce(zero, BigDecimal::add);
        BigDecimal remitted = rows.stream().map(ReconciliationRow::remitted).reduce(zero, BigDecimal::add);
        return new Reconciliation(view(batch), rows,
                new ReconciliationTotals(demanded, batch.lines().stream().map(Line::amount).reduce(zero, BigDecimal::add), remitted,
                        rows.stream().map(ReconciliationRow::posted).reduce(zero, BigDecimal::add),
                        rows.stream().map(ReconciliationRow::notPosted).reduce(zero, BigDecimal::add),
                        unallocated.stream().map(UnallocatedLine::unallocated).reduce(zero, BigDecimal::add), remitted.subtract(demanded)),
                unallocated);
    }

    private static ReconciliationRow row(String payroll, String memberNo, String name, BigDecimal demanded, Line line) {
        BigDecimal zero = BigDecimal.ZERO.setScale(2);
        BigDecimal remitted = line == null ? zero : line.amount();
        List<Posting> postings = line == null ? List.of() : line.postings();
        BigDecimal posted = postings.stream().filter(p -> p.status() == PostingStatus.POSTED).map(Posting::amount).reduce(zero,
                BigDecimal::add);
        BigDecimal toPost = postings.stream().map(Posting::amount).reduce(zero, BigDecimal::add);
        int cmp = remitted.compareTo(demanded);
        String status = line == null ? "NOT_REMITTED" : cmp == 0 ? "MATCHED_IN_FULL" : cmp < 0 ? "SHORT_REMITTED" : "OVER_REMITTED";
        String postingStatus;
        if (postings.isEmpty()) {
            postingStatus = remitted.signum() > 0 ? "NOT_ALLOCATED" : "";
        } else if (postings.stream().allMatch(p -> p.status() == PostingStatus.POSTED)) {
            postingStatus = "POSTED";
        } else if (postings.stream().anyMatch(p -> p.status() == PostingStatus.FAILED)) {
            postingStatus = "FAILED";
        } else if (postings.stream().anyMatch(p -> p.status() == PostingStatus.POSTED)) {
            postingStatus = "PARTLY_POSTED";
        } else {
            postingStatus = "NOT_POSTED";
        }
        String problem = postings.stream().map(Posting::error).filter(Objects::nonNull).findFirst().orElse(null);
        return new ReconciliationRow(payroll, memberNo == null ? "" : memberNo, name == null ? "" : name, demanded, remitted, posted,
                toPost.subtract(posted), remitted.subtract(demanded), status, postingStatus, problem);
    }

    // ---------------- views ----------------

    public static String monthName(LocalDate month) {
        return month.format(MONTH_NAME);
    }

    public static DemandView view(DemandSchedule s) {
        BigDecimal zero = BigDecimal.ZERO.setScale(2);
        List<DemandLineView> lines = s.lines().stream()
                .map(l -> new DemandLineView(l.clientId(), l.payrollNumber(), l.memberNumber(), l.memberName(), l.deposit(), l.shares(),
                        l.loanInstalments(), l.loanArrears(), l.total(),
                        l.loans().stream()
                                .map(x -> new LoanView(x.loanId(), x.accountNo(), x.product(),
                                        x.disbursedOn() == null ? null : x.disbursedOn().toString(), x.instalment(), x.arrears()))
                                .toList(),
                        l.depositAccountId() == null))
                .toList();
        return new DemandView(s.id(), s.employerId(), s.employerName(), s.employerCode(), s.month().format(MONTH_KEY), monthName(s.month()),
                iso(s.generatedAt()), s.generatedBy(), lines,
                new DemandTotals(lines.size(), sum(lines, DemandLineView::deposit, zero), sum(lines, DemandLineView::shares, zero),
                        sum(lines, DemandLineView::loanInstalments, zero), sum(lines, DemandLineView::loanArrears, zero),
                        sum(lines, DemandLineView::total, zero)));
    }

    public static BatchView view(Batch b) {
        BigDecimal zero = BigDecimal.ZERO.setScale(2);
        List<Posting> postings = b.lines().stream().flatMap(l -> l.postings().stream()).toList();
        Map<String, Integer> byStatus = new TreeMap<>();
        b.lines().forEach(l -> byStatus.merge(l.status().name(), 1, Integer::sum));
        BatchTotals totals = new BatchTotals(b.lines().size(), sum(b.lines(), Line::amount, zero), sum(b.lines(), Line::demanded, zero),
                sum(b.lines(), Line::unallocated, zero), sum(postings, Posting::amount, zero),
                sum(postings.stream().filter(p -> p.status() == PostingStatus.POSTED).toList(), Posting::amount, zero),
                (int) postings.stream().filter(p -> p.status() == PostingStatus.FAILED).count(),
                (int) postings.stream().filter(p -> p.status() != PostingStatus.POSTED).count(), byStatus);
        List<BatchLineView> lines = b
                .lines().stream().map(
                        l -> new BatchLineView(l.id(), l.lineNo(), l.payrollNumber(), l.memberNumber(), l.memberName(), l.amount(),
                                l.demanded(), l.unallocated(), l.status().name(), l.note(),
                                l.allocations().stream()
                                        .map(a -> new AllocationView(a.kind().name(), a.label(), a.accountNo(), a.demanded(), a.amount()))
                                        .toList(),
                                l.postings().stream()
                                        .map(p -> new PostingView(p.target().name(), p.accountNo(), p.amount(), p.shares(), p.receipt(),
                                                p.status().name(), p.fineractTransactionId(), p.error(), iso(p.postedAt())))
                                        .toList()))
                .toList();
        return new BatchView(b.id(), b.reference(), b.employerId(), b.employerName(), b.employerCode(), b.month().format(MONTH_KEY),
                monthName(b.month()), b.remittanceDate().toString(), b.fileName(), iso(b.uploadedAt()), b.uploadedBy(), b.status().name(),
                iso(b.lastPostedAt()), totals, lines);
    }

    private static <T> BigDecimal sum(List<T> items, java.util.function.Function<T, BigDecimal> f, BigDecimal zero) {
        return items.stream().map(f).filter(Objects::nonNull).reduce(zero, BigDecimal::add);
    }

    private static String iso(LocalDateTime t) {
        return t == null ? null : t.atOffset(ZoneOffset.UTC).toString();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
