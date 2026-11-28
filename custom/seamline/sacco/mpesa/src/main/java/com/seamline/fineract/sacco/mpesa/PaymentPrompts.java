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
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Payment prompts (STK push): sent from a staff screen, answered by the phone (callback), the status query, or the
 * simulator.
 */
@Slf4j
public class PaymentPrompts {

    static final String PAID = "0";
    static final String CANCELLED_BY_USER = "1032";
    private static final String RECEIPT_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MpesaStore store;
    private final MemberDirectory directory;
    private final PaymentPoster poster;
    private final DarajaClient daraja;
    private final TransactionTemplate newTransaction;
    private final MpesaProperties properties;
    private final Clock clock;

    public PaymentPrompts(MpesaStore store, MemberDirectory directory, PaymentPoster poster, DarajaClient daraja,
            TransactionTemplate newTransaction, MpesaProperties properties, Clock clock) {
        this.store = store;
        this.directory = directory;
        this.poster = poster;
        this.daraja = daraja;
        this.newTransaction = newTransaction;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * A simulated receipt: SIM + 7 letters and digits (10 characters, like a real one), plainly simulated wherever it
     * is read.
     */
    public static String newSimulatedReceipt() {
        StringBuilder b = new StringBuilder("SIM");
        for (int i = 0; i < 7; i++) {
            b.append(RECEIPT_ALPHABET.charAt(RANDOM.nextInt(RECEIPT_ALPHABET.length())));
        }
        return b.toString();
    }

    public record PromptCommand(Long clientId, String reference, BigDecimal amount, String phone, String simulateOutcome) {
    }

    public PaymentRequest send(PromptCommand command, String actor) {
        if (command.clientId() == null) {
            throw new MpesaRequestException("Pick the member.");
        }
        BigDecimal amount = command.amount();
        if (amount == null || amount.compareTo(BigDecimal.ONE) < 0 || amount.compareTo(BigDecimal.valueOf(250_000)) > 0
                || amount.stripTrailingZeros().scale() > 0) {
            throw new MpesaRequestException("Enter a whole-shilling amount between KES 1 and KES 250,000.");
        }
        MemberSummary member = directory.findById(command.clientId()).orElseThrow(() -> new MpesaRequestException("No such member."));
        PaymentTarget target = MemberDirectory.targets(directory.accounts(member)).stream()
                .filter(t -> t.reference().equalsIgnoreCase(command.reference() == null ? "" : command.reference())).findFirst()
                .orElseThrow(() -> new MpesaRequestException("Pick where the money goes from the member's accounts."));
        String phone = Phones.normalise(command.phone() == null || command.phone().isBlank() ? member.mobile() : command.phone());
        if (phone == null) {
            throw new MpesaRequestException("Enter a Safaricom number such as 0712 345 678.");
        }
        boolean simulator = properties.getMode() == MpesaMode.SIMULATOR;
        PaymentRequest r = new PaymentRequest();
        r.setClientId(member.clientId());
        r.setMemberNumber(member.memberNumber());
        r.setMemberName(member.name());
        r.setReference(target.reference());
        r.setTargetLabel(target.label());
        r.setAmount(amount);
        r.setPhone(phone);
        r.setStatus(PaymentRequest.SENDING);
        r.setSimulated(simulator);
        r.setSimulatedOutcome(simulator ? outcome(command.simulateOutcome()) : null);
        r.setRequestedBy(actor);
        r.setCreatedAt(OffsetDateTime.now(clock));
        newTransaction.executeWithoutResult(s -> store.insertRequest(r));
        if (simulator) {
            // Answered by the background worker after a few seconds, as a phone would.
            r.setCheckoutRequestId("SIM-" + r.getId() + "-" + newSimulatedReceipt());
            r.setStatus(PaymentRequest.WAITING);
        } else {
            try {
                DarajaClient.StkAccepted accepted = daraja.stkPush(phone, amount, target.reference(), "SACCO payment");
                r.setMerchantRequestId(accepted.merchantRequestId());
                r.setCheckoutRequestId(accepted.checkoutRequestId());
                r.setStatus(PaymentRequest.WAITING);
            } catch (DarajaException e) {
                r.setStatus(PaymentRequest.FAILED);
                r.setResultCode(e.getCode());
                r.setResultDescription(DarajaException.TIMED_OUT.equals(e.getCode())
                        ? "M-Pesa did not answer in time and the prompt may have reached the phone: check the member's SMS before prompting again."
                        : DarajaException.CREDENTIALS_REFUSED.equals(e.getCode())
                                ? "M-Pesa prompts are not available right now (Daraja refused our credentials). Take the payment by paybill."
                                : e.getMessage());
                r.setAnsweredAt(OffsetDateTime.now(clock));
                log.warn("Daraja prompt failed: {}", e.getCode());
            }
        }
        newTransaction.executeWithoutResult(s -> store.updateRequest(r));
        return r;
    }

    private static String outcome(String requested) {
        String o = requested == null ? "" : requested.toLowerCase(Locale.ROOT);
        return "cancelled".equals(o) || "failed".equals(o) ? o : "paid";
    }

    /**
     * Records the prompt's outcome once (later answers change nothing); a paid prompt's receipt goes through the one
     * posting path.
     */
    public void answer(StkAnswer answer) {
        PaymentRequest r = newTransaction.execute(s -> {
            PaymentRequest req = store.lockRequestByCheckout(answer.checkoutRequestId()).orElse(null);
            if (req == null) {
                log.warn("M-Pesa prompt callback for an unknown checkout {}", answer.checkoutRequestId());
                return null;
            }
            if (req.getReceipt() == null) {
                if (!PaymentRequest.WAITING.equals(req.getStatus()) && !PaymentRequest.SENDING.equals(req.getStatus())
                        && !PaymentRequest.EXPIRED.equals(req.getStatus())) {
                    return null; // already answered: a replayed callback changes nothing
                }
                OffsetDateTime now = OffsetDateTime.now(clock);
                req.setResultCode(answer.resultCode());
                req.setResultDescription(answer.resultDescription());
                req.setAnsweredAt(now);
                req.setStatus(switch (answer.resultCode()) {
                    case PAID -> PaymentRequest.PAID;
                    case CANCELLED_BY_USER -> PaymentRequest.CANCELLED;
                    default -> PaymentRequest.FAILED;
                });
                if (PaymentRequest.PAID.equals(req.getStatus()) && (answer.receipt() == null || answer.receipt().isBlank())) {
                    // Paid per the status query, which carries no receipt: the callback or the paybill confirmation
                    // brings it.
                    req.setResultDescription("Paid. Waiting for M-Pesa's receipt to post it.");
                    req.setStatus(PaymentRequest.WAITING);
                } else if (PaymentRequest.PAID.equals(req.getStatus())) {
                    req.setReceipt(answer.receipt().trim().toUpperCase(Locale.ROOT));
                    req.setPaidAmount(answer.amount() == null ? req.getAmount() : answer.amount());
                    req.setPaidAt(answer.paidAt() == null ? now : answer.paidAt());
                }
                store.updateRequest(req);
            }
            return req;
        });
        if (r != null && r.getReceipt() != null && r.getPaymentId() == null) {
            // Idempotent: the receipt is posted at most once, however often this runs.
            PaymentPoster.Ingested ingested = poster
                    .ingest(new IncomingPayment(r.getReceipt(), "STK_PUSH", r.isSimulated(), r.getPaidAmount(), r.getPaidAt(),
                            r.getReference(), Phones.mask(r.getPhone()), r.getMemberName(), properties.getShortCode(), r.getId()));
            r.setPaymentId(ingested.payment().getId());
            newTransaction.executeWithoutResult(s -> store.updateRequest(r));
        }
    }

    /** Simulator: prompts whose few seconds are up are answered as the staff member chose (paid by default). */
    public void answerSimulated() {
        OffsetDateTime due = OffsetDateTime.now(clock).minusSeconds(properties.getSimulatorAnswerSeconds());
        for (PaymentRequest r : store.simulatedDue(due)) {
            StkAnswer a = switch (r.getSimulatedOutcome() == null ? "paid" : r.getSimulatedOutcome()) {
                case "cancelled" ->
                    new StkAnswer(r.getCheckoutRequestId(), CANCELLED_BY_USER, "Request cancelled by user (simulated)", null, null, null);
                case "failed" -> new StkAnswer(r.getCheckoutRequestId(), "1", "The balance is insufficient for the transaction (simulated)",
                        null, null, null);
                default -> new StkAnswer(r.getCheckoutRequestId(), PAID, "The service request is processed successfully (simulated)",
                        newSimulatedReceipt(), r.getAmount(), OffsetDateTime.now(clock));
            };
            answer(a);
        }
    }

    /**
     * Paid prompts whose receipt was recorded but not stored as a payment (the process stopped in between): stored now.
     */
    public void recoverPaid() {
        for (PaymentRequest r : store.paidWithoutPayment(OffsetDateTime.now(clock).minusSeconds(30))) {
            answer(new StkAnswer(r.getCheckoutRequestId(), PAID, r.getResultDescription(), r.getReceipt(), r.getPaidAmount(),
                    r.getPaidAt()));
        }
    }

    /**
     * Sandbox: prompts with no callback after a while are asked about; those with no outcome for too long are settled
     * as expired.
     */
    public void queryWaiting() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        for (PaymentRequest r : store.waitingToQuery(now.minusSeconds(properties.getStkQueryAfterSeconds()), now.minusSeconds(20))) {
            r.setLastQueriedAt(now);
            DarajaClient.StkStatus status = null;
            try {
                status = daraja.stkQuery(r.getCheckoutRequestId());
            } catch (DarajaException e) {
                log.warn("Daraja status query failed: {}", e.getCode());
            }
            if (status != null && !PAID.equals(status.resultCode())) {
                newTransaction.executeWithoutResult(s -> store.updateRequest(r));
                answer(new StkAnswer(r.getCheckoutRequestId(), status.resultCode(), status.resultDescription(), null, null, null));
                continue;
            }
            if (status == null && r.getCreatedAt().plusSeconds(properties.getStkExpireSeconds()).isBefore(now)) {
                r.setStatus(PaymentRequest.EXPIRED);
                r.setResultCode("expired");
                r.setResultDescription(
                        "No answer from the phone. If the member paid, the payment will still appear when M-Pesa confirms it.");
                r.setAnsweredAt(now);
            } else if (status != null) {
                r.setResultDescription("Paid. Waiting for M-Pesa's receipt to post it.");
            }
            newTransaction.executeWithoutResult(s -> store.updateRequest(r));
        }
    }
}
