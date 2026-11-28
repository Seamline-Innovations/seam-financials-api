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
package com.seamline.fineract.sacco.sasra.service;

import com.seamline.fineract.sacco.sasra.data.SasraInputs;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.DepositPosition;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.GlBalance;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.LoanPosition;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads the returns' inputs straight from the tenant database (Fineract's tenant-routing JdbcTemplate), exactly as at
 * the end of any date on or before today:
 * <ul>
 * <li>GL balances: every posted journal entry dated on or before the date, summed per detail account (reversals are
 * posted as opposite entries, so they net out). Independent of Fineract's running-balance job.</li>
 * <li>Loans: principal outstanding is Fineract's principal balance after the loan's last transaction on or before the
 * date (accrual, amortisation and transfer bookings carry no principal and are skipped). Days in arrears are counted
 * from the oldest instalment that fell due before the date and had not been fully paid by it: Fineract stamps each
 * instalment with the date it was fully paid (obligations_met_on_date) after its own repayment allocation. Instalments
 * in arrears are the number of such instalments.</li>
 * <li>Deposits: each account's running balance after its last transaction on or before the date.</li>
 * </ul>
 * Every query is one statement over the whole book (no per-loan or per-account round trips).
 */
@Repository
@RequiredArgsConstructor
public class SasraReadRepository {

    /**
     * Loan transaction types that do not move principal: accruals, amortisations, transfers, contra, marked for
     * rescheduling, income posting.
     */
    private static final String NON_PRINCIPAL_LOAN_TYPES = "3, 7, 10, 12, 13, 14, 15, 19, 32, 34, 36, 39, 42, 43, 45, 47";

    /** LoanStatus.APPROVED, used by loan reschedule requests for an approved reschedule. */
    private static final int RESCHEDULE_APPROVED = 200;

    private static final String GL_SQL = """
            SELECT a.gl_code, a.name, a.classification_enum,
                   COALESCE(SUM(CASE WHEN je.type_enum = 2 THEN je.amount ELSE 0 END), 0) AS debits,
                   COALESCE(SUM(CASE WHEN je.type_enum = 1 THEN je.amount ELSE 0 END), 0) AS credits
            FROM acc_gl_account a
            LEFT JOIN acc_gl_journal_entry je ON je.account_id = a.id AND je.entry_date <= ?
            WHERE a.account_usage = 1
            GROUP BY a.gl_code, a.name, a.classification_enum
            ORDER BY a.gl_code
            """;

    private static final String UNPAID_INSTALMENT = """
            s.loan_id = l.id AND s.duedate < ?
              AND COALESCE(s.principal_amount, 0) + COALESCE(s.interest_amount, 0) + COALESCE(s.fee_charges_amount, 0)
                  + COALESCE(s.penalty_charges_amount, 0) > 0
              AND ((s.obligations_met_on_date IS NULL AND s.completed_derived = false) OR s.obligations_met_on_date > ?)
            """;

    private static final String LOANS_SQL = """
            SELECT l.id, l.account_no, l.client_id, c.external_id AS member_number, c.display_name, p.short_name, p.name AS product_name,
                   l.disbursedon_date,
                   (SELECT t.outstanding_loan_balance_derived FROM m_loan_transaction t
                     WHERE t.loan_id = l.id AND t.is_reversed = false AND t.transaction_date <= ?
                       AND t.outstanding_loan_balance_derived IS NOT NULL AND t.transaction_type_enum NOT IN (NON_PRINCIPAL_TYPES)
                     ORDER BY t.transaction_date DESC, t.id DESC LIMIT 1) AS outstanding,
                   (SELECT MIN(s.duedate) FROM m_loan_repayment_schedule s WHERE UNPAID_INSTALMENT) AS oldest_unpaid,
                   (SELECT COUNT(*) FROM m_loan_repayment_schedule s WHERE UNPAID_INSTALMENT) AS unpaid_count,
                   CASE WHEN EXISTS (SELECT 1 FROM m_loan_reschedule_request r
                                      WHERE r.loan_id = l.id AND r.status_enum = RESCHEDULE_APPROVED AND r.approved_on_date <= ?)
                          OR EXISTS (SELECT 1 FROM m_loan_transaction rt
                                      WHERE rt.loan_id = l.id AND rt.is_reversed = false AND rt.transaction_type_enum IN (29, 30)
                                        AND rt.transaction_date <= ?)
                        THEN 1 ELSE 0 END AS rescheduled
            FROM m_loan l
            JOIN m_product_loan p ON p.id = l.product_id
            LEFT JOIN m_client c ON c.id = l.client_id
            WHERE l.disbursedon_date IS NOT NULL AND l.disbursedon_date <= ? AND l.loan_status_id >= 300
              AND (l.closedon_date IS NULL OR l.closedon_date > ?)
            ORDER BY l.account_no
            """.replace("NON_PRINCIPAL_TYPES", NON_PRINCIPAL_LOAN_TYPES).replace("UNPAID_INSTALMENT", UNPAID_INSTALMENT)
            .replace("RESCHEDULE_APPROVED", String.valueOf(RESCHEDULE_APPROVED));

    private static final String DEPOSITS_SQL = """
            SELECT sa.id, sa.account_no, sa.client_id, sa.deposit_type_enum, sp.short_name, sp.name AS product_name,
                   (SELECT t.running_balance_derived FROM m_savings_account_transaction t
                     WHERE t.savings_account_id = sa.id AND t.is_reversed = false AND t.running_balance_derived IS NOT NULL
                       AND t.transaction_date <= ?
                     ORDER BY t.transaction_date DESC, t.id DESC LIMIT 1) AS balance
            FROM m_savings_account sa
            JOIN m_savings_product sp ON sp.id = sa.product_id
            WHERE sa.activatedon_date IS NOT NULL AND sa.activatedon_date <= ?
              AND (sa.closedon_date IS NULL OR sa.closedon_date > ?)
            ORDER BY sa.account_no
            """;

    private final JdbcTemplate jdbcTemplate;

    public SasraInputs load(LocalDate asAt) {
        Map<String, GlBalance> gl = glBalances(asAt);
        Map<String, GlBalance> atPriorYearEnd = glBalances(LocalDate.of(asAt.getYear(), 1, 1).minusDays(1));
        BigDecimal totalSurplus = surplus(gl);
        BigDecimal priorYears = surplus(atPriorYearEnd);
        return new SasraInputs(asAt, gl, priorYears, totalSurplus.subtract(priorYears), loans(asAt), deposits(asAt));
    }

    Map<String, GlBalance> glBalances(LocalDate asAt) {
        Map<String, GlBalance> result = new LinkedHashMap<>();
        jdbcTemplate.query(GL_SQL, (ResultSet rs) -> {
            int type = rs.getInt("classification_enum");
            BigDecimal debits = rs.getBigDecimal("debits");
            BigDecimal credits = rs.getBigDecimal("credits");
            BigDecimal natural = type == SasraInputs.ASSET || type == SasraInputs.EXPENSE ? debits.subtract(credits)
                    : credits.subtract(debits);
            String code = rs.getString("gl_code");
            result.put(code, new GlBalance(code, rs.getString("name"), type, natural));
        }, Date.valueOf(asAt));
        return result;
    }

    private static BigDecimal surplus(Map<String, GlBalance> gl) {
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        for (GlBalance b : gl.values()) {
            if (b.type() == SasraInputs.INCOME) {
                income = income.add(b.balance());
            } else if (b.type() == SasraInputs.EXPENSE) {
                expense = expense.add(b.balance());
            }
        }
        return income.subtract(expense);
    }

    private List<LoanPosition> loans(LocalDate asAt) {
        Date d = Date.valueOf(asAt);
        return jdbcTemplate.query(LOANS_SQL, (ResultSet rs, int i) -> loan(rs, asAt), d, d, d, d, d, d, d, d, d).stream()
                .filter(l -> l.outstandingPrincipal().signum() > 0).toList();
    }

    private static LoanPosition loan(ResultSet rs, LocalDate asAt) throws SQLException {
        BigDecimal outstanding = rs.getBigDecimal("outstanding");
        LocalDate oldest = localDate(rs, "oldest_unpaid");
        int days = oldest == null ? 0 : (int) (asAt.toEpochDay() - oldest.toEpochDay());
        long clientId = rs.getLong("client_id");
        Long client = rs.wasNull() ? null : clientId;
        return new LoanPosition(rs.getLong("id"), rs.getString("account_no"), client, nullToEmpty(rs.getString("member_number")),
                nullToEmpty(rs.getString("display_name")), nullToEmpty(rs.getString("short_name")),
                nullToEmpty(rs.getString("product_name")), localDate(rs, "disbursedon_date"),
                outstanding == null ? BigDecimal.ZERO : outstanding, days, rs.getInt("unpaid_count"), oldest,
                rs.getInt("rescheduled") == 1);
    }

    private List<DepositPosition> deposits(LocalDate asAt) {
        Date d = Date.valueOf(asAt);
        return jdbcTemplate.query(DEPOSITS_SQL, (ResultSet rs, int i) -> {
            BigDecimal balance = rs.getBigDecimal("balance");
            long clientId = rs.getLong("client_id");
            Long client = rs.wasNull() ? null : clientId;
            return new DepositPosition(rs.getLong("id"), rs.getString("account_no"), client, nullToEmpty(rs.getString("short_name")),
                    nullToEmpty(rs.getString("product_name")), rs.getInt("deposit_type_enum"), balance == null ? BigDecimal.ZERO : balance);
        }, d, d, d);
    }

    private static LocalDate localDate(ResultSet rs, String column) throws SQLException {
        Date date = rs.getDate(column);
        return date == null ? null : date.toLocalDate();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
