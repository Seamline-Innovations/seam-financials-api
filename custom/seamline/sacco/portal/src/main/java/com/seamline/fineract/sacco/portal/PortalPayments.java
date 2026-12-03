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

import com.google.gson.JsonObject;
import com.seamline.fineract.sacco.mpesa.LoanInfo;
import com.seamline.fineract.sacco.mpesa.MemberAccounts;
import com.seamline.fineract.sacco.mpesa.MemberDirectory;
import com.seamline.fineract.sacco.mpesa.MemberSummary;
import com.seamline.fineract.sacco.mpesa.MpesaRequestException;
import com.seamline.fineract.sacco.mpesa.MpesaStore;
import com.seamline.fineract.sacco.mpesa.PaymentPrompts;
import com.seamline.fineract.sacco.mpesa.PaymentRequest;
import com.seamline.fineract.sacco.mpesa.ShareInfo;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Member payments by M-Pesa prompt (STK push), sent through the M-Pesa module in-process with its account-number rules:
 * M1001-D (BOSA deposits), M1001-S (FOSA savings), M1001-SH (share capital), L + loan account number (that loan). The
 * module answers the prompt (Daraja callback, status query, or the Simulator) and posts the receipt; the portal records
 * which member started each prompt so only they can follow it.
 */
public class PortalPayments {

    private final MemberDirectory directory;
    private final PaymentPrompts prompts;
    private final MpesaStore mpesa;
    private final PortalReader reader;
    private final PortalAccessStore store;
    private final Clock clock;

    public PortalPayments(MemberDirectory directory, PaymentPrompts prompts, MpesaStore mpesa, PortalReader reader, PortalAccessStore store,
            Clock clock) {
        this.directory = directory;
        this.prompts = prompts;
        this.mpesa = mpesa;
        this.reader = reader;
        this.store = store;
        this.clock = clock;
    }

    /** {target: deposits|savings|shares|loan, loanId?, amount, phone?} to {paymentId, status, message}. */
    public Map<String, Object> pay(long clientId, JsonObject body, String ip) {
        String target = PortalJson.text(body, "target");
        target = target == null ? "" : target.toLowerCase(Locale.ROOT);
        BigDecimal amount = PortalJson.decimal(body, "amount");
        MemberSummary member = directory.findById(clientId).orElseThrow(PortalException::notFound);
        MemberAccounts accounts = directory.accounts(member);
        String number = member.memberNumber();
        String reference = switch (target) {
            case "deposits" -> accounts.deposits().map(d -> number + "-D")
                    .orElseThrow(() -> PortalException.badRequest("You have no BOSA deposits account to pay into."));
            case "savings" -> accounts.fosaSavings().map(s -> number + "-S")
                    .orElseThrow(() -> PortalException.badRequest("You have no FOSA savings account to pay into."));
            case "shares" -> {
                ShareInfo shares = accounts.shares()
                        .orElseThrow(() -> PortalException.badRequest("You have no share capital account to pay into."));
                if (amount != null && shares.unitPrice() != null && shares.unitPrice().signum() > 0
                        && amount.remainder(shares.unitPrice()).signum() != 0) {
                    throw PortalException.badRequest(
                            "Shares are KES " + String.format(Locale.ROOT, "%,.0f", shares.unitPrice()) + " each: pay a multiple of that.");
                }
                yield number + "-SH";
            }
            case "loan" -> {
                Long loanId = PortalJson.whole(body, "loanId");
                if (loanId == null) {
                    throw PortalException.badRequest("Choose the loan to pay.");
                }
                Ownership.require(reader.loanOwner(loanId), clientId);
                LoanInfo loan = accounts.loans().stream().filter(l -> l.id() == loanId).findFirst()
                        .orElseThrow(() -> PortalException.badRequest("That loan is not active, so it cannot take payments."));
                yield "L" + loan.accountNo();
            }
            default -> throw PortalException.badRequest("Choose what to pay: deposits, savings, shares or a loan.");
        };
        PaymentRequest r;
        try {
            r = prompts.send(new PaymentPrompts.PromptCommand(clientId, reference, amount, PortalJson.text(body, "phone"), null),
                    "member portal (" + number + ")");
        } catch (MpesaRequestException e) {
            throw PortalException.badRequest(e.getMessage(), e);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        store.recordPayment(r.getId(), clientId, target, now);
        store.audit(clientId, "payment-prompt", ip, "KES " + r.getAmount().toPlainString() + " to " + reference + ", prompt " + r.getId()
                + (r.isSimulated() ? " (simulated)" : ""), now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paymentId", r.getId());
        m.putAll(view(r));
        return m;
    }

    /** {status: pending|paid|failed|cancelled, receipt?, message}; only for the member's own prompts (else 404). */
    public Map<String, Object> status(long clientId, long paymentId) {
        Ownership.require(store.paymentOwner(paymentId), clientId);
        PaymentRequest r = mpesa.findRequest(paymentId).orElseThrow(PortalException::notFound);
        if (r.getClientId() != clientId) {
            throw PortalException.notFound();
        }
        return view(r);
    }

    static Map<String, Object> view(PaymentRequest r) {
        String status = status(r.getStatus());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        if (r.getReceipt() != null) {
            m.put("receipt", r.getReceipt());
        }
        m.put("message", message(r, status));
        m.put("simulated", r.isSimulated());
        return m;
    }

    static String status(String requestStatus) {
        return switch (requestStatus == null ? "" : requestStatus) {
            case PaymentRequest.PAID -> "paid";
            case PaymentRequest.CANCELLED -> "cancelled";
            case PaymentRequest.FAILED, PaymentRequest.EXPIRED -> "failed";
            default -> "pending";
        };
    }

    private static String message(PaymentRequest r, String status) {
        String amount = "KES " + String.format(Locale.ROOT, "%,.0f", r.getAmount());
        return switch (status) {
            case "paid" -> "Paid " + amount + ". M-Pesa receipt " + r.getReceipt() + "."
                    + (r.isSimulated() ? " (Simulated: no real money moved.)" : "");
            case "cancelled" -> "The M-Pesa prompt was cancelled on the phone. Nothing was paid.";
            case "failed" -> PaymentRequest.EXPIRED.equals(r.getStatus())
                    ? "No answer from the phone. If you did pay, it will show once M-Pesa confirms it."
                    : r.getAnsweredAt() != null && r.getCheckoutRequestId() == null
                            ? "The M-Pesa prompt could not be sent. Try again in a few minutes."
                            : "M-Pesa did not take the payment"
                                    + (r.getResultDescription() == null ? "." : ": " + r.getResultDescription());
            default -> r.isSimulated() ? "Prompt sent (simulated: it completes by itself in a few seconds; no real money moves)."
                    : "Check your phone and enter your M-Pesa PIN to pay " + amount + ".";
        };
    }
}
