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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * Members and their active accounts, read from Fineract's own tables, and the set-up M-Pesa posting needs (payment
 * type, GL accounts).
 */
public class MemberDirectory {

    private static final int ACTIVE = 300;
    /** Share capital product short name (conventions.md). */
    public static final String SHARE_PRODUCT = "SHC";
    private static final String CLIENT = "SELECT c.id, c.external_id, c.display_name, c.mobile_no, c.office_id FROM m_client c ";
    private static final RowMapper<MemberSummary> MEMBER = (rs, i) -> new MemberSummary(rs.getLong("id"), rs.getString("external_id"),
            rs.getString("display_name"), rs.getString("mobile_no"), rs.getLong("office_id"));
    /** What is due and unpaid on instalments that fell due before the business date. */
    private static final String OVERDUE = "SELECT COALESCE(SUM(COALESCE(principal_amount, 0) - COALESCE(principal_completed_derived, 0) "
            + "- COALESCE(principal_writtenoff_derived, 0) + COALESCE(interest_amount, 0) - COALESCE(interest_completed_derived, 0) "
            + "- COALESCE(interest_waived_derived, 0) - COALESCE(interest_writtenoff_derived, 0) + COALESCE(fee_charges_amount, 0) "
            + "- COALESCE(fee_charges_completed_derived, 0) - COALESCE(fee_charges_waived_derived, 0) - COALESCE(fee_charges_writtenoff_derived, 0) "
            + "+ COALESCE(penalty_charges_amount, 0) - COALESCE(penalty_charges_completed_derived, 0) - COALESCE(penalty_charges_waived_derived, 0) "
            + "- COALESCE(penalty_charges_writtenoff_derived, 0)), 0) FROM m_loan_repayment_schedule WHERE loan_id = ? AND duedate < ? "
            + "AND completed_derived = false";

    private final JdbcTemplate jdbc;
    private final MpesaProperties properties;

    public MemberDirectory(JdbcTemplate jdbc, MpesaProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    public Optional<MemberSummary> findByNumber(String memberNumber) {
        return jdbc.query(CLIENT + "WHERE UPPER(c.external_id) = UPPER(?) LIMIT 1", MEMBER, memberNumber).stream().findFirst();
    }

    public Optional<MemberSummary> findById(long clientId) {
        return jdbc.query(CLIENT + "WHERE c.id = ?", MEMBER, clientId).stream().findFirst();
    }

    /** Active members in the office hierarchy given whose name, member number or mobile matches. */
    public List<MemberSummary> search(String query, String officeHierarchy) {
        String q = query == null ? "" : query.trim();
        String hierarchy = (officeHierarchy == null ? "." : officeHierarchy) + "%";
        String join = "JOIN m_office o ON o.id = c.office_id WHERE c.status_enum = 300 AND o.hierarchy LIKE ? ";
        if (q.length() < 2) {
            return jdbc.query(CLIENT + join + "ORDER BY c.external_id NULLS LAST, c.display_name LIMIT 25", MEMBER, hierarchy);
        }
        String like = "%" + q.replace("%", "") + "%";
        return jdbc.query(CLIENT + join + "AND (c.display_name ILIKE ? OR c.external_id ILIKE ? OR c.mobile_no LIKE ?) "
                + "ORDER BY c.external_id NULLS LAST, c.display_name LIMIT 25", MEMBER, hierarchy, like, like, like);
    }

    /** The member's active loans (with overdue amounts at the business date) and active savings accounts. */
    public MemberAccounts accounts(MemberSummary member) {
        LocalDate today = DateUtils.getBusinessLocalDate();
        List<LoanInfo> loans = new ArrayList<>();
        jdbc.query("SELECT l.id, l.account_no, p.name, p.short_name, l.disbursedon_date, l.total_outstanding_derived FROM m_loan l "
                + "JOIN m_product_loan p ON p.id = l.product_id WHERE l.client_id = ? AND l.loan_status_id = ?", rs -> {
                    long id = rs.getLong("id");
                    BigDecimal overdue = jdbc.queryForObject(OVERDUE, BigDecimal.class, id, today);
                    loans.add(new LoanInfo(id, rs.getString("account_no"), rs.getString("name"), rs.getString("short_name"),
                            rs.getObject("disbursedon_date", LocalDate.class), orZero(rs.getBigDecimal("total_outstanding_derived")),
                            orZero(overdue)));
                }, member.clientId(), ACTIVE);
        List<SavingsInfo> savings = jdbc.query("SELECT s.id, s.account_no, p.name, p.short_name FROM m_savings_account s "
                + "JOIN m_savings_product p ON p.id = s.product_id WHERE s.client_id = ? AND s.status_enum = ? AND s.deposit_type_enum = 100 "
                + "ORDER BY s.id",
                (rs, i) -> new SavingsInfo(rs.getLong("id"), rs.getString("account_no"), rs.getString("name"), rs.getString("short_name")),
                member.clientId(), ACTIVE);
        ShareInfo shares = jdbc.query("SELECT sh.id, sh.account_no, p.name, p.unit_price FROM m_share_account sh "
                + "JOIN m_share_product p ON p.id = sh.product_id WHERE sh.client_id = ? AND sh.status_enum = ? AND p.short_name = ? "
                + "ORDER BY sh.id LIMIT 1",
                (rs, i) -> new ShareInfo(rs.getLong("id"), rs.getString("account_no"), rs.getString("name"),
                        rs.getBigDecimal("unit_price")),
                member.clientId(), ACTIVE, SHARE_PRODUCT).stream().findFirst().orElse(null);
        return new MemberAccounts(member.clientId(), member.memberNumber() == null ? "" : member.memberNumber(), member.name(),
                member.officeId(), loans, savings, shares);
    }

    /**
     * The loan and/or savings accounts with this Fineract account number (type LOAN or SAVINGS, or null for either),
     * with their owners. Loans and savings are numbered separately, so plain digits can match one of each: the caller
     * treats more than one as ambiguous.
     */
    public List<AccountOwner> findAccounts(String accountNo, String type) {
        List<AccountOwner> hits = new ArrayList<>();
        if (type == null || AccountReference.LOAN.equals(type)) {
            hits.addAll(jdbc.query("SELECT id, client_id FROM m_loan WHERE account_no = ? AND client_id IS NOT NULL",
                    (rs, i) -> new AccountOwner(rs.getLong("client_id"), rs.getLong("id"), null, AccountReference.LOAN), accountNo));
        }
        if (type == null || AccountReference.SAVINGS.equals(type)) {
            hits.addAll(jdbc.query("SELECT id, client_id FROM m_savings_account WHERE account_no = ? AND client_id IS NOT NULL",
                    (rs, i) -> new AccountOwner(rs.getLong("client_id"), rs.getLong("id"), null, AccountReference.SAVINGS), accountNo));
        }
        List<AccountOwner> owners = new ArrayList<>();
        for (AccountOwner hit : hits) {
            findById(hit.clientId()).ifPresent(m -> owners.add(new AccountOwner(hit.clientId(), hit.accountId(), m, hit.type())));
        }
        return owners;
    }

    /** An account and its owner; {@code type} is LOAN or SAVINGS. */
    public record AccountOwner(long clientId, long accountId, MemberSummary member, String type) {
    }

    /** The places staff can send a member's payment to, in the order offered. */
    public static List<PaymentTarget> targets(MemberAccounts accounts) {
        String n = accounts.memberNumber();
        List<PaymentTarget> list = new ArrayList<>();
        list.add(new PaymentTarget(n, "Default rule: overdue loan instalments first, the rest to BOSA deposits", "default", null, null));
        accounts.deposits().ifPresent(
                d -> list.add(new PaymentTarget(n + "-D", "BOSA deposits (" + d.accountNo() + ")", "deposits", d.id(), d.accountNo())));
        accounts.fosaSavings().ifPresent(
                s -> list.add(new PaymentTarget(n + "-S", "FOSA savings (" + s.accountNo() + ")", "savings", s.id(), s.accountNo())));
        accounts.shares().ifPresent(sh -> list.add(new PaymentTarget(n + "-SH",
                "Share capital (" + sh.accountNo() + ", KES " + String.format(java.util.Locale.ROOT, "%,.0f", sh.unitPrice()) + " a share)",
                "shares", sh.id(), sh.accountNo())));
        for (LoanInfo l : accounts.loansOldestFirst()) {
            String overdue = l.overdue().signum() > 0 ? ", KES " + String.format(java.util.Locale.ROOT, "%,.0f", l.overdue()) + " overdue"
                    : "";
            list.add(new PaymentTarget(
                    "L" + l.accountNo(), l.productName() + " " + l.accountNo() + " (KES "
                            + String.format(java.util.Locale.ROOT, "%,.0f", l.outstanding()) + " outstanding" + overdue + ")",
                    "loan", l.id(), l.accountNo()));
        }
        long depositsId = accounts.deposits().map(SavingsInfo::id).orElse(-1L);
        long fosaId = accounts.fosaSavings().map(SavingsInfo::id).orElse(-1L);
        accounts.savings().stream().filter(s -> s.id() != depositsId && s.id() != fosaId).forEach(s -> list
                .add(new PaymentTarget("S" + s.accountNo(), s.productName() + " " + s.accountNo(), "savings", s.id(), s.accountNo())));
        return list;
    }

    public long paymentTypeId() {
        return jdbc
                .query("SELECT id FROM m_payment_type WHERE LOWER(value) = LOWER(?) ORDER BY id LIMIT 1", (rs, i) -> rs.getLong("id"),
                        properties.getPaymentTypeName())
                .stream().findFirst().orElseThrow(() -> new IllegalStateException("Fineract has no payment type named \""
                        + properties.getPaymentTypeName() + "\": add it under Organisation > Payment Types."));
    }

    /** The share product's unit price for this share account. */
    public BigDecimal shareUnitPrice(long shareAccountId) {
        return jdbc
                .query("SELECT p.unit_price FROM m_share_account sh JOIN m_share_product p ON p.id = sh.product_id WHERE sh.id = ?",
                        (rs, i) -> rs.getBigDecimal(1), shareAccountId)
                .stream().findFirst().orElseThrow(() -> new IllegalStateException("Fineract has no share account " + shareAccountId + "."));
    }

    /**
     * The GL account the share product debits when shares are bought (its "share reference", fund source), or null when
     * the product has no accounting.
     */
    public Long shareFundSourceGlAccountId(long shareAccountId) {
        return jdbc.query(
                "SELECT m.gl_account_id FROM m_share_account sh JOIN acc_product_mapping m ON m.product_id = sh.product_id "
                        + "AND m.product_type = 4 AND m.financial_account_type = 1 WHERE sh.id = ?",
                (rs, i) -> rs.getLong(1), shareAccountId).stream().findFirst().orElse(null);
    }

    public long glAccountId(String glCode) {
        return jdbc.query("SELECT id FROM acc_gl_account WHERE gl_code = ?", (rs, i) -> rs.getLong("id"), glCode).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Fineract has no GL account with code " + glCode + "."));
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
