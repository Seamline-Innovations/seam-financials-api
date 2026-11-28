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

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * The module's own tables (seam_mpesa_*), through Fineract's tenant-routed JdbcTemplate (joins the caller's
 * transaction).
 */
public class MpesaStore {

    private static final String PAYMENT_COLUMNS = "id, receipt, source, simulated, amount, paid_at, paid_on, account_reference, phone, payer_name, "
            + "short_code, status, planned, client_id, member_number, member_name, note, last_error, attempts, next_attempt_at, received_at, "
            + "posted_at, payment_request_id, allocated_reference, allocated_by, allocated_at";

    private final JdbcTemplate jdbc;

    public MpesaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- payments

    /** Inserts the payment; returns false (and inserts nothing) when its receipt is already stored. */
    public boolean insertPayment(MpesaPayment p) {
        KeyHolder keys = new GeneratedKeyHolder();
        int rows = jdbc.update(c -> {
            var ps = c.prepareStatement(
                    "INSERT INTO seam_mpesa_payment (receipt, source, simulated, amount, paid_at, paid_on, account_reference, phone, "
                            + "payer_name, short_code, status, planned, attempts, received_at, payment_request_id) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, false, 0, ?, ?) ON CONFLICT (receipt) DO NOTHING",
                    new String[] { "id" });
            ps.setString(1, p.getReceipt());
            ps.setString(2, p.getSource());
            ps.setBoolean(3, p.isSimulated());
            ps.setBigDecimal(4, p.getAmount());
            ps.setObject(5, p.getPaidAt());
            ps.setObject(6, p.getPaidOn());
            ps.setString(7, p.getAccountReference());
            ps.setString(8, p.getPhone());
            ps.setString(9, p.getPayerName());
            ps.setString(10, p.getShortCode());
            ps.setString(11, p.getStatus());
            ps.setObject(12, p.getReceivedAt());
            ps.setObject(13, p.getPaymentRequestId());
            return ps;
        }, keys);
        if (rows == 1 && keys.getKey() != null) {
            p.setId(keys.getKey().longValue());
        }
        return rows == 1;
    }

    public Optional<MpesaPayment> findByReceipt(String receipt) {
        return jdbc.query("SELECT " + PAYMENT_COLUMNS + " FROM seam_mpesa_payment WHERE receipt = ?", PAYMENT, receipt).stream().findFirst()
                .map(this::withLines);
    }

    public Optional<MpesaPayment> find(long id) {
        return jdbc.query("SELECT " + PAYMENT_COLUMNS + " FROM seam_mpesa_payment WHERE id = ?", PAYMENT, id).stream().findFirst()
                .map(this::withLines);
    }

    /**
     * Locks the payment for posting when it is in one of the states given; empty when it is not, or another worker
     * holds it.
     */
    public Optional<MpesaPayment> lockForPosting(long id, List<String> statuses) {
        String in = statuses.stream().map(s -> "?").collect(Collectors.joining(","));
        List<Object> args = new ArrayList<>();
        args.add(id);
        args.addAll(statuses);
        return jdbc.query(
                "SELECT " + PAYMENT_COLUMNS + " FROM seam_mpesa_payment WHERE id = ? AND status IN (" + in + ") FOR UPDATE SKIP LOCKED",
                PAYMENT, args.toArray()).stream().findFirst().map(this::withLines);
    }

    public void updatePayment(MpesaPayment p) {
        jdbc.update(
                "UPDATE seam_mpesa_payment SET status = ?, planned = ?, client_id = ?, member_number = ?, member_name = ?, note = ?, last_error = ?, "
                        + "attempts = ?, next_attempt_at = ?, posted_at = ?, allocated_reference = ?, allocated_by = ?, allocated_at = ? WHERE id = ?",
                p.getStatus(), p.isPlanned(), p.getClientId(), p.getMemberNumber(), p.getMemberName(), clip(p.getNote(), 500),
                clip(p.getLastError(), 1000), p.getAttempts(), p.getNextAttemptAt(), p.getPostedAt(), p.getAllocatedReference(),
                p.getAllocatedBy(), p.getAllocatedAt(), p.getId());
    }

    /** Recorded outside the failed transaction: the attempt, its error and when to try again. */
    public void markFailed(long id, String error, OffsetDateTime nextAttemptAt) {
        jdbc.update(
                "UPDATE seam_mpesa_payment SET status = 'FAILED', last_error = ?, attempts = attempts + 1, next_attempt_at = ? WHERE id = ? "
                        + "AND status <> 'POSTED'",
                clip(error, 1000), nextAttemptAt, id);
    }

    public void insertLine(PostingLine l) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(c -> {
            var ps = c.prepareStatement(
                    "INSERT INTO seam_mpesa_posting_line (payment_id, seq, kind, account_id, account_no, label, amount, status) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[] { "id" });
            ps.setLong(1, l.getPaymentId());
            ps.setInt(2, l.getSeq());
            ps.setString(3, l.getKind().name());
            ps.setObject(4, l.getAccountId());
            ps.setString(5, l.getAccountNo());
            ps.setString(6, clip(l.getLabel(), 200));
            ps.setBigDecimal(7, l.getAmount());
            ps.setString(8, l.getStatus());
            return ps;
        }, keys);
        l.setId(keys.getKey() == null ? null : keys.getKey().longValue());
    }

    public void markLinePosted(PostingLine l) {
        jdbc.update(
                "UPDATE seam_mpesa_posting_line SET status = 'POSTED', fineract_transaction_id = ?, posted_at = ?, posted_by = ? WHERE id = ?",
                clip(l.getFineractTransactionId(), 50), l.getPostedAt(), clip(l.getPostedBy(), 100), l.getId());
    }

    public void deletePendingLines(long paymentId, LineKind kind) {
        jdbc.update("DELETE FROM seam_mpesa_posting_line WHERE payment_id = ? AND kind = ? AND status = 'PENDING'", paymentId, kind.name());
    }

    /** Payments for the lists, newest first. */
    public List<MpesaPayment> listPayments(List<String> statuses, String source, LocalDate from, LocalDate to, String member, int limit) {
        StringBuilder sql = new StringBuilder("SELECT " + PAYMENT_COLUMNS + " FROM seam_mpesa_payment WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (statuses != null && !statuses.isEmpty()) {
            sql.append(" AND status IN (").append(statuses.stream().map(s -> "?").collect(Collectors.joining(","))).append(')');
            args.addAll(statuses);
        }
        if (source != null && !source.isBlank()) {
            sql.append(" AND source = ?");
            args.add(source);
        }
        if (from != null) {
            sql.append(" AND paid_on >= ?");
            args.add(from);
        }
        if (to != null) {
            sql.append(" AND paid_on <= ?");
            args.add(to);
        }
        if (member != null && !member.isBlank()) {
            String like = "%" + member.trim().replace("%", "") + "%";
            sql.append(" AND (member_number ILIKE ? OR member_name ILIKE ? OR account_reference ILIKE ? OR receipt ILIKE ?)");
            args.addAll(List.of(like, like, like, like));
        }
        sql.append(" ORDER BY paid_at DESC, id DESC LIMIT ?");
        args.add(limit);
        List<MpesaPayment> payments = jdbc.query(sql.toString(), PAYMENT, args.toArray());
        attachLines(payments);
        return payments;
    }

    /**
     * Payments a worker should post now: received but never posted (the request that stored it stopped), or failed and
     * due again.
     */
    public List<Long> duePayments(OffsetDateTime receivedBefore, OffsetDateTime now, int maxAttempts) {
        return jdbc.queryForList(
                "SELECT id FROM seam_mpesa_payment WHERE (status = 'RECEIVED' AND received_at < ?) OR (status = 'FAILED' "
                        + "AND allocated_by IS NULL AND attempts < ? AND next_attempt_at <= ?) ORDER BY received_at LIMIT 20",
                Long.class, receivedBefore, maxAttempts, now);
    }

    public List<Map<String, Object>> totalsByStatus(LocalDate day) {
        return jdbc.queryForList(
                "SELECT status, COUNT(*) AS n, COALESCE(SUM(amount), 0) AS amount FROM seam_mpesa_payment WHERE paid_on = ? GROUP BY status",
                day);
    }

    public Map<String, Object> totalsFor(String status) {
        return jdbc.queryForMap("SELECT COUNT(*) AS n, COALESCE(SUM(amount), 0) AS amount FROM seam_mpesa_payment WHERE status = ?",
                status);
    }

    private MpesaPayment withLines(MpesaPayment p) {
        attachLines(List.of(p));
        return p;
    }

    private void attachLines(List<MpesaPayment> payments) {
        if (payments.isEmpty()) {
            return;
        }
        Map<Long, MpesaPayment> byId = payments.stream().collect(Collectors.toMap(MpesaPayment::getId, p -> p));
        String in = payments.stream().map(p -> "?").collect(Collectors.joining(","));
        jdbc.query(
                "SELECT id, payment_id, seq, kind, account_id, account_no, label, amount, status, fineract_transaction_id, posted_at, posted_by "
                        + "FROM seam_mpesa_posting_line WHERE payment_id IN (" + in + ") ORDER BY payment_id, seq",
                LINE, byId.keySet().toArray()).forEach(l -> byId.get(l.getPaymentId()).getLines().add(l));
    }

    // ---- payment requests

    public void insertRequest(PaymentRequest r) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(c -> {
            var ps = c.prepareStatement(
                    "INSERT INTO seam_mpesa_payment_request (client_id, member_number, member_name, reference, target_label, amount, "
                            + "phone, status, simulated, simulated_outcome, requested_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[] { "id" });
            ps.setLong(1, r.getClientId());
            ps.setString(2, r.getMemberNumber());
            ps.setString(3, clip(r.getMemberName(), 200));
            ps.setString(4, r.getReference());
            ps.setString(5, clip(r.getTargetLabel(), 200));
            ps.setBigDecimal(6, r.getAmount());
            ps.setString(7, r.getPhone());
            ps.setString(8, r.getStatus());
            ps.setBoolean(9, r.isSimulated());
            ps.setString(10, r.getSimulatedOutcome());
            ps.setString(11, clip(r.getRequestedBy(), 100));
            ps.setObject(12, r.getCreatedAt());
            return ps;
        }, keys);
        r.setId(keys.getKey() == null ? null : keys.getKey().longValue());
    }

    public void updateRequest(PaymentRequest r) {
        jdbc.update("UPDATE seam_mpesa_payment_request SET status = ?, merchant_request_id = ?, checkout_request_id = ?, result_code = ?, "
                + "result_description = ?, receipt = ?, paid_amount = ?, paid_at = ?, payment_id = ?, answered_at = ?, last_queried_at = ? WHERE id = ?",
                r.getStatus(), r.getMerchantRequestId(), r.getCheckoutRequestId(), clip(r.getResultCode(), 20),
                clip(r.getResultDescription(), 300), r.getReceipt(), r.getPaidAmount(), r.getPaidAt(), r.getPaymentId(), r.getAnsweredAt(),
                r.getLastQueriedAt(), r.getId());
    }

    public Optional<PaymentRequest> findRequest(long id) {
        return jdbc.query("SELECT * FROM seam_mpesa_payment_request WHERE id = ?", REQUEST, id).stream().findFirst();
    }

    /** The prompt, locked so one answer at a time is recorded. */
    public Optional<PaymentRequest> lockRequestByCheckout(String checkoutRequestId) {
        return jdbc.query("SELECT * FROM seam_mpesa_payment_request WHERE checkout_request_id = ? FOR UPDATE", REQUEST, checkoutRequestId)
                .stream().findFirst();
    }

    public List<PaymentRequest> listRequests(String status, int limit) {
        return status == null || status.isBlank()
                ? jdbc.query("SELECT * FROM seam_mpesa_payment_request ORDER BY created_at DESC LIMIT ?", REQUEST, limit)
                : jdbc.query("SELECT * FROM seam_mpesa_payment_request WHERE status = ? ORDER BY created_at DESC LIMIT ?", REQUEST, status,
                        limit);
    }

    public List<PaymentRequest> simulatedDue(OffsetDateTime createdBefore) {
        return jdbc.query("SELECT * FROM seam_mpesa_payment_request WHERE simulated = true AND status = 'WAITING' AND receipt IS NULL "
                + "AND created_at <= ? ORDER BY created_at LIMIT 20", REQUEST, createdBefore);
    }

    public List<PaymentRequest> waitingToQuery(OffsetDateTime createdBefore, OffsetDateTime queriedBefore) {
        return jdbc.query(
                "SELECT * FROM seam_mpesa_payment_request WHERE simulated = false AND status = 'WAITING' AND created_at < ? "
                        + "AND (last_queried_at IS NULL OR last_queried_at < ?) ORDER BY COALESCE(last_queried_at, created_at) LIMIT 10",
                REQUEST, createdBefore, queriedBefore);
    }

    /** Paid prompts whose receipt was recorded but not stored as a payment (the process stopped in between). */
    public List<PaymentRequest> paidWithoutPayment(OffsetDateTime answeredBefore) {
        return jdbc.query("SELECT * FROM seam_mpesa_payment_request WHERE status = 'PAID' AND receipt IS NOT NULL AND payment_id IS NULL "
                + "AND answered_at < ? LIMIT 20", REQUEST, answeredBefore);
    }

    public Map<Long, String> paymentStatuses(List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String in = ids.stream().map(i -> "?").collect(Collectors.joining(","));
        return jdbc.queryForList("SELECT id, status FROM seam_mpesa_payment WHERE id IN (" + in + ")", ids.toArray()).stream()
                .collect(Collectors.toMap(m -> ((Number) m.get("id")).longValue(), m -> (String) m.get("status")));
    }

    static String clip(String text, int length) {
        return text == null || text.length() <= length ? text : text.substring(0, length);
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static final RowMapper<MpesaPayment> PAYMENT = (rs, i) -> {
        MpesaPayment p = new MpesaPayment();
        p.setId(rs.getLong("id"));
        p.setReceipt(rs.getString("receipt"));
        p.setSource(rs.getString("source"));
        p.setSimulated(rs.getBoolean("simulated"));
        p.setAmount(rs.getBigDecimal("amount"));
        p.setPaidAt(rs.getObject("paid_at", OffsetDateTime.class));
        p.setPaidOn(rs.getObject("paid_on", LocalDate.class));
        p.setAccountReference(rs.getString("account_reference"));
        p.setPhone(rs.getString("phone"));
        p.setPayerName(rs.getString("payer_name"));
        p.setShortCode(rs.getString("short_code"));
        p.setStatus(rs.getString("status"));
        p.setPlanned(rs.getBoolean("planned"));
        p.setClientId(longOrNull(rs, "client_id"));
        p.setMemberNumber(rs.getString("member_number"));
        p.setMemberName(rs.getString("member_name"));
        p.setNote(rs.getString("note"));
        p.setLastError(rs.getString("last_error"));
        p.setAttempts(rs.getInt("attempts"));
        p.setNextAttemptAt(rs.getObject("next_attempt_at", OffsetDateTime.class));
        p.setReceivedAt(rs.getObject("received_at", OffsetDateTime.class));
        p.setPostedAt(rs.getObject("posted_at", OffsetDateTime.class));
        p.setPaymentRequestId(longOrNull(rs, "payment_request_id"));
        p.setAllocatedReference(rs.getString("allocated_reference"));
        p.setAllocatedBy(rs.getString("allocated_by"));
        p.setAllocatedAt(rs.getObject("allocated_at", OffsetDateTime.class));
        return p;
    };

    private static final RowMapper<PostingLine> LINE = (rs, i) -> {
        PostingLine l = new PostingLine();
        l.setId(rs.getLong("id"));
        l.setPaymentId(rs.getLong("payment_id"));
        l.setSeq(rs.getInt("seq"));
        l.setKind(LineKind.valueOf(rs.getString("kind")));
        l.setAccountId(longOrNull(rs, "account_id"));
        l.setAccountNo(rs.getString("account_no"));
        l.setLabel(rs.getString("label"));
        l.setAmount(rs.getBigDecimal("amount"));
        l.setStatus(rs.getString("status"));
        l.setFineractTransactionId(rs.getString("fineract_transaction_id"));
        l.setPostedAt(rs.getObject("posted_at", OffsetDateTime.class));
        l.setPostedBy(rs.getString("posted_by"));
        return l;
    };

    private static final RowMapper<PaymentRequest> REQUEST = (rs, i) -> {
        PaymentRequest r = new PaymentRequest();
        r.setId(rs.getLong("id"));
        r.setClientId(rs.getLong("client_id"));
        r.setMemberNumber(rs.getString("member_number"));
        r.setMemberName(rs.getString("member_name"));
        r.setReference(rs.getString("reference"));
        r.setTargetLabel(rs.getString("target_label"));
        r.setAmount(rs.getBigDecimal("amount"));
        r.setPhone(rs.getString("phone"));
        r.setStatus(rs.getString("status"));
        r.setSimulated(rs.getBoolean("simulated"));
        r.setSimulatedOutcome(rs.getString("simulated_outcome"));
        r.setMerchantRequestId(rs.getString("merchant_request_id"));
        r.setCheckoutRequestId(rs.getString("checkout_request_id"));
        r.setResultCode(rs.getString("result_code"));
        r.setResultDescription(rs.getString("result_description"));
        r.setReceipt(rs.getString("receipt"));
        r.setPaidAmount(rs.getBigDecimal("paid_amount"));
        r.setPaidAt(rs.getObject("paid_at", OffsetDateTime.class));
        r.setPaymentId(longOrNull(rs, "payment_id"));
        r.setRequestedBy(rs.getString("requested_by"));
        r.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
        r.setAnsweredAt(rs.getObject("answered_at", OffsetDateTime.class));
        r.setLastQueriedAt(rs.getObject("last_queried_at", OffsetDateTime.class));
        return r;
    };
}
