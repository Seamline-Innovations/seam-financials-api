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

import com.google.gson.Gson;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.commands.domain.CommandWrapper;
import org.apache.fineract.commands.service.CommandWrapperBuilder;
import org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformService;
import org.apache.fineract.commands.service.SynchronousCommandProcessingService;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.domain.FineractRequestContextHolder;
import org.apache.fineract.infrastructure.core.exception.AbstractPlatformException;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The one path every M-Pesa receipt takes into Fineract (paybill and prompts alike).
 * <p>
 * Exactly once: the receipt is stored first, in its own transaction, under a unique index (a replayed or duplicate
 * callback finds it and posts nothing). Posting then runs in one database transaction with Fineract's own commands
 * (loan repayment, savings deposit, journal entry, so accounting, audit and maker-checker apply): the payment row is
 * locked (FOR UPDATE SKIP LOCKED, so two workers never post it together), its lines are posted, and it is marked
 * POSTED, all committed together or not at all. A failure rolls the whole attempt back and the payment is recorded
 * FAILED in a separate transaction, retryable, never lost and never half-posted.
 */
@Slf4j
public class PaymentPoster {

    static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    private static final String ERROR_CODE = "error.msg.seam.mpesa";

    private final MpesaStore store;
    private final MemberDirectory directory;
    private final PortfolioCommandSourceWritePlatformService commands;
    private final PlatformSecurityContext security;
    private final FineractRequestContextHolder requestContext;
    private final TransactionTemplate newTransaction;
    private final MpesaProperties properties;
    private final Clock clock;
    private final Gson gson = new Gson();

    public PaymentPoster(MpesaStore store, MemberDirectory directory, PortfolioCommandSourceWritePlatformService commands,
            PlatformSecurityContext security, FineractRequestContextHolder requestContext, TransactionTemplate newTransaction,
            MpesaProperties properties, Clock clock) {
        this.store = store;
        this.directory = directory;
        this.commands = commands;
        this.security = security;
        this.requestContext = requestContext;
        this.newTransaction = newTransaction;
        this.properties = properties;
        this.clock = clock;
    }

    public static LocalDate nairobiDate(OffsetDateTime at) {
        return at.atZoneSameInstant(NAIROBI).toLocalDate();
    }

    public static OffsetDateTime fromNairobi(LocalDateTime local) {
        return local.atZone(NAIROBI).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }

    public record Ingested(MpesaPayment payment, boolean duplicate) {
    }

    /**
     * Stores the receipt (once) and posts it as whoever is signed in on this thread (the system user for callbacks).
     */
    public Ingested ingest(IncomingPayment incoming) {
        String receipt = incoming.receipt().trim().toUpperCase(Locale.ROOT);
        MpesaPayment p = new MpesaPayment();
        p.setReceipt(receipt);
        p.setSource(incoming.source());
        p.setSimulated(incoming.simulated());
        p.setAmount(incoming.amount().setScale(2, RoundingMode.HALF_UP));
        p.setPaidAt(incoming.paidAt());
        p.setPaidOn(nairobiDate(incoming.paidAt()));
        p.setAccountReference(MpesaStore.clip(incoming.accountReference(), 100));
        p.setPhone(incoming.phone());
        p.setPayerName(MpesaStore.clip(incoming.payerName(), 150));
        p.setShortCode(incoming.shortCode());
        p.setStatus(MpesaPayment.RECEIVED);
        p.setReceivedAt(OffsetDateTime.now(clock));
        p.setPaymentRequestId(incoming.paymentRequestId());
        Boolean stored = newTransaction.execute(s -> store.insertPayment(p));
        if (!Boolean.TRUE.equals(stored)) {
            log.info("M-Pesa receipt {} already stored: acknowledged, nothing posted", receipt);
            return new Ingested(store.findByReceipt(receipt).orElseThrow(), true);
        }
        log.info("M-Pesa receipt {} KES {} received ({})", receipt, p.getAmount(), p.getSource());
        return new Ingested(process(p.getId()), false);
    }

    /**
     * Posts a received or failed payment, whole, as whoever is signed in on this thread. Returns it as it now stands.
     */
    public MpesaPayment process(long id) {
        String actor = actor();
        try {
            newTransaction.executeWithoutResult(s -> {
                Optional<MpesaPayment> locked = store.lockForPosting(id, List.of(MpesaPayment.RECEIVED, MpesaPayment.FAILED));
                if (locked.isEmpty()) {
                    return; // posted, in suspense, or being posted by someone else right now
                }
                MpesaPayment p = locked.get();
                if (p.getLines().stream().anyMatch(l -> "POSTED".equals(l.getStatus()))) {
                    // Already journalled into suspense: it waits there for a person; nothing is posted again.
                    p.setStatus(MpesaPayment.IN_SUSPENSE);
                    p.setLastError(null);
                    p.setNextAttemptAt(null);
                    store.updatePayment(p);
                    return;
                }
                Resolution r = resolve(p.getAccountReference(), p.getAmount());
                applyPlan(p, r, true);
                postAll(p, actor);
            });
        } catch (RuntimeException e) {
            fail(id, e);
        }
        return store.find(id).orElseThrow();
    }

    /**
     * A person allocates a suspense (or failed) receipt to one of a member's accounts, picked from that member's
     * targets: posted as that person, and journalled out of suspense when it was journalled in.
     */
    public MpesaPayment allocate(long id, long clientId, String reference) {
        String actor = actor();
        MpesaPayment current = store.find(id).orElseThrow(() -> new MpesaRequestException("No such payment."));
        if (!current.isAllocatable()) {
            throw new MpesaRequestException(
                    "Only a payment in suspense (or one that failed) can be allocated; this one is " + current.getStatus() + ".");
        }
        Resolution check = resolve(reference, current.getAmount());
        if (check.member() == null || check.member().clientId() != clientId) {
            throw new MpesaRequestException("That account does not belong to the member picked.");
        }
        if (check.plan().isSuspense()) {
            throw new MpesaRequestException("It cannot go there: " + check.plan().suspenseReason());
        }
        try {
            newTransaction.executeWithoutResult(s -> {
                MpesaPayment p = store.lockForPosting(id, List.of(MpesaPayment.IN_SUSPENSE, MpesaPayment.FAILED)).orElseThrow(
                        () -> new MpesaRequestException("Someone else is working on this payment right now: refresh and try again."));
                boolean journalledIn = p.getLines().stream()
                        .anyMatch(l -> l.getKind() == LineKind.SUSPENSE_IN && "POSTED".equals(l.getStatus()));
                store.deletePendingLines(p.getId(), LineKind.SUSPENSE_IN);
                p.getLines().removeIf(l -> l.getKind() == LineKind.SUSPENSE_IN && "PENDING".equals(l.getStatus()));
                Resolution r = resolve(reference, p.getAmount());
                p.setAllocatedReference(AccountReference.parse(reference).normalised());
                p.setAllocatedBy(actor);
                p.setAllocatedAt(OffsetDateTime.now(clock));
                applyPlan(p, r, false);
                if (journalledIn) {
                    addLine(p, LineKind.SUSPENSE_OUT, null, null, "Out of M-Pesa suspense", p.getAmount());
                }
                p.setNote("Allocated by " + actor + ". " + r.plan().describe());
                postAll(p, actor);
            });
        } catch (MpesaRequestException e) {
            throw e;
        } catch (RuntimeException e) {
            // The attempt rolled back whole: the payment stays where it was (in suspense, or failed), and the person is
            // told why.
            log.warn("M-Pesa payment {} could not be allocated: {}", id, e.toString());
            throw new MpesaRequestException("Not posted: " + message(e));
        }
        return store.find(id).orElseThrow();
    }

    public record Resolution(MemberSummary member, AllocationPlan plan) {
    }

    /**
     * Where an account number sends this amount: the member (null when none matched) and the lines, or suspense with
     * the reason.
     */
    public Resolution resolve(String text, BigDecimal amount) {
        AccountReference ref = AccountReference.parse(text);
        switch (ref.kind()) {
            case UNKNOWN:
                return new Resolution(null, AllocationPlan.suspense(ref.normalised().isEmpty() ? "no account number was given."
                        : "the account number \"" + ref.normalised() + "\" matches no member or account."));
            case ACCOUNT_NUMBER:
                List<MemberDirectory.AccountOwner> owners = directory.findAccounts(ref.accountNumber(), ref.accountType());
                if (owners.isEmpty()) {
                    return new Resolution(null, AllocationPlan.suspense("no Fineract account has the number " + ref.accountNumber() + "."));
                }
                if (owners.size() > 1) {
                    return new Resolution(null, AllocationPlan.suspense(
                            "the number " + ref.accountNumber() + " is both a loan and a savings account; a person must say which."));
                }
                MemberDirectory.AccountOwner owner = owners.get(0);
                return new Resolution(owner.member(), AllocationPlanner.plan(amount, TargetKind.ACCOUNT_NUMBER,
                        directory.accounts(owner.member()), owner.accountId(), owner.type()));
            default:
                Optional<MemberSummary> member = directory.findByNumber(ref.memberNumber());
                if (member.isEmpty()) {
                    return new Resolution(null, AllocationPlan.suspense("no member has the number " + ref.memberNumber() + "."));
                }
                return new Resolution(member.get(), AllocationPlanner.plan(amount, ref.kind(), directory.accounts(member.get()), null));
        }
    }

    private void applyPlan(MpesaPayment p, Resolution r, boolean suspenseIn) {
        p.setPlanned(true);
        if (r.member() != null && !r.plan().isSuspense()) {
            p.setClientId(r.member().clientId());
            p.setMemberNumber(r.member().memberNumber());
            p.setMemberName(MpesaStore.clip(r.member().name(), 200));
        } else if (r.member() != null) {
            // Known member, nowhere to post: kept for whoever allocates it.
            p.setMemberNumber(r.member().memberNumber());
            p.setMemberName(MpesaStore.clip(r.member().name(), 200));
        }
        for (PlannedLine line : r.plan().lines()) {
            addLine(p, line.kind(), line.accountId(), line.accountNo(), line.label(), line.amount());
        }
        if (r.plan().isSuspense() && suspenseIn && properties.isSuspenseJournal()) {
            addLine(p, LineKind.SUSPENSE_IN, null, null, "M-Pesa suspense (unallocated receipts)", p.getAmount());
        }
        p.setNote(r.plan().describe());
    }

    private void addLine(MpesaPayment p, LineKind kind, Long accountId, String accountNo, String label, BigDecimal amount) {
        PostingLine l = new PostingLine();
        l.setPaymentId(p.getId());
        l.setSeq(p.getLines().stream().mapToInt(PostingLine::getSeq).max().orElse(0) + 1);
        l.setKind(kind);
        l.setAccountId(accountId);
        l.setAccountNo(accountNo);
        l.setLabel(label);
        l.setAmount(amount);
        l.setStatus("PENDING");
        store.insertLine(l);
        p.getLines().add(l);
    }

    private void postAll(MpesaPayment p, String actor) {
        for (PostingLine line : p.getLines()) {
            if ("POSTED".equals(line.getStatus())) {
                continue;
            }
            line.setFineractTransactionId(send(p, line));
            line.setStatus("POSTED");
            line.setPostedAt(OffsetDateTime.now(clock));
            line.setPostedBy(actor);
            store.markLinePosted(line);
        }
        boolean onlySuspense = p.getLines().stream().allMatch(l -> l.getKind() == LineKind.SUSPENSE_IN);
        p.setStatus(onlySuspense ? MpesaPayment.IN_SUSPENSE : MpesaPayment.POSTED);
        p.setPostedAt(onlySuspense ? null : OffsetDateTime.now(clock));
        p.setLastError(null);
        p.setNextAttemptAt(null);
        store.updatePayment(p);
        log.info("M-Pesa receipt {} now {}", p.getReceipt(), p.getStatus());
    }

    /** One Fineract command; returns Fineract's transaction id. */
    private String send(MpesaPayment p, PostingLine line) {
        String date = p.getPaidOn().toString();
        String note = "M-Pesa " + p.getReceipt() + (p.isSimulated() ? " (SIMULATED)" : "") + " from "
                + Optional.ofNullable(p.getPhone()).orElse(Optional.ofNullable(p.getPayerName()).orElse("payer")) + ", account "
                + p.getAccountReference();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dateFormat", "yyyy-MM-dd");
        body.put("locale", "en");
        body.put("transactionDate", date);
        if (line.getKind() == LineKind.SHARE_PURCHASE) {
            return buyShares(p, line, note);
        }
        CommandWrapper wrapper;
        if (line.getKind() == LineKind.LOAN_REPAYMENT || line.getKind() == LineKind.SAVINGS_DEPOSIT) {
            body.put("transactionAmount", line.getAmount());
            body.put("paymentTypeId", directory.paymentTypeId());
            body.put("receiptNumber", p.getReceipt());
            body.put("note", MpesaStore.clip(note, 1000));
            wrapper = line.getKind() == LineKind.LOAN_REPAYMENT
                    ? new CommandWrapperBuilder().loanRepaymentTransaction(line.getAccountId()).withJson(gson.toJson(body)).build()
                    : new CommandWrapperBuilder().savingsAccountDeposit(line.getAccountId()).withJson(gson.toJson(body)).build();
        } else {
            boolean in = line.getKind() == LineKind.SUSPENSE_IN;
            Map<String, Object> clearing = Map.of("glAccountId", directory.glAccountId(properties.getClearingGlCode()), "amount",
                    line.getAmount());
            Map<String, Object> suspense = Map.of("glAccountId", directory.glAccountId(properties.getSuspenseGlCode()), "amount",
                    line.getAmount());
            body.put("officeId", properties.getSuspenseOfficeId());
            body.put("currencyCode", properties.getCurrency());
            body.put("referenceNumber", p.getReceipt());
            body.put("comments", in ? "Unallocated " + note
                    : "Allocated " + p.getReceipt() + " to " + p.getMemberNumber() + " (" + p.getAllocatedReference() + ")");
            body.put("debits", List.of(in ? clearing : suspense));
            body.put("credits", List.of(in ? suspense : clearing));
            if (!in) {
                // Out of suspense on the day it is allocated (it was in suspense until then).
                body.put("transactionDate", nairobiDate(OffsetDateTime.now(clock)).toString());
            }
            wrapper = new CommandWrapperBuilder().createJournalEntry().withJson(gson.toJson(body)).build();
        }
        CommandProcessingResult result = runCommand(wrapper);
        String id = line.getKind() == LineKind.SUSPENSE_IN || line.getKind() == LineKind.SUSPENSE_OUT ? result.getTransactionId()
                : result.getResourceId() == null ? null : String.valueOf(result.getResourceId());
        if (id == null) {
            throw new IllegalStateException("Fineract did not return the transaction id for " + line.getLabel() + ".");
        }
        return id;
    }

    /**
     * Whole shares through Fineract's own commands: apply for additional shares, then approve that purchase (Fineract
     * posts Dr share product fund source, Cr share suspense, then Cr share capital). The money came in through M-Pesa,
     * so a journal moves the debit from the product's fund source GL to M-Pesa clearing. Returns the share purchase's
     * id.
     */
    private String buyShares(MpesaPayment p, PostingLine line, String note) {
        BigDecimal price = directory.shareUnitPrice(line.getAccountId());
        BigDecimal[] split = line.getAmount().divideAndRemainder(price);
        if (split[1].signum() != 0 || split[0].signum() <= 0) {
            throw new IllegalStateException("KES " + line.getAmount().toPlainString() + " is not a whole number of shares at KES "
                    + price.toPlainString() + " each.");
        }
        long shares = split[0].longValueExact();
        String date = p.getPaidOn().toString();
        Map<String, Object> apply = new LinkedHashMap<>();
        apply.put("dateFormat", "yyyy-MM-dd");
        apply.put("locale", "en");
        apply.put("requestedDate", date);
        apply.put("requestedShares", shares);
        CommandProcessingResult applied = runCommand(new CommandWrapperBuilder()
                .createAccountCommand("share", line.getAccountId(), "applyadditionalshares").withJson(gson.toJson(apply)).build());
        Object purchase = applied.getChanges() == null ? null : applied.getChanges().get("additionalshares");
        if (purchase == null) {
            throw new IllegalStateException("Fineract did not return the share purchase for " + line.getLabel() + ".");
        }
        long purchaseId = ((Number) purchase).longValue();
        Map<String, Object> approve = Map.of("requestedShares", List.of(Map.of("id", purchaseId)));
        runCommand(new CommandWrapperBuilder().createAccountCommand("share", line.getAccountId(), "approveadditionalshares")
                .withJson(gson.toJson(approve)).build());
        Long fundSource = directory.shareFundSourceGlAccountId(line.getAccountId());
        long clearing = directory.glAccountId(properties.getClearingGlCode());
        if (fundSource != null && fundSource != clearing) {
            long officeId = p.getClientId() == null ? properties.getSuspenseOfficeId()
                    : directory.findById(p.getClientId()).map(MemberSummary::officeId).orElse(properties.getSuspenseOfficeId());
            Map<String, Object> journal = new LinkedHashMap<>();
            journal.put("dateFormat", "yyyy-MM-dd");
            journal.put("locale", "en");
            journal.put("transactionDate", date);
            journal.put("officeId", officeId);
            journal.put("currencyCode", properties.getCurrency());
            journal.put("referenceNumber", p.getReceipt());
            journal.put("comments", MpesaStore.clip("Share purchase " + line.getAccountNo() + " paid by " + note, 500));
            journal.put("debits", List.of(Map.of("glAccountId", clearing, "amount", line.getAmount())));
            journal.put("credits", List.of(Map.of("glAccountId", fundSource, "amount", line.getAmount())));
            runCommand(new CommandWrapperBuilder().createJournalEntry().withJson(gson.toJson(journal)).build());
        }
        return String.valueOf(purchaseId);
    }

    /**
     * Fineract's command pipeline keeps the last command's id on the request and would take the next command in the
     * same request for a retry of it: cleared around each command, so several postings in one request are each their
     * own command.
     */
    private CommandProcessingResult runCommand(CommandWrapper wrapper) {
        requestContext.setAttribute(SynchronousCommandProcessingService.COMMAND_SOURCE_ID, null);
        try {
            return commands.logCommandSource(wrapper);
        } finally {
            requestContext.setAttribute(SynchronousCommandProcessingService.COMMAND_SOURCE_ID, null);
            requestContext.setAttribute(SynchronousCommandProcessingService.IDEMPOTENCY_KEY_STORE_FLAG, Boolean.FALSE);
        }
    }

    private void fail(long id, RuntimeException e) {
        log.warn("M-Pesa payment {} could not be posted: {}", id, e.toString());
        MpesaPayment current = store.find(id).orElse(null);
        int attempts = current == null ? 0 : current.getAttempts();
        OffsetDateTime next = OffsetDateTime.now(clock).plusSeconds((long) Math.min(3600, 30 * Math.pow(2, Math.min(attempts, 7))));
        newTransaction.executeWithoutResult(s -> store.markFailed(id, message(e), next));
    }

    static String message(Throwable e) {
        if (e instanceof PlatformApiDataValidationException v && !v.getErrors().isEmpty()) {
            return "Fineract: " + v.getErrors().get(0).getDefaultUserMessage();
        }
        if (e instanceof AbstractPlatformException a) {
            return "Fineract: " + a.getDefaultUserMessage();
        }
        if (e instanceof MpesaRequestException || e instanceof IllegalStateException) {
            return e.getMessage();
        }
        Throwable cause = e.getCause();
        if (cause != null && cause != e
                && (cause instanceof AbstractPlatformException || cause instanceof PlatformApiDataValidationException)) {
            return message(cause);
        }
        return "Not posted (" + e.getClass().getSimpleName() + ": " + e.getMessage() + "); it will be tried again.";
    }

    private String actor() {
        var user = security.getAuthenticatedUserIfPresent();
        return user == null ? "system" : user.getUsername();
    }

    /** Validation error for staff requests, in Fineract's own error format. */
    static PlatformApiDataValidationException invalid(String message) {
        return new PlatformApiDataValidationException(ERROR_CODE, message, List.of());
    }

    static PlatformApiDataValidationException invalid(String message, Throwable cause) {
        return new PlatformApiDataValidationException(ERROR_CODE, message, List.of(), cause);
    }
}
