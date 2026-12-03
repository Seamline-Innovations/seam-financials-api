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

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * The portal's own tables (seam_portal_access, seam_portal_session, seam_portal_audit, seam_portal_payment), by JDBC.
 */
public class PortalAccessStore {

    public static final int CLIENT_ACTIVE = 300;

    /** A member as sign-in needs them: member number = client external id. */
    public record Member(long clientId, String memberNo, int status, LocalDate dateOfBirth) {

        public boolean active() {
            return status == CLIENT_ACTIVE;
        }
    }

    public record Access(long clientId, String pinHash, boolean mustChangePin, boolean enabled, int failedAttempts,
            OffsetDateTime lockedUntil, OffsetDateTime lastSignIn, String issuedBy, OffsetDateTime issuedOn) {
    }

    /** A stored session with what deciding on it needs: the access and the member's status. */
    public record SessionRow(long clientId, OffsetDateTime createdAt, OffsetDateTime lastSeenAt, boolean mustChangePin, boolean enabled,
            int clientStatus) {
    }

    private static final String MEMBER = "SELECT id, external_id, status_enum, date_of_birth FROM m_client ";
    private static final RowMapper<Member> MEMBER_ROW = (rs, i) -> new Member(rs.getLong("id"), rs.getString("external_id"),
            rs.getInt("status_enum"), rs.getObject("date_of_birth", LocalDate.class));
    private static final String ACCESS = "SELECT client_id, pin_hash, must_change_pin, enabled, failed_attempts, locked_until, "
            + "last_sign_in, issued_by, issued_on FROM seam_portal_access WHERE client_id = ?";
    private static final RowMapper<Access> ACCESS_ROW = (rs, i) -> new Access(rs.getLong("client_id"), rs.getString("pin_hash"),
            rs.getBoolean("must_change_pin"), rs.getBoolean("enabled"), rs.getInt("failed_attempts"),
            rs.getObject("locked_until", OffsetDateTime.class), rs.getObject("last_sign_in", OffsetDateTime.class),
            rs.getString("issued_by"), rs.getObject("issued_on", OffsetDateTime.class));

    private final JdbcTemplate jdbc;

    public PortalAccessStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** By member number, already normalised (upper case, no spaces). */
    public Optional<Member> memberByNumber(String memberNo) {
        return jdbc.query(MEMBER + "WHERE UPPER(external_id) = ? ORDER BY id LIMIT 1", MEMBER_ROW, memberNo).stream().findFirst();
    }

    public Optional<Member> member(long clientId) {
        return jdbc.query(MEMBER + "WHERE id = ?", MEMBER_ROW, clientId).stream().findFirst();
    }

    /** The office hierarchy of the member's office (".1.2."), for staff data scoping. */
    public Optional<String> officeHierarchy(long clientId) {
        return jdbc.query("SELECT o.hierarchy FROM m_client c JOIN m_office o ON o.id = c.office_id WHERE c.id = ?",
                (rs, i) -> rs.getString(1), clientId).stream().findFirst();
    }

    public Optional<Access> access(long clientId) {
        return jdbc.query(ACCESS, ACCESS_ROW, clientId).stream().findFirst();
    }

    /** The access row locked for update (call inside a transaction). */
    public Optional<Access> lockAccess(long clientId) {
        return jdbc.query(ACCESS + " FOR UPDATE", ACCESS_ROW, clientId).stream().findFirst();
    }

    public void recordFailure(long clientId, LockoutPolicy.Failure failure) {
        jdbc.update("UPDATE seam_portal_access SET failed_attempts = ?, locked_until = COALESCE(?, locked_until) WHERE client_id = ?",
                failure.attempts(), failure.lockedUntil(), clientId);
    }

    public void recordSignIn(long clientId, OffsetDateTime now) {
        jdbc.update("UPDATE seam_portal_access SET failed_attempts = 0, locked_until = NULL, last_sign_in = ? WHERE client_id = ?", now,
                clientId);
    }

    /** The member's own new PIN: no change needed any more, the count of wrong PINs starts again. */
    public void setOwnPin(long clientId, String pinHash) {
        jdbc.update("UPDATE seam_portal_access SET pin_hash = ?, must_change_pin = false, failed_attempts = 0, locked_until = NULL "
                + "WHERE client_id = ?", pinHash, clientId);
    }

    /** A one-time PIN from staff: enabled, unlocked, and the member must set their own PIN at first sign-in. */
    public void issue(long clientId, String pinHash, String issuedBy, OffsetDateTime now) {
        int updated = jdbc
                .update("UPDATE seam_portal_access SET pin_hash = ?, must_change_pin = true, enabled = true, failed_attempts = 0, "
                        + "locked_until = NULL, issued_by = ?, issued_on = ? WHERE client_id = ?", pinHash, issuedBy, now, clientId);
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO seam_portal_access (client_id, pin_hash, must_change_pin, enabled, failed_attempts, issued_by, issued_on) "
                            + "VALUES (?, ?, true, true, 0, ?, ?)",
                    clientId, pinHash, issuedBy, now);
        }
    }

    public void disable(long clientId) {
        jdbc.update("UPDATE seam_portal_access SET enabled = false WHERE client_id = ?", clientId);
    }

    public void insertSession(String tokenHash, long clientId, OffsetDateTime now) {
        jdbc.update("INSERT INTO seam_portal_session (token_hash, client_id, created_at, last_seen_at) VALUES (?, ?, ?, ?)", tokenHash,
                clientId, now, now);
    }

    public Optional<SessionRow> session(String tokenHash) {
        return jdbc.query("SELECT s.client_id, s.created_at, s.last_seen_at, a.must_change_pin, a.enabled, c.status_enum "
                + "FROM seam_portal_session s JOIN seam_portal_access a ON a.client_id = s.client_id JOIN m_client c ON c.id = s.client_id "
                + "WHERE s.token_hash = ?",
                (rs, i) -> new SessionRow(rs.getLong("client_id"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("last_seen_at", OffsetDateTime.class), rs.getBoolean("must_change_pin"), rs.getBoolean("enabled"),
                        rs.getInt("status_enum")),
                tokenHash).stream().findFirst();
    }

    public void touchSession(String tokenHash, OffsetDateTime now) {
        jdbc.update("UPDATE seam_portal_session SET last_seen_at = ? WHERE token_hash = ?", now, tokenHash);
    }

    public void deleteSession(String tokenHash) {
        jdbc.update("DELETE FROM seam_portal_session WHERE token_hash = ?", tokenHash);
    }

    public int deleteSessions(long clientId) {
        return jdbc.update("DELETE FROM seam_portal_session WHERE client_id = ?", clientId);
    }

    public void deleteOtherSessions(long clientId, String keepTokenHash) {
        jdbc.update("DELETE FROM seam_portal_session WHERE client_id = ? AND token_hash <> ?", clientId, keepTokenHash);
    }

    /** Sessions past their idle or absolute limit (housekeeping; they are refused anyway). */
    public int deleteExpiredSessions(OffsetDateTime now) {
        return jdbc.update("DELETE FROM seam_portal_session WHERE last_seen_at <= ? OR created_at <= ?", now.minus(SessionTokens.IDLE),
                now.minus(SessionTokens.MAXIMUM));
    }

    public void audit(Long clientId, String event, String ip, String detail, OffsetDateTime now) {
        jdbc.update("INSERT INTO seam_portal_audit (client_id, event, at, ip, detail) VALUES (?, ?, ?, ?, ?)", clientId, event, now,
                clip(ip, 64), clip(detail, 200));
    }

    public void recordPayment(long paymentRequestId, long clientId, String target, OffsetDateTime now) {
        jdbc.update("INSERT INTO seam_portal_payment (payment_request_id, client_id, target, created_at) VALUES (?, ?, ?, ?)",
                paymentRequestId, clientId, target, now);
    }

    /** The member who started this payment prompt from the portal, if one did. */
    public Optional<Long> paymentOwner(long paymentRequestId) {
        return jdbc
                .query("SELECT client_id FROM seam_portal_payment WHERE payment_request_id = ?", (rs, i) -> rs.getLong(1), paymentRequestId)
                .stream().findFirst();
    }

    static String clip(String text, int length) {
        return text == null || text.length() <= length ? text : text.substring(0, length);
    }
}
