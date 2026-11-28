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

import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationKind;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.AllocationRow;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Batch;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.BatchStatus;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.DemandLine;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.DemandSchedule;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Line;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LineStatus;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LoanDemand;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Posting;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingStatus;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.PostingTarget;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

/** The check-off module's own tables (seam_checkoff_*), with plain JDBC on the tenant database. */
@Component
@RequiredArgsConstructor
public class CheckoffRepository {

    private final JdbcTemplate jdbc;

    // ---------------- demand schedules ----------------

    public Optional<DemandSchedule> findSchedule(long employerId, LocalDate month) {
        return jdbc.query("select id from seam_checkoff_demand_schedule where employer_id = ? and demand_month = ?",
                (rs, i) -> rs.getLong(1), employerId, Date.valueOf(month)).stream().findFirst().flatMap(this::findSchedule);
    }

    public Optional<DemandSchedule> findSchedule(long id) {
        List<Object[]> heads = jdbc.query("""
                select id, employer_id, employer_code, employer_name, demand_month, generated_at, generated_by
                from seam_checkoff_demand_schedule where id = ?
                """, (rs, i) -> new Object[] { rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                rs.getTimestamp(6).toLocalDateTime(), rs.getString(7) }, id);
        if (heads.isEmpty()) {
            return Optional.empty();
        }
        Object[] h = heads.get(0);
        Map<Long, List<LoanDemand>> loans = new HashMap<>();
        jdbc.query(
                """
                        select dl.line_id, dl.loan_id, dl.account_no, dl.product, dl.disbursed_on, dl.instalment, dl.arrears
                        from seam_checkoff_demand_loan dl join seam_checkoff_demand_line l on l.id = dl.line_id where l.schedule_id = ? order by dl.id
                        """,
                rs -> {
                    Date d = rs.getDate(5);
                    loans.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new LoanDemand(rs.getLong(2), rs.getString(3),
                            rs.getString(4), d == null ? null : d.toLocalDate(), money(rs, 6), money(rs, 7)));
                }, id);
        List<DemandLine> lines = jdbc.query("""
                select id, client_id, payroll_number, member_number, member_name, deposit, deposit_account_id, deposit_account_no, shares,
                       share_account_id, share_account_no, share_price, loan_instalments, loan_arrears, total
                from seam_checkoff_demand_line where schedule_id = ? order by payroll_number, id
                """,
                (rs, i) -> new DemandLine(rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), money(rs, 6), longOrNull(rs, 7),
                        rs.getString(8), money(rs, 9), longOrNull(rs, 10), rs.getString(11), rs.getBigDecimal(12), money(rs, 13),
                        money(rs, 14), money(rs, 15), loans.getOrDefault(rs.getLong(1), List.of())),
                id);
        return Optional.of(new DemandSchedule((Long) h[0], (Long) h[1], (String) h[2], (String) h[3], (LocalDate) h[4],
                (LocalDateTime) h[5], (String) h[6], lines));
    }

    /** Replaces (or creates) the schedule for an employer and month. Call inside a transaction. */
    public long saveSchedule(DemandSchedule s) {
        Optional<Long> existing = jdbc.query("select id from seam_checkoff_demand_schedule where employer_id = ? and demand_month = ?",
                (rs, i) -> rs.getLong(1), s.employerId(), Date.valueOf(s.month())).stream().findFirst();
        long id;
        if (existing.isPresent()) {
            id = existing.get();
            jdbc.update(
                    "delete from seam_checkoff_demand_loan where line_id in (select id from seam_checkoff_demand_line where schedule_id = ?)",
                    id);
            jdbc.update("delete from seam_checkoff_demand_line where schedule_id = ?", id);
            jdbc.update(
                    """
                            update seam_checkoff_demand_schedule set employer_code = ?, employer_name = ?, generated_at = ?, generated_by = ? where id = ?
                            """,
                    s.employerCode(), s.employerName(), Timestamp.valueOf(s.generatedAt()), s.generatedBy(), id);
        } else {
            id = insert(
                    """
                            insert into seam_checkoff_demand_schedule (employer_id, employer_code, employer_name, demand_month, generated_at, generated_by)
                            values (?, ?, ?, ?, ?, ?)
                            """,
                    s.employerId(), s.employerCode(), s.employerName(), Date.valueOf(s.month()), Timestamp.valueOf(s.generatedAt()),
                    s.generatedBy());
        }
        for (DemandLine l : s.lines()) {
            long lineId = insert("""
                    insert into seam_checkoff_demand_line (schedule_id, client_id, payroll_number, member_number, member_name, deposit,
                      deposit_account_id, deposit_account_no, shares, share_account_id, share_account_no, share_price, loan_instalments,
                      loan_arrears, total) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, l.clientId(), l.payrollNumber(), l.memberNumber(), l.memberName(), l.deposit(), l.depositAccountId(),
                    l.depositAccountNo(), l.shares(), l.shareAccountId(), l.shareAccountNo(), l.sharePrice(), l.loanInstalments(),
                    l.loanArrears(), l.total());
            for (LoanDemand loan : l.loans()) {
                insert("""
                        insert into seam_checkoff_demand_loan (line_id, loan_id, account_no, product, disbursed_on, instalment, arrears)
                        values (?, ?, ?, ?, ?, ?, ?)
                        """, lineId, loan.loanId(), loan.accountNo(), loan.product(),
                        loan.disbursedOn() == null ? null : Date.valueOf(loan.disbursedOn()), loan.instalment(), loan.arrears());
            }
        }
        return id;
    }

    public boolean scheduleInUse(long scheduleId) {
        Integer n = jdbc.queryForObject("select count(*) from seam_checkoff_batch where demand_schedule_id = ? and status <> ?",
                Integer.class, scheduleId, BatchStatus.DISCARDED.name());
        return n != null && n > 0;
    }

    // ---------------- batches ----------------

    public int countBatches(long employerId, LocalDate month) {
        Integer n = jdbc.queryForObject("select count(*) from seam_checkoff_batch where employer_id = ? and demand_month = ?",
                Integer.class, employerId, Date.valueOf(month));
        return n == null ? 0 : n;
    }

    public Optional<String> findActiveBatchWithFile(long employerId, String sha256) {
        return jdbc.queryForList("select reference from seam_checkoff_batch where employer_id = ? and file_sha256 = ? and status <> ?",
                String.class, employerId, sha256, BatchStatus.DISCARDED.name()).stream().findFirst();
    }

    /** A new batch, its lines, allocations and postings. Call inside a transaction. */
    @SuppressWarnings("checkstyle:ParameterNumber")
    public long insertBatch(String reference, long employerId, String employerCode, String employerName, LocalDate month,
            LocalDate remittanceDate, Long scheduleId, String fileName, String sha256, LocalDateTime uploadedAt, String uploadedBy,
            List<NewLine> lines) {
        long batchId = insert("""
                insert into seam_checkoff_batch (reference, employer_id, employer_code, employer_name, demand_month, remittance_date,
                  demand_schedule_id, file_name, file_sha256, uploaded_at, uploaded_by, status) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, reference, employerId, employerCode, employerName, Date.valueOf(month), Date.valueOf(remittanceDate), scheduleId,
                fileName, sha256, Timestamp.valueOf(uploadedAt), uploadedBy, BatchStatus.PREVIEWED.name());
        for (NewLine l : lines) {
            long lineId = insert(
                    """
                            insert into seam_checkoff_line (batch_id, line_no, payroll_number, amount, status, client_id, member_number, member_name,
                              demanded, unallocated, note) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    batchId, l.line().lineNo(), l.line().payrollNumber(), l.line().amount(), l.line().status().name(), l.line().clientId(),
                    l.line().memberNumber(), l.line().memberName(), l.line().demanded(), l.line().unallocated(), l.line().note());
            for (AllocationRow a : l.line().allocations()) {
                jdbc.update("""
                        insert into seam_checkoff_allocation (line_id, seq, kind, target, account_id, account_no, label, demanded, amount)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, lineId, a.seq(), a.kind().name(), a.target().name(), a.accountId(), a.accountNo(), a.label(), a.demanded(),
                        a.amount());
            }
            for (Posting p : l.line().postings()) {
                jdbc.update(
                        """
                                insert into seam_checkoff_posting (line_id, seq, target, account_id, account_no, amount, shares, receipt, status, attempt)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
                                """,
                        lineId, p.seq(), p.target().name(), p.accountId(), p.accountNo(), p.amount(), p.shares(), p.receipt(),
                        PostingStatus.PENDING.name());
            }
        }
        return batchId;
    }

    /** A line to insert. */
    public record NewLine(Line line) {
    }

    public Optional<Batch> findBatch(long id) {
        List<Batch> heads = jdbc.query(
                """
                        select id, reference, employer_id, employer_code, employer_name, demand_month, remittance_date, demand_schedule_id, file_name,
                               uploaded_at, uploaded_by, status, last_posted_at from seam_checkoff_batch where id = ?
                        """,
                (rs, i) -> batchHead(rs, List.of()), id);
        if (heads.isEmpty()) {
            return Optional.empty();
        }
        Map<Long, List<AllocationRow>> allocations = new HashMap<>();
        jdbc.query("""
                select a.line_id, a.seq, a.kind, a.target, a.account_id, a.account_no, a.label, a.demanded, a.amount
                from seam_checkoff_allocation a join seam_checkoff_line l on l.id = a.line_id where l.batch_id = ? order by a.line_id, a.seq
                """, rs -> {
            allocations.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new AllocationRow(rs.getInt(2), AllocationKind.valueOf(rs.getString(3)), PostingTarget.valueOf(rs.getString(4)),
                            rs.getLong(5), rs.getString(6), rs.getString(7), money(rs, 8), money(rs, 9)));
        }, id);
        Map<Long, List<Posting>> postings = new HashMap<>();
        jdbc.query("""
                select p.id, p.line_id, p.seq, p.target, p.account_id, p.account_no, p.amount, p.shares, p.receipt, p.status, p.attempt,
                       p.purchase_id, p.fineract_txn_id, p.error, p.posted_at, p.posted_by
                from seam_checkoff_posting p join seam_checkoff_line l on l.id = p.line_id where l.batch_id = ? order by p.line_id, p.seq
                """, rs -> {
            Posting p = posting(rs);
            postings.computeIfAbsent(p.lineId(), k -> new ArrayList<>()).add(p);
        }, id);
        List<Line> lines = jdbc.query("""
                select id, line_no, payroll_number, amount, status, client_id, member_number, member_name, demanded, unallocated, note
                from seam_checkoff_line where batch_id = ? order by line_no
                """,
                (rs, i) -> new Line(rs.getLong(1), rs.getInt(2), rs.getString(3), money(rs, 4), LineStatus.valueOf(rs.getString(5)),
                        longOrNull(rs, 6), rs.getString(7), rs.getString(8), money(rs, 9), money(rs, 10), rs.getString(11),
                        allocations.getOrDefault(rs.getLong(1), List.of()), postings.getOrDefault(rs.getLong(1), List.of())),
                id);
        Batch h = heads.get(0);
        return Optional
                .of(new Batch(h.id(), h.reference(), h.employerId(), h.employerCode(), h.employerName(), h.month(), h.remittanceDate(),
                        h.demandScheduleId(), h.fileName(), h.uploadedAt(), h.uploadedBy(), h.status(), h.lastPostedAt(), lines));
    }

    /**
     * Batches (newest first) with their totals: [batch head, lines, remitted, unallocated, posted, failed postings].
     */
    public List<Object[]> listBatches(Long employerId, int limit) {
        String sql = """
                select b.id, b.reference, b.employer_id, b.employer_code, b.employer_name, b.demand_month, b.remittance_date, b.demand_schedule_id,
                       b.file_name, b.uploaded_at, b.uploaded_by, b.status, b.last_posted_at,
                       (select count(*) from seam_checkoff_line l where l.batch_id = b.id),
                       (select coalesce(sum(l.amount), 0) from seam_checkoff_line l where l.batch_id = b.id),
                       (select coalesce(sum(l.unallocated), 0) from seam_checkoff_line l where l.batch_id = b.id),
                       (select coalesce(sum(p.amount), 0) from seam_checkoff_posting p join seam_checkoff_line l on l.id = p.line_id
                          where l.batch_id = b.id and p.status = 'POSTED'),
                       (select count(*) from seam_checkoff_posting p join seam_checkoff_line l on l.id = p.line_id
                          where l.batch_id = b.id and p.status = 'FAILED')
                from seam_checkoff_batch b
                """
                + (employerId == null ? "" : " where b.employer_id = ?") + " order by b.uploaded_at desc, b.id desc limit " + limit;
        Object[] args = employerId == null ? new Object[0] : new Object[] { employerId };
        return jdbc.query(sql, (rs,
                i) -> new Object[] { batchHead(rs, List.of()), rs.getInt(14), money(rs, 15), money(rs, 16), money(rs, 17), rs.getInt(18) },
                args);
    }

    public void setBatchStatus(long id, BatchStatus status) {
        jdbc.update("update seam_checkoff_batch set status = ? where id = ?", status.name(), id);
    }

    /** Takes the posting lock; false when another run holds it or the batch is posted or discarded. */
    public boolean claimForPosting(long id, LocalDateTime now) {
        return jdbc.update("""
                update seam_checkoff_batch set posting_lock_until = ?, status = ?
                where id = ? and status not in (?, ?) and (posting_lock_until is null or posting_lock_until < ?)
                """, Timestamp.valueOf(now.plusMinutes(10)), BatchStatus.POSTING.name(), id, BatchStatus.POSTED.name(),
                BatchStatus.DISCARDED.name(), Timestamp.valueOf(now)) == 1;
    }

    public void releasePosting(long id, BatchStatus status, LocalDateTime now) {
        jdbc.update("update seam_checkoff_batch set posting_lock_until = null, status = ?, last_posted_at = ? where id = ?", status.name(),
                Timestamp.valueOf(now), id);
    }

    public void markInProgress(long postingId) {
        jdbc.update("update seam_checkoff_posting set status = ?, error = null where id = ?", PostingStatus.IN_PROGRESS.name(), postingId);
    }

    public void setPurchaseId(long postingId, long purchaseId) {
        jdbc.update("update seam_checkoff_posting set purchase_id = ? where id = ?", purchaseId, postingId);
    }

    public void markPosted(long postingId, Long txnId, String user, LocalDateTime now) {
        jdbc.update(
                "update seam_checkoff_posting set status = ?, fineract_txn_id = ?, error = null, posted_at = ?, posted_by = ? where id = ?",
                PostingStatus.POSTED.name(), txnId, Timestamp.valueOf(now), user, postingId);
    }

    /** A definite refusal: the next run retries under a new idempotency key (attempt + 1). */
    public void markFailed(long postingId, String error) {
        jdbc.update("update seam_checkoff_posting set status = ?, error = ?, attempt = attempt + 1, purchase_id = null where id = ?",
                PostingStatus.FAILED.name(), truncate(error, 1000), postingId);
    }

    /**
     * No answer: stays in progress under the same idempotency key, so the next run finds it in Fineract's command log.
     */
    public void markUnknown(long postingId, String error) {
        jdbc.update("update seam_checkoff_posting set error = ? where id = ?", truncate(error, 1000), postingId);
    }

    // ---------------- helpers ----------------

    private static Batch batchHead(ResultSet rs, List<Line> lines) throws SQLException {
        Timestamp lastPosted = rs.getTimestamp(13);
        return new Batch(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getDate(6).toLocalDate(),
                rs.getDate(7).toLocalDate(), longOrNull(rs, 8), rs.getString(9), rs.getTimestamp(10).toLocalDateTime(), rs.getString(11),
                BatchStatus.valueOf(rs.getString(12)), lastPosted == null ? null : lastPosted.toLocalDateTime(), lines);
    }

    private static Posting posting(ResultSet rs) throws SQLException {
        Timestamp postedAt = rs.getTimestamp(15);
        return new Posting(rs.getLong(1), rs.getLong(2), rs.getInt(3), PostingTarget.valueOf(rs.getString(4)), rs.getLong(5),
                rs.getString(6), money(rs, 7), rs.getLong(8), rs.getString(9), PostingStatus.valueOf(rs.getString(10)), rs.getInt(11),
                longOrNull(rs, 12), longOrNull(rs, 13), rs.getString(14), postedAt == null ? null : postedAt.toLocalDateTime(),
                rs.getString(16));
    }

    private long insert(String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, new String[] { "id" });
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) {
                    ps.setNull(i + 1, Types.NULL);
                } else {
                    ps.setObject(i + 1, args[i]);
                }
            }
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey(), "no generated id").longValue();
    }

    static BigDecimal money(ResultSet rs, int column) throws SQLException {
        return CheckoffAllocator.round(rs.getBigDecimal(column));
    }

    private static Long longOrNull(ResultSet rs, int column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
