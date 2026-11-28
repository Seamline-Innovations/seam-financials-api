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
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Employer;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Employment;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.LoanRef;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.Member;
import com.seamline.fineract.sacco.checkoff.CheckoffModel.ShareAccountRef;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.core.service.database.DatabaseSpecificSQLGenerator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Read-only queries on Fineract's own tables for check-off (the tenant database of the current request). Writes never
 * go through here: they go through Fineract's commands (see {@link CheckoffPoster}).
 */
@Component
@RequiredArgsConstructor
public class CheckoffFineractReader {

    public static final String EMPLOYER_CODE = "Employer";
    public static final String EMPLOYMENT_TABLE = "seam_member_employment";
    public static final String DEPOSIT_PRODUCT = "BDEP";
    public static final String SHARE_PRODUCT = "SHC";
    public static final String PAYMENT_TYPE = "Check-off";
    private static final int ACTIVE = 300;
    private static final int SHARE_APPLIED = 100;
    private static final int SHARE_APPROVED = 300;
    private static final int SHARE_PURCHASED = 500;
    private static final int SHARE_REDEEMED = 600;

    private final JdbcTemplate jdbc;
    private final DatabaseSpecificSQLGenerator sqlGenerator;

    private NamedParameterJdbcTemplate named() {
        return new NamedParameterJdbcTemplate(jdbc);
    }

    public List<Employer> employers() {
        return jdbc.query("""
                select cv.id, cv.code_value, cv.code_description, cv.is_active from m_code_value cv join m_code c on c.id = cv.code_id
                where c.code_name = ? order by cv.code_description, cv.code_value
                """, (rs, i) -> new Employer(rs.getLong(1), rs.getString(2), trim(rs.getString(3)), rs.getBoolean(4)), EMPLOYER_CODE);
    }

    /** Every check-off row of seam_member_employment, or only one employer's. */
    public List<Employment> employment(Long employerId) {
        List<String> employerColumns = jdbc.queryForList("""
                select column_name from information_schema.columns where table_name = ? and lower(column_name) like '%employer%'
                """, String.class, EMPLOYMENT_TABLE);
        if (employerColumns.isEmpty()) {
            return List.of();
        }
        String col = sqlGenerator.escape(employerColumns.get(0));
        String sql = "select client_id, " + col + ", payroll_number, monthly_deposit, monthly_shares from " + EMPLOYMENT_TABLE + " where "
                + col + " is not null" + (employerId == null ? "" : " and " + col + " = ?");
        Object[] args = employerId == null ? new Object[0] : new Object[] { employerId };
        return jdbc.query(sql, (rs, i) -> new Employment(rs.getLong(1), rs.getLong(2), trim(rs.getString(3)), nz(rs.getBigDecimal(4)),
                nz(rs.getBigDecimal(5))), args);
    }

    public Map<Long, Member> members(Collection<Long> clientIds) {
        Map<Long, Member> result = new HashMap<>();
        if (clientIds.isEmpty()) {
            return result;
        }
        named().query("select id, external_id, account_no, display_name, status_enum from m_client where id in (:ids)",
                new MapSqlParameterSource("ids", clientIds), rs -> {
                    String externalId = rs.getString(2);
                    result.put(rs.getLong(1),
                            new Member(rs.getLong(1), externalId == null || externalId.isBlank() ? rs.getString(3) : externalId,
                                    nz(rs.getString(4)), rs.getInt(5) == ACTIVE));
                });
        return result;
    }

    public Map<Long, AccountRef> depositAccounts(Collection<Long> clientIds) {
        Map<Long, AccountRef> result = new HashMap<>();
        if (clientIds.isEmpty()) {
            return result;
        }
        named().query("""
                select sa.client_id, sa.id, sa.account_no from m_savings_account sa join m_savings_product sp on sp.id = sa.product_id
                where sp.short_name = :product and sa.status_enum = :active and sa.client_id in (:ids) order by sa.id desc
                """, new MapSqlParameterSource("ids", clientIds).addValue("product", DEPOSIT_PRODUCT).addValue("active", ACTIVE), rs -> {
            result.put(rs.getLong(1), new AccountRef(rs.getLong(2), rs.getString(3)));
        });
        return result;
    }

    public Map<Long, ShareAccountRef> shareAccounts(Collection<Long> clientIds) {
        Map<Long, ShareAccountRef> result = new HashMap<>();
        if (clientIds.isEmpty()) {
            return result;
        }
        named().query(
                """
                        select sh.client_id, sh.id, sh.account_no, p.unit_price,
                          coalesce((select sum(case when t.type_enum = :purchased then t.total_shares when t.type_enum = :redeemed then -t.total_shares
                                                    else 0 end)
                                    from m_share_account_transactions t where t.account_id = sh.id and t.is_active = true and t.status_enum = :approved), 0)
                        from m_share_account sh join m_share_product p on p.id = sh.product_id
                        where p.short_name = :product and sh.status_enum = :active and sh.client_id in (:ids) order by sh.id desc
                        """,
                new MapSqlParameterSource("ids", clientIds).addValue("product", SHARE_PRODUCT).addValue("active", ACTIVE)
                        .addValue("purchased", SHARE_PURCHASED).addValue("redeemed", SHARE_REDEEMED).addValue("approved", SHARE_APPROVED),
                rs -> {
                    result.put(rs.getLong(1), new ShareAccountRef(rs.getLong(2), rs.getString(3), nz(rs.getBigDecimal(4)), rs.getLong(5)));
                });
        return result;
    }

    public Map<Long, List<LoanRef>> activeLoans(Collection<Long> clientIds) {
        Map<Long, List<LoanRef>> result = new HashMap<>();
        if (clientIds.isEmpty()) {
            return result;
        }
        named().query("""
                select l.client_id, l.id, l.account_no, coalesce(p.short_name, p.name), l.disbursedon_date
                from m_loan l join m_product_loan p on p.id = l.product_id
                where l.loan_status_id = :active and l.client_id in (:ids) order by l.disbursedon_date, l.id
                """, new MapSqlParameterSource("ids", clientIds).addValue("active", ACTIVE), rs -> {
            Date disbursed = rs.getDate(5);
            result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new LoanRef(rs.getLong(2), rs.getString(3), rs.getString(4), disbursed == null ? null : disbursed.toLocalDate()));
        });
        return result;
    }

    /**
     * Per loan: what is still owed on instalments falling due in the month ([0]) and on instalments due before it ([1],
     * arrears).
     */
    public Map<Long, BigDecimal[]> loanDemand(Collection<Long> loanIds, LocalDate month) {
        Map<Long, BigDecimal[]> result = new HashMap<>();
        if (loanIds.isEmpty()) {
            return result;
        }
        LocalDate monthEnd = month.plusMonths(1).minusDays(1);
        named().query("""
                select loan_id, duedate,
                  coalesce(principal_amount, 0) - coalesce(principal_completed_derived, 0) - coalesce(principal_writtenoff_derived, 0)
                  + coalesce(interest_amount, 0) - coalesce(interest_completed_derived, 0) - coalesce(interest_waived_derived, 0)
                    - coalesce(interest_writtenoff_derived, 0)
                  + coalesce(fee_charges_amount, 0) - coalesce(fee_charges_completed_derived, 0) - coalesce(fee_charges_waived_derived, 0)
                    - coalesce(fee_charges_writtenoff_derived, 0)
                  + coalesce(penalty_charges_amount, 0) - coalesce(penalty_charges_completed_derived, 0)
                    - coalesce(penalty_charges_waived_derived, 0) - coalesce(penalty_charges_writtenoff_derived, 0)
                from m_loan_repayment_schedule where loan_id in (:ids) and completed_derived = false and duedate <= :monthEnd
                """, new MapSqlParameterSource("ids", loanIds).addValue("monthEnd", Date.valueOf(monthEnd)), rs -> {
            BigDecimal outstanding = nz(rs.getBigDecimal(3));
            if (outstanding.signum() <= 0) {
                return;
            }
            BigDecimal[] demand = result.computeIfAbsent(rs.getLong(1), k -> new BigDecimal[] { BigDecimal.ZERO, BigDecimal.ZERO });
            int slot = rs.getDate(2).toLocalDate().isBefore(month) ? 1 : 0;
            demand[slot] = demand[slot].add(outstanding);
        });
        return result;
    }

    public Optional<Long> paymentTypeId() {
        return jdbc.queryForList("select id from m_payment_type where lower(value) = lower(?) order by id", Long.class, PAYMENT_TYPE)
                .stream().findFirst();
    }

    /** The newest pending (applied, not yet approved) purchase of exactly these shares on this date. */
    public Optional<Long> pendingPurchase(long shareAccountId, LocalDate date, long shares) {
        return jdbc.queryForList("""
                select id from m_share_account_transactions where account_id = ? and transaction_date = ? and total_shares = ?
                and status_enum = ? and type_enum = ? and is_active = true order by id desc
                """, Long.class, shareAccountId, Date.valueOf(date), shares, SHARE_APPLIED, SHARE_PURCHASED).stream().findFirst();
    }

    /** Whether a purchase has been approved. */
    public boolean purchaseApproved(long purchaseId) {
        Integer status = jdbc.queryForList("select status_enum from m_share_account_transactions where id = ?", Integer.class, purchaseId)
                .stream().findFirst().orElse(null);
        return status != null && status == SHARE_APPROVED;
    }

    /** Fineract's command log entry for an idempotency key: [status, result JSON], if any. */
    public Optional<Object[]> commandByIdempotencyKey(String key) {
        return jdbc.query("select status, result, resource_id from m_portfolio_command_source where idempotency_key = ? order by id desc",
                (rs, i) -> new Object[] { rs.getInt(1), rs.getString(2), rs.getObject(3) }, key).stream().findFirst();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static BigDecimal nz(BigDecimal d) {
        return d == null ? BigDecimal.ZERO : d;
    }
}
