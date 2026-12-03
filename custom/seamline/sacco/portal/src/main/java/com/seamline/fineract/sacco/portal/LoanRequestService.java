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

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.seamline.fineract.sacco.mpesa.SystemContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.commands.domain.CommandWrapper;
import org.apache.fineract.commands.service.CommandWrapperBuilder;
import org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformService;
import org.apache.fineract.commands.service.SynchronousCommandProcessingService;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.domain.FineractRequestContextHolder;
import org.apache.fineract.infrastructure.core.exception.AbstractPlatformException;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A member's loan request becomes a real Fineract loan application (submitted, pending approval) through Fineract's own
 * commands, run as Fineract's system user (role "Seam member portal (system)": CREATE_LOAN, CREATE_GUARANTOR), with the
 * guarantors added and a note saying where it came from. The schedule terms come from the product; the term from the
 * request. Application and guarantors commit together or not at all.
 */
@Slf4j
public class LoanRequestService {

    private static final int MAX_GUARANTORS = 10;
    private static final int MAX_PURPOSE = 300;

    private final PortalReader reader;
    private final PortalAccessStore store;
    private final SystemContext system;
    private final PortfolioCommandSourceWritePlatformService commands;
    private final FineractRequestContextHolder requestContext;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Gson gson = new Gson();

    public LoanRequestService(PortalReader reader, PortalAccessStore store, SystemContext system,
            PortfolioCommandSourceWritePlatformService commands, FineractRequestContextHolder requestContext,
            TransactionTemplate transactions, Clock clock) {
        this.reader = reader;
        this.store = store;
        this.system = system;
        this.commands = commands;
        this.requestContext = requestContext;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** A validated request: what Fineract is asked for. */
    record Request(PortalReader.Product product, BigDecimal amount, int termMonths, String purpose,
            List<PortalReader.Guarantor> guarantors) {
    }

    public Map<String, Object> request(long clientId, JsonObject body, LocalDate today, String ip) {
        Request r = validate(clientId, body, today);
        Long loanId;
        try {
            String tenant = ThreadLocalContextUtil.getTenant().getTenantIdentifier();
            loanId = system.asSystem(tenant, () -> transactions.execute(s -> submit(clientId, r, today)));
        } catch (AbstractPlatformException e) {
            log.warn("Portal loan request for client {} refused by Fineract: {}", clientId, message(e));
            throw PortalException.badRequest("Your request could not be submitted: " + message(e), e);
        }
        store.audit(clientId, "loan-request", ip,
                r.product().shortName() + " KES " + r.amount().toPlainString() + " for " + r.termMonths() + " months, loan " + loanId,
                OffsetDateTime.now(clock));
        return reader.loanReference(loanId).orElseThrow(() -> new IllegalStateException("Fineract did not keep loan " + loanId + "."));
    }

    Request validate(long clientId, JsonObject body, LocalDate today) {
        String shortName = PortalJson.text(body, "productShortName");
        PortalReader.Product product = reader.products(today).stream()
                .filter(p -> shortName != null && p.shortName().equalsIgnoreCase(shortName)).findFirst()
                .orElseThrow(() -> PortalException.badRequest("Choose a loan from the list."));
        BigDecimal amount = PortalJson.decimal(body, "amount");
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
            throw PortalException.badRequest("Enter the amount you need in shillings.");
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal maximum = LoanLimits.maximum(product.shortName(), product.maxPrincipal(), reader.depositsBalance(clientId),
                reader.developmentOwed(clientId));
        if (maximum.signum() <= 0) {
            throw PortalException.badRequest(LoanLimits.isDevelopment(product.shortName())
                    ? "You cannot request a " + product.name()
                            + " now: it is limited to 3 times your BOSA deposits, less what you already owe on it."
                    : "You cannot request a " + product.name() + " now.");
        }
        if (amount.compareTo(maximum) > 0) {
            throw PortalException.badRequest("The most you can request for a " + product.name() + " is KES " + kes(maximum) + ".");
        }
        if (amount.compareTo(product.minPrincipal()) < 0) {
            throw PortalException
                    .badRequest("The least you can request for a " + product.name() + " is KES " + kes(product.minPrincipal()) + ".");
        }
        Long term = PortalJson.whole(body, "termMonths");
        if (term == null || term < product.minTerm() || term > product.maxTerm()) {
            throw PortalException.badRequest("Choose a repayment period of " + product.minTerm() + " to " + product.maxTerm() + " months.");
        }
        String purpose = PortalJson.text(body, "purpose");
        if (purpose == null || purpose.isBlank()) {
            throw PortalException.badRequest("Say what the loan is for.");
        }
        purpose = purpose.replaceAll("\\s+", " ").trim();
        if (purpose.length() > MAX_PURPOSE) {
            throw PortalException.badRequest("Keep the purpose to " + MAX_PURPOSE + " characters.");
        }
        String own = store.member(clientId).map(PortalAccessStore.Member::memberNo).map(PortalAuthService::normalise).orElse("");
        Set<String> numbers = new LinkedHashSet<>();
        for (String n : PortalJson.texts(body, "guarantorMemberNos")) {
            String normalised = PortalAuthService.normalise(n);
            if (!normalised.isEmpty()) {
                numbers.add(normalised);
            }
        }
        if (numbers.size() > MAX_GUARANTORS) {
            throw PortalException.badRequest("Name at most " + MAX_GUARANTORS + " guarantors.");
        }
        List<PortalReader.Guarantor> guarantors = new ArrayList<>();
        for (String n : numbers) {
            if (n.equals(own)) {
                throw PortalException.badRequest("You cannot guarantee your own loan: name other members.");
            }
            PortalReader.Guarantor g = reader.guarantor(n).filter(x -> x.status() == PortalReader.ACTIVE).orElseThrow(
                    () -> PortalException.badRequest(n + " is not an active member. Check the member number with your guarantor."));
            if (g.clientId() == clientId) {
                throw PortalException.badRequest("You cannot guarantee your own loan: name other members.");
            }
            if (g.depositsAccountId() == null) {
                throw PortalException.badRequest(n + " cannot guarantee loans: they have no active BOSA deposits account.");
            }
            guarantors.add(g);
        }
        int needed = LoanLimits.minimumGuarantors(product.shortName());
        if (guarantors.size() < needed) {
            throw PortalException.badRequest(
                    "A " + product.name() + " needs at least " + needed + " guarantors: other members who agree to" + " guarantee it.");
        }
        return new Request(product, amount, term.intValue(), purpose, guarantors);
    }

    /** Runs as the system user inside one transaction; returns the new loan's id. */
    private Long submit(long clientId, Request r, LocalDate today) {
        PortalReader.Product p = r.product();
        Map<String, Object> loan = new LinkedHashMap<>();
        loan.put("dateFormat", "yyyy-MM-dd");
        loan.put("locale", "en");
        loan.put("loanType", "individual");
        loan.put("clientId", clientId);
        loan.put("productId", p.id());
        loan.put("principal", r.amount());
        loan.put("loanTermFrequency", r.termMonths());
        loan.put("loanTermFrequencyType", p.repaymentFrequency());
        loan.put("numberOfRepayments", r.termMonths() / p.repayEvery());
        loan.put("repaymentEvery", p.repayEvery());
        loan.put("repaymentFrequencyType", p.repaymentFrequency());
        loan.put("interestRatePerPeriod", p.ratePerPeriod());
        loan.put("amortizationType", p.amortization());
        loan.put("interestType", p.interestMethod());
        loan.put("interestCalculationPeriodType", p.interestCalculationPeriod());
        loan.put("transactionProcessingStrategyCode", p.strategyCode());
        loan.put("expectedDisbursementDate", today.toString());
        loan.put("submittedOnDate", today.toString());
        loan.put("submittedOnNote", "Requested by the member through the member portal: " + r.purpose());
        CommandProcessingResult created = run(new CommandWrapperBuilder().createLoanApplication().withJson(gson.toJson(loan)).build());
        Long loanId = created.getLoanId() != null ? created.getLoanId() : created.getResourceId();
        if (loanId == null) {
            throw PortalException.badRequest("Your request is waiting for a staff member to accept it; it will show once they do.");
        }
        List<BigDecimal> shares = split(r.amount(), r.guarantors().size());
        for (int i = 0; i < r.guarantors().size(); i++) {
            PortalReader.Guarantor g = r.guarantors().get(i);
            Map<String, Object> guarantor = new LinkedHashMap<>();
            guarantor.put("locale", "en");
            guarantor.put("guarantorTypeId", 1);
            guarantor.put("entityId", g.clientId());
            guarantor.put("savingsId", g.depositsAccountId());
            guarantor.put("amount", shares.get(i));
            run(new CommandWrapperBuilder().createGuarantor(loanId).withJson(gson.toJson(guarantor)).build());
        }
        return loanId;
    }

    /** The loan shared equally among the guarantors (2 decimals, the last takes the rounding). */
    static List<BigDecimal> split(BigDecimal amount, int ways) {
        List<BigDecimal> parts = new ArrayList<>();
        if (ways <= 0) {
            return parts;
        }
        BigDecimal each = amount.divide(BigDecimal.valueOf(ways), 2, RoundingMode.DOWN);
        BigDecimal given = BigDecimal.ZERO;
        for (int i = 0; i < ways - 1; i++) {
            parts.add(each);
            given = given.add(each);
        }
        parts.add(amount.subtract(given).setScale(2, RoundingMode.HALF_UP));
        return parts;
    }

    /** As the M-Pesa module does: each command its own, not taken for a retry of the one before in this request. */
    private CommandProcessingResult run(CommandWrapper wrapper) {
        requestContext.setAttribute(SynchronousCommandProcessingService.COMMAND_SOURCE_ID, null);
        try {
            return commands.logCommandSource(wrapper);
        } finally {
            requestContext.setAttribute(SynchronousCommandProcessingService.COMMAND_SOURCE_ID, null);
            requestContext.setAttribute(SynchronousCommandProcessingService.IDEMPOTENCY_KEY_STORE_FLAG, Boolean.FALSE);
        }
    }

    static String message(RuntimeException e) {
        if (e instanceof PlatformApiDataValidationException v && v.getErrors() != null && !v.getErrors().isEmpty()) {
            ApiParameterError first = v.getErrors().get(0);
            return first.getDefaultUserMessage();
        }
        if (e instanceof AbstractPlatformException a) {
            return a.getDefaultUserMessage();
        }
        return e.getMessage();
    }

    /** Whole shillings as such; otherwise with cents, never rounded up past a limit. */
    static String kes(BigDecimal amount) {
        BigDecimal a = amount.setScale(2, RoundingMode.DOWN);
        return a.stripTrailingZeros().scale() <= 0 ? String.format(Locale.ROOT, "%,.0f", a) : String.format(Locale.ROOT, "%,.2f", a);
    }
}
