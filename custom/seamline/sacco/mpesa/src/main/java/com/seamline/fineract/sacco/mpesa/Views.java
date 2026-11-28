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

import java.time.temporal.Temporal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON shapes for the staff screens (dates as ISO strings). */
final class Views {

    private Views() {}

    static Object iso(Temporal t) {
        return t == null ? null : t.toString();
    }

    static Map<String, Object> payment(MpesaPayment p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("receipt", p.getReceipt());
        m.put("source", p.getSource());
        m.put("simulated", p.isSimulated());
        m.put("amount", p.getAmount());
        m.put("paidAt", iso(p.getPaidAt()));
        m.put("paidOn", iso(p.getPaidOn()));
        m.put("accountReference", p.getAccountReference());
        m.put("phone", p.getPhone());
        m.put("payerName", p.getPayerName());
        m.put("status", p.getStatus());
        m.put("clientId", p.getClientId());
        m.put("memberNumber", p.getMemberNumber());
        m.put("memberName", p.getMemberName());
        m.put("note", p.getNote());
        m.put("lastError", p.getLastError());
        m.put("attempts", p.getAttempts());
        m.put("receivedAt", iso(p.getReceivedAt()));
        m.put("postedAt", iso(p.getPostedAt()));
        m.put("paymentRequestId", p.getPaymentRequestId());
        m.put("allocatedBy", p.getAllocatedBy());
        m.put("allocatedAt", iso(p.getAllocatedAt()));
        m.put("canAllocate", p.isAllocatable());
        m.put("canRetry", MpesaPayment.FAILED.equals(p.getStatus()));
        m.put("lines", p.getLines().stream().map(Views::line).toList());
        return m;
    }

    static Map<String, Object> line(PostingLine l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", l.getSeq());
        m.put("kind", l.getKind().name());
        m.put("label", l.getLabel());
        m.put("accountNo", l.getAccountNo());
        m.put("accountId", l.getAccountId());
        m.put("amount", l.getAmount());
        m.put("status", l.getStatus());
        m.put("fineractTransactionId", l.getFineractTransactionId());
        m.put("postedBy", l.getPostedBy());
        m.put("postedAt", iso(l.getPostedAt()));
        return m;
    }

    static Map<String, Object> request(PaymentRequest r, String paymentStatus, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("clientId", r.getClientId());
        m.put("memberNumber", r.getMemberNumber());
        m.put("memberName", r.getMemberName());
        m.put("reference", r.getReference());
        m.put("targetLabel", r.getTargetLabel());
        m.put("amount", r.getAmount());
        String masked = Phones.mask(r.getPhone());
        m.put("phone", masked == null ? r.getPhone() : masked);
        m.put("status", r.getStatus());
        m.put("simulated", r.isSimulated());
        m.put("resultCode", r.getResultCode());
        m.put("resultDescription", r.getResultDescription());
        m.put("receipt", r.getReceipt());
        m.put("paymentId", r.getPaymentId());
        m.put("paymentStatus", paymentStatus);
        m.put("note", note);
        m.put("requestedBy", r.getRequestedBy());
        m.put("createdAt", iso(r.getCreatedAt()));
        m.put("answeredAt", iso(r.getAnsweredAt()));
        return m;
    }

    static Map<String, Object> member(MemberSummary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clientId", s.clientId());
        m.put("memberNumber", s.memberNumber());
        m.put("name", s.name());
        m.put("mobile", s.mobile());
        m.put("officeId", s.officeId());
        return m;
    }

    static List<Map<String, Object>> targets(List<PaymentTarget> targets) {
        return targets.stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("reference", t.reference());
            m.put("label", t.label());
            m.put("kind", t.kind());
            m.put("accountId", t.accountId());
            m.put("accountNo", t.accountNo());
            return m;
        }).toList();
    }
}
