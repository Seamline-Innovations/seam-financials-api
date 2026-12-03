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
package com.seamline.fineract.sacco.portal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What a member sees of their own accounts, read by JDBC from Fineract's tables and always scoped to the member's
 * client id. Savings accounts are told apart by product short name (BDEP = BOSA deposits, FSAV = FOSA savings), shares
 * come from the SHC share account. Amounts are KES with 2 decimals; dates are yyyy-MM-dd.
 */
public class PortalReader {

    public static final String DEPOSITS = "BDEP";
    public static final String SHARES = "SHC";
    /**
     * Shares a member must hold to be fully paid up (conventions.md: KES 100 x 200; a policy, not a product setting).
     */
    public static final long MINIMUM_SHARES = 200;

    static final int ACTIVE = 300;
    static final int LOAN_SUBMITTED = 100;
    static final int LOAN_APPROVED = 200;
    private static final int SHARE_APPLIED = 100;
    private static final int SHARE_APPROVED = 300;
    private static final int SHARE_PURCHASE = 500;
    private static final int SHARE_REDEEM = 600;
    /**
     * Savings transaction types that add to the balance, and those that take from it; others (holds, transfers) are
     * left out.
     */
    private static final Set<Integer> SAVINGS_CREDITS = Set.of(1, 3, 8);
    private static final Set<Integer> SAVINGS_DEBITS = Set.of(2, 4, 5, 7, 17, 18, 19);
    private static final String SIGNED_AMOUNT = "CASE WHEN t.transaction_type_enum IN (1, 3, 8) THEN t.amount "
            + "WHEN t.transaction_type_enum IN (2, 4, 5, 7, 17, 18, 19) THEN -t.amount ELSE 0 END";
    private static final String SAVINGS = "SELECT s.id, s.account_no, p.name, p.short_name, s.account_balance_derived, s.on_hold_funds_derived, "
            + "s.total_savings_amount_on_hold, s.min_required_balance, s.enforce_min_required_balance FROM m_savings_account s "
            + "JOIN m_savings_product p ON p.id = s.product_id ";
    private static final String LOAN = "SELECT l.id, l.account_no, l.loan_status_id, p.name, p.short_name, l.principal_amount, "
            + "l.principal_disbursed_derived, l.total_outstanding_derived, l.submittedon_date FROM m_loan l "
            + "JOIN m_product_loan p ON p.id = l.product_id ";
    private static final String SCHEDULE = "SELECT installment, duedate, COALESCE(principal_amount, 0) principal, COALESCE(interest_amount, 0) interest, "
            + "COALESCE(fee_charges_amount, 0) + COALESCE(penalty_charges_amount, 0) fees, "
            + "COALESCE(principal_completed_derived, 0) + COALESCE(interest_completed_derived, 0) + COALESCE(fee_charges_completed_derived, 0) "
            + "+ COALESCE(penalty_charges_completed_derived, 0) paid, "
            + "COALESCE(principal_amount, 0) - COALESCE(principal_completed_derived, 0) - COALESCE(principal_writtenoff_derived, 0) "
            + "+ COALESCE(interest_amount, 0) - COALESCE(interest_completed_derived, 0) - COALESCE(interest_waived_derived, 0) "
            + "- COALESCE(interest_writtenoff_derived, 0) + COALESCE(fee_charges_amount, 0) - COALESCE(fee_charges_completed_derived, 0) "
            + "- COALESCE(fee_charges_waived_derived, 0) - COALESCE(fee_charges_writtenoff_derived, 0) + COALESCE(penalty_charges_amount, 0) "
            + "- COALESCE(penalty_charges_completed_derived, 0) - COALESCE(penalty_charges_waived_derived, 0) "
            + "- COALESCE(penalty_charges_writtenoff_derived, 0) outstanding, completed_derived "
            + "FROM m_loan_repayment_schedule WHERE loan_id = ? ORDER BY installment, duedate";

    private final JdbcTemplate jdbc;

    public PortalReader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- ownership

    public Optional<Long> savingsOwner(long accountId) {
        return jdbc.query("SELECT client_id FROM m_savings_account WHERE id = ? AND client_id IS NOT NULL", (rs, i) -> rs.getLong(1),
                accountId).stream().findFirst();
    }

    public Optional<Long> loanOwner(long loanId) {
        return jdbc.query("SELECT client_id FROM m_loan WHERE id = ? AND client_id IS NOT NULL", (rs, i) -> rs.getLong(1), loanId).stream()
                .findFirst();
    }

    // ---------------------------------------------------------------- me

    /** {memberNo, name, firstName, phone (masked but the last 3 digits), office, employer, joinedOn}. */
    public Map<String, Object> me(long clientId) {
        Map<String, Object> m = jdbc
                .query("SELECT c.external_id, c.display_name, c.firstname, c.mobile_no, c.activation_date, o.name office "
                        + "FROM m_client c JOIN m_office o ON o.id = c.office_id WHERE c.id = ?", (rs, i) -> {
                            Map<String, Object> me = new LinkedHashMap<>();
                            me.put("memberNo", rs.getString("external_id"));
                            me.put("name", rs.getString("display_name"));
                            String first = rs.getString("firstname");
                            me.put("firstName", first == null || first.isBlank() ? rs.getString("display_name") : first);
                            me.put("phone", maskPhone(rs.getString("mobile_no")));
                            me.put("office", rs.getString("office"));
                            me.put("employer", null);
                            me.put("joinedOn", date(rs.getObject("activation_date", LocalDate.class)));
                            return me;
                        }, clientId)
                .stream().findFirst().orElseThrow(PortalException::notFound);
        m.put("employer", employer(clientId));
        return m;
    }

    /** The employer from the seam_member_employment datatable; null for members not on check-off. */
    private String employer(long clientId) {
        try {
            return jdbc
                    .query("SELECT cv.code_value FROM seam_member_employment e JOIN m_code_value cv ON cv.id = e.\"Employer_cd_Employer\" "
                            + "WHERE e.client_id = ?", (rs, i) -> rs.getString(1), clientId)
                    .stream().findFirst().orElse(null);
        } catch (DataAccessException e) {
            return null; // datatable not set up on this tenant
        }
    }

    /** Every character but the last three digits hidden: 254712345678 becomes *********678. */
    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String p = phone.trim();
        if (p.length() <= 3) {
            return "*".repeat(p.length());
        }
        return "*".repeat(p.length() - 3) + p.substring(p.length() - 3);
    }

    // ---------------------------------------------------------------- summary

    public Map<String, Object> summary(long clientId, LocalDate today) {
        List<Map<String, Object>> savings = jdbc.query(
                SAVINGS + "WHERE s.client_id = ? AND s.status_enum = ? AND s.deposit_type_enum = 100 " + "ORDER BY s.id",
                (rs, i) -> account(rs), clientId, ACTIVE);
        Map<String, Object> deposits = savings.stream().filter(a -> DEPOSITS.equalsIgnoreCase((String) a.get("shortName"))).findFirst()
                .orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deposits", deposits);
        m.put("savings", savings.stream().filter(a -> a != deposits).toList());
        m.put("shares", shares(clientId));
        m.put("loans", jdbc.query(LOAN + "WHERE l.client_id = ? AND l.loan_status_id = ? ORDER BY l.disbursedon_date, l.id",
                (rs, i) -> loan(rs, today), clientId, ACTIVE));
        m.put("guaranteesGiven", guarantees(clientId));
        m.put("asOf", date(today));
        return m;
    }

    /**
     * Account = {id, accountNo, product, shortName, balance, available}. BOSA deposits are not withdrawable: available
     * 0.
     */
    private static Map<String, Object> account(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> a = new LinkedHashMap<>();
        String shortName = rs.getString("short_name");
        BigDecimal balance = money(rs.getBigDecimal("account_balance_derived"));
        BigDecimal available = BigDecimal.ZERO;
        if (!DEPOSITS.equalsIgnoreCase(shortName)) {
            available = balance.subtract(orZero(rs.getBigDecimal("on_hold_funds_derived")))
                    .subtract(orZero(rs.getBigDecimal("total_savings_amount_on_hold")));
            if (rs.getBoolean("enforce_min_required_balance")) {
                available = available.subtract(orZero(rs.getBigDecimal("min_required_balance")));
            }
        }
        a.put("id", rs.getLong("id"));
        a.put("accountNo", rs.getString("account_no"));
        a.put("product", rs.getString("name"));
        a.put("shortName", shortName);
        a.put("balance", balance);
        a.put("available", money(available.max(BigDecimal.ZERO)));
        return a;
    }

    private Map<String, Object> shares(long clientId) {
        Map<String, Object> m = new LinkedHashMap<>();
        BigDecimal[] price = { null };
        long[] held = { 0 };
        Long[] accountId = { null };
        jdbc.query("SELECT sh.id, p.unit_price, COALESCE((SELECT SUM(CASE WHEN t.type_enum = ? THEN t.total_shares WHEN t.type_enum = ? "
                + "THEN -t.total_shares ELSE 0 END) FROM m_share_account_transactions t WHERE t.account_id = sh.id AND t.is_active = true "
                + "AND t.status_enum = ?), 0) held FROM m_share_account sh JOIN m_share_product p ON p.id = sh.product_id "
                + "WHERE sh.client_id = ? AND sh.status_enum = ? AND p.short_name = ? ORDER BY sh.id LIMIT 1", rs -> {
                    accountId[0] = rs.getLong("id");
                    price[0] = rs.getBigDecimal("unit_price");
                    held[0] = rs.getLong("held");
                }, SHARE_PURCHASE, SHARE_REDEEM, SHARE_APPROVED, clientId, ACTIVE, SHARES);
        BigDecimal unit = price[0] == null ? sharePrice() : price[0];
        m.put("shares", held[0]);
        m.put("value", money(unit.multiply(BigDecimal.valueOf(held[0]))));
        m.put("minimumShares", MINIMUM_SHARES);
        m.put("minimumValue", money(unit.multiply(BigDecimal.valueOf(MINIMUM_SHARES))));
        m.put("accountId", accountId[0]);
        return m;
    }

    private BigDecimal sharePrice() {
        return jdbc.query("SELECT unit_price FROM m_share_product WHERE short_name = ?", (rs, i) -> rs.getBigDecimal(1), SHARES).stream()
                .findFirst().orElse(BigDecimal.valueOf(100));
    }

    /** Guarantee = {loanAccountNo, borrower (first name + initial), amount, loanStatus}, on loans still open. */
    private List<Map<String, Object>> guarantees(long clientId) {
        return jdbc.query("SELECT l.account_no, l.loan_status_id, b.firstname, b.lastname, b.display_name, "
                + "COALESCE((SELECT SUM(f.amount) FROM m_guarantor_funding_details f WHERE f.guarantor_id = g.id), 0) amount "
                + "FROM m_guarantor g JOIN m_loan l ON l.id = g.loan_id JOIN m_client b ON b.id = l.client_id "
                + "WHERE g.type_enum = 1 AND g.entity_id = ? AND g.is_active = true AND l.loan_status_id IN (100, 200, 300) "
                + "ORDER BY l.id", (rs, i) -> {
                    Map<String, Object> g = new LinkedHashMap<>();
                    g.put("loanAccountNo", rs.getString("account_no"));
                    g.put("borrower", shortName(rs.getString("firstname"), rs.getString("lastname"), rs.getString("display_name")));
                    g.put("amount", money(rs.getBigDecimal("amount")));
                    g.put("loanStatus", loanStatus(rs.getInt("loan_status_id")));
                    return g;
                }, clientId);
    }

    static String shortName(String first, String last, String display) {
        if (first == null || first.isBlank()) {
            return display;
        }
        return last == null || last.isBlank() ? first.trim() : first.trim() + " " + Character.toUpperCase(last.trim().charAt(0)) + ".";
    }

    // ---------------------------------------------------------------- loans

    /**
     * Loan = {id, accountNo, product, shortName, principal, outstanding, nextDueDate, nextDueAmount, arrears,
     * daysInArrears, status}.
     */
    private Map<String, Object> loan(java.sql.ResultSet rs, LocalDate today) throws java.sql.SQLException {
        long id = rs.getLong("id");
        int status = rs.getInt("loan_status_id");
        LoanFigures.Figures f = LoanFigures.of(status == ACTIVE ? schedule(id) : List.of(), today);
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", id);
        l.put("accountNo", rs.getString("account_no"));
        l.put("product", rs.getString("name"));
        l.put("shortName", rs.getString("short_name"));
        BigDecimal disbursed = rs.getBigDecimal("principal_disbursed_derived");
        l.put("principal",
                money(status >= ACTIVE && disbursed != null && disbursed.signum() > 0 ? disbursed : rs.getBigDecimal("principal_amount")));
        l.put("outstanding", money(status == ACTIVE ? rs.getBigDecimal("total_outstanding_derived") : BigDecimal.ZERO));
        l.put("nextDueDate", date(f.nextDueDate()));
        l.put("nextDueAmount", f.nextDueAmount());
        l.put("arrears", f.arrears());
        l.put("daysInArrears", f.daysInArrears());
        l.put("status", loanStatus(status));
        return l;
    }

    private List<LoanFigures.Instalment> schedule(long loanId) {
        return jdbc.query(SCHEDULE,
                (rs, i) -> new LoanFigures.Instalment(rs.getInt("installment"), rs.getObject("duedate", LocalDate.class),
                        money(rs.getBigDecimal("principal")), money(rs.getBigDecimal("interest")), money(rs.getBigDecimal("fees")),
                        money(rs.getBigDecimal("paid")), money(rs.getBigDecimal("outstanding")), rs.getBoolean("completed_derived")),
                loanId);
    }

    /** Loan plus schedule, guarantors and transactions; the caller has checked the loan is the member's. */
    public Map<String, Object> loanDetail(long clientId, long loanId, LocalDate today) {
        Map<String, Object> l = jdbc.query(LOAN + "WHERE l.id = ? AND l.client_id = ?", (rs, i) -> loan(rs, today), loanId, clientId)
                .stream().findFirst().orElseThrow(PortalException::notFound);
        LoanFigures.Figures f = LoanFigures.of(schedule(loanId), today);
        List<Map<String, Object>> schedule = new ArrayList<>();
        for (LoanFigures.Line line : f.lines()) {
            LoanFigures.Instalment i = line.instalment();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("n", i.number());
            row.put("dueDate", date(i.dueDate()));
            row.put("principal", i.principal());
            row.put("interest", i.interest());
            row.put("fees", i.fees());
            row.put("total", money(i.total()));
            row.put("paid", i.paid());
            row.put("status", line.status());
            schedule.add(row);
        }
        l.put("schedule", schedule);
        l.put("guarantors", jdbc.query("SELECT g.type_enum, g.firstname gf, g.lastname gl, c.display_name, c.external_id, "
                + "COALESCE((SELECT SUM(f.amount) FROM m_guarantor_funding_details f WHERE f.guarantor_id = g.id), 0) amount "
                + "FROM m_guarantor g LEFT JOIN m_client c ON g.type_enum = 1 AND c.id = g.entity_id WHERE g.loan_id = ? AND g.is_active = true "
                + "ORDER BY g.id", (rs, i) -> {
                    Map<String, Object> g = new LinkedHashMap<>();
                    boolean member = rs.getInt("type_enum") == 1;
                    String external = ((rs.getString("gf") == null ? "" : rs.getString("gf")) + " "
                            + (rs.getString("gl") == null ? "" : rs.getString("gl"))).trim();
                    g.put("name", member ? rs.getString("display_name") : external.isEmpty() ? "Guarantor" : external);
                    g.put("memberNo", member ? rs.getString("external_id") : null);
                    g.put("amount", money(rs.getBigDecimal("amount")));
                    return g;
                }, loanId));
        l.put("transactions", jdbc.query("SELECT t.transaction_date, t.transaction_type_enum, t.amount, d.receipt_number "
                + "FROM m_loan_transaction t LEFT JOIN m_payment_detail d ON d.id = t.payment_detail_id "
                + "WHERE t.loan_id = ? AND t.is_reversed = false AND t.transaction_type_enum IN (1, 2, 4, 5, 6, 8, 9, 16, 17, 20, 23, 28) "
                + "ORDER BY t.transaction_date, t.id", (rs, i) -> {
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("date", date(rs.getObject("transaction_date", LocalDate.class)));
                    t.put("type", loanTransactionType(rs.getInt("transaction_type_enum")));
                    t.put("amount", money(rs.getBigDecimal("amount")));
                    t.put("reference", rs.getString("receipt_number"));
                    return t;
                }, loanId));
        return l;
    }

    /** The member's loans submitted and pending approval, or approved and not yet disbursed. */
    public List<Map<String, Object>> loanRequests(long clientId, LocalDate today) {
        return jdbc.query(LOAN + "WHERE l.client_id = ? AND l.loan_status_id IN (?, ?) ORDER BY l.submittedon_date DESC, l.id DESC",
                (rs, i) -> {
                    Map<String, Object> l = loan(rs, today);
                    l.put("submittedOn", date(rs.getObject("submittedon_date", LocalDate.class)));
                    return l;
                }, clientId, LOAN_SUBMITTED, LOAN_APPROVED);
    }

    static String loanStatus(int status) {
        return switch (status) {
            case 100 -> "Pending approval";
            case 200 -> "Approved";
            case 300 -> "Active";
            case 400 -> "Withdrawn";
            case 500 -> "Rejected";
            case 600 -> "Closed";
            case 601 -> "Written off";
            case 602 -> "Rescheduled";
            case 700 -> "Overpaid";
            default -> "Other";
        };
    }

    static String loanTransactionType(int type) {
        return switch (type) {
            case 1 -> "Disbursement";
            case 2 -> "Repayment";
            case 4 -> "Interest waived";
            case 5 -> "Repayment at disbursement";
            case 6 -> "Written off";
            case 8 -> "Recovery repayment";
            case 9 -> "Charges waived";
            case 16, 20 -> "Refund";
            case 17 -> "Charge paid";
            case 23 -> "Goodwill credit";
            case 28 -> "Down payment";
            default -> "Other";
        };
    }

    // ---------------------------------------------------------------- statements

    /**
     * {account, opening, closing, lines: [{date, description, reference, debit, credit, balance}]}; reversed lines left
     * out.
     */
    public Map<String, Object> savingsStatement(long clientId, long accountId, LocalDate from, LocalDate to) {
        Map<String, Object> account = jdbc
                .query(SAVINGS + "WHERE s.id = ? AND s.client_id = ?", (rs, i) -> account(rs), accountId, clientId).stream().findFirst()
                .orElseThrow(PortalException::notFound);
        BigDecimal opening = money(jdbc.queryForObject("SELECT COALESCE(SUM(" + SIGNED_AMOUNT
                + "), 0) FROM m_savings_account_transaction t "
                + "WHERE t.savings_account_id = ? AND t.is_reversed = false AND COALESCE(t.is_reversal, false) = false AND t.transaction_date < ?",
                BigDecimal.class, accountId, from));
        BigDecimal[] balance = { opening };
        List<Map<String, Object>> lines = new ArrayList<>();
        jdbc.query("SELECT t.transaction_date, t.transaction_type_enum, t.amount, d.receipt_number, pt.value payment_type "
                + "FROM m_savings_account_transaction t LEFT JOIN m_payment_detail d ON d.id = t.payment_detail_id "
                + "LEFT JOIN m_payment_type pt ON pt.id = d.payment_type_id WHERE t.savings_account_id = ? AND t.is_reversed = false "
                + "AND COALESCE(t.is_reversal, false) = false AND t.transaction_date >= ? AND t.transaction_date <= ? "
                + "ORDER BY t.transaction_date, t.id", rs -> {
                    int type = rs.getInt("transaction_type_enum");
                    boolean credit = SAVINGS_CREDITS.contains(type);
                    if (!credit && !SAVINGS_DEBITS.contains(type)) {
                        return;
                    }
                    BigDecimal amount = money(rs.getBigDecimal("amount"));
                    balance[0] = balance[0].add(credit ? amount : amount.negate());
                    Map<String, Object> line = new LinkedHashMap<>();
                    line.put("date", date(rs.getObject("transaction_date", LocalDate.class)));
                    String how = rs.getString("payment_type");
                    String what = savingsTransactionType(type);
                    line.put("description", how == null || how.isBlank() ? what : what + " (" + how + ")");
                    line.put("reference", rs.getString("receipt_number"));
                    line.put("debit", credit ? null : amount);
                    line.put("credit", credit ? amount : null);
                    line.put("balance", balance[0]);
                    lines.add(line);
                }, accountId, from, to);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("account", account);
        m.put("from", date(from));
        m.put("to", date(to));
        m.put("opening", opening);
        m.put("closing", balance[0]);
        m.put("lines", lines);
        return m;
    }

    static String savingsTransactionType(int type) {
        return switch (type) {
            case 1 -> "Deposit";
            case 2 -> "Withdrawal";
            case 3 -> "Interest";
            case 4 -> "Withdrawal fee";
            case 5 -> "Annual fee";
            case 7 -> "Charge";
            case 8 -> "Dividend";
            case 17 -> "Overdraft interest";
            case 18 -> "Withholding tax";
            case 19 -> "Escheat";
            default -> "Other";
        };
    }

    /** {lines: [{date, description, shares, amount}]}: purchases (approved, or awaiting approval) and redemptions. */
    public Map<String, Object> sharesStatement(long clientId) {
        List<Map<String, Object>> lines = jdbc.query("SELECT t.transaction_date, t.type_enum, t.status_enum, t.total_shares, t.amount "
                + "FROM m_share_account_transactions t JOIN m_share_account sh ON sh.id = t.account_id JOIN m_share_product p ON p.id = sh.product_id "
                + "WHERE sh.client_id = ? AND p.short_name = ? AND t.is_active = true AND t.type_enum IN (?, ?) AND t.status_enum IN (?, ?) "
                + "ORDER BY t.transaction_date, t.id", (rs, i) -> {
                    boolean redeem = rs.getInt("type_enum") == SHARE_REDEEM;
                    boolean pending = rs.getInt("status_enum") == SHARE_APPLIED;
                    long shares = rs.getLong("total_shares");
                    BigDecimal amount = money(rs.getBigDecimal("amount"));
                    Map<String, Object> l = new LinkedHashMap<>();
                    l.put("date", date(rs.getObject("transaction_date", LocalDate.class)));
                    l.put("description", redeem ? "Shares redeemed" : pending ? "Shares bought (awaiting approval)" : "Shares bought");
                    l.put("shares", redeem ? -shares : shares);
                    l.put("amount", redeem ? amount.negate() : amount);
                    return l;
                }, clientId, SHARES, SHARE_PURCHASE, SHARE_REDEEM, SHARE_APPROVED, SHARE_APPLIED);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lines", lines);
        return m;
    }

    // ---------------------------------------------------------------- loan products and limits

    /** A loan product as a member may request it through the portal (monthly repayments, one month apart). */
    public record Product(long id, String shortName, String name, BigDecimal minPrincipal, BigDecimal maxPrincipal, int minTerm,
            int maxTerm, BigDecimal annualRate, BigDecimal ratePerPeriod, int repayEvery, int repaymentFrequency, int amortization,
            int interestMethod, int interestCalculationPeriod, String strategyCode) {
    }

    public List<Product> products(LocalDate today) {
        return jdbc.query(
                "SELECT id, short_name, name, min_principal_amount, max_principal_amount, principal_amount, min_number_of_repayments, "
                        + "max_number_of_repayments, number_of_repayments, annual_nominal_interest_rate, nominal_interest_rate_per_period, repay_every, "
                        + "repayment_period_frequency_enum, amortization_method_enum, interest_method_enum, interest_calculated_in_period_enum, "
                        + "loan_transaction_strategy_code FROM m_product_loan WHERE (close_date IS NULL OR close_date >= ?) "
                        + "AND (start_date IS NULL OR start_date <= ?) AND repayment_period_frequency_enum = 2 AND repay_every = 1 ORDER BY id",
                (rs, i) -> {
                    int n = rs.getInt("number_of_repayments");
                    Integer min = rs.getObject("min_number_of_repayments", Integer.class);
                    Integer max = rs.getObject("max_number_of_repayments", Integer.class);
                    BigDecimal maxPrincipal = rs.getBigDecimal("max_principal_amount");
                    return new Product(rs.getLong("id"), rs.getString("short_name"), rs.getString("name"),
                            orZero(rs.getBigDecimal("min_principal_amount")),
                            maxPrincipal == null ? rs.getBigDecimal("principal_amount") : maxPrincipal, min == null || min < 1 ? 1 : min,
                            max == null || max < 1 ? n : max, orZero(rs.getBigDecimal("annual_nominal_interest_rate")),
                            orZero(rs.getBigDecimal("nominal_interest_rate_per_period")), rs.getInt("repay_every"),
                            rs.getInt("repayment_period_frequency_enum"), rs.getInt("amortization_method_enum"),
                            rs.getInt("interest_method_enum"), rs.getInt("interest_calculated_in_period_enum"),
                            rs.getString("loan_transaction_strategy_code"));
                }, today, today);
    }

    /** The member's BOSA deposits balance (all active BDEP accounts). */
    public BigDecimal depositsBalance(long clientId) {
        return orZero(jdbc.queryForObject("SELECT COALESCE(SUM(s.account_balance_derived), 0) FROM m_savings_account s "
                + "JOIN m_savings_product p ON p.id = s.product_id WHERE s.client_id = ? AND s.status_enum = ? AND p.short_name = ?",
                BigDecimal.class, clientId, ACTIVE, DEPOSITS));
    }

    /**
     * What the member owes or has asked for on DEVL: outstanding principal of active loans plus DEVL applications not
     * yet disbursed.
     */
    public BigDecimal developmentOwed(long clientId) {
        return orZero(jdbc.queryForObject(
                "SELECT COALESCE(SUM(CASE WHEN l.loan_status_id = ? THEN COALESCE(l.principal_outstanding_derived, 0) "
                        + "ELSE COALESCE(l.approved_principal, l.principal_amount, 0) END), 0) FROM m_loan l JOIN m_product_loan p ON p.id = l.product_id "
                        + "WHERE l.client_id = ? AND p.short_name = ? AND l.loan_status_id IN (?, ?, ?)",
                BigDecimal.class, ACTIVE, clientId, LoanLimits.DEVELOPMENT, LOAN_SUBMITTED, LOAN_APPROVED, ACTIVE));
    }

    /** [{shortName, name, maxAmount, maxTermMonths, rate, minGuarantors}] with maxAmount for this member. */
    public List<Map<String, Object>> loanProducts(long clientId, LocalDate today) {
        BigDecimal deposits = depositsBalance(clientId);
        BigDecimal owed = developmentOwed(clientId);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Product p : products(today)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("shortName", p.shortName());
            m.put("name", p.name());
            m.put("maxAmount", LoanLimits.maximum(p.shortName(), p.maxPrincipal(), deposits, owed));
            m.put("maxTermMonths", p.maxTerm());
            m.put("rate", p.annualRate().setScale(2, RoundingMode.HALF_UP));
            m.put("minGuarantors", LoanLimits.minimumGuarantors(p.shortName()));
            m.put("minAmount", money(p.minPrincipal()));
            list.add(m);
        }
        return list;
    }

    /**
     * A would-be guarantor: an active member, with their active BOSA deposits account (the guarantee is pledged against
     * it).
     */
    public record Guarantor(long clientId, String memberNo, int status, Long depositsAccountId) {
    }

    public Optional<Guarantor> guarantor(String memberNo) {
        return jdbc.query(
                "SELECT c.id, c.external_id, c.status_enum, (SELECT MIN(s.id) FROM m_savings_account s JOIN m_savings_product p "
                        + "ON p.id = s.product_id WHERE s.client_id = c.id AND s.status_enum = ? AND p.short_name = ?) deposits "
                        + "FROM m_client c WHERE UPPER(c.external_id) = ? ORDER BY c.id LIMIT 1",
                (rs, i) -> new Guarantor(rs.getLong("id"), rs.getString("external_id"), rs.getInt("status_enum"),
                        rs.getObject("deposits", Long.class)),
                ACTIVE, DEPOSITS, memberNo).stream().findFirst();
    }

    public Optional<Map<String, Object>> loanReference(long loanId) {
        return jdbc.query("SELECT account_no, loan_status_id FROM m_loan WHERE id = ?", (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("loanId", loanId);
            m.put("accountNo", rs.getString("account_no"));
            m.put("status", loanStatus(rs.getInt("loan_status_id")));
            return m;
        }, loanId).stream().findFirst();
    }

    // ---------------------------------------------------------------- helpers

    static BigDecimal money(BigDecimal value) {
        return orZero(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }
}
