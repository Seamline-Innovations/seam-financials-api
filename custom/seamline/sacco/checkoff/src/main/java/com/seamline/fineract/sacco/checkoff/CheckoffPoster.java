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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.commands.domain.CommandWrapper;
import org.apache.fineract.commands.service.CommandWrapperBuilder;
import org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformService;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.domain.BatchRequestContextHolder;
import org.apache.fineract.infrastructure.core.exception.IdempotentCommandProcessSucceedException;
import org.springframework.stereotype.Component;

/**
 * Posts check-off money through Fineract's own commands (the same path as the REST API: permissions, maker-checker,
 * accounting, audit), as the signed-in user. Every command carries an idempotency key, so a command Fineract already
 * processed is never applied twice.
 */
@Component
@RequiredArgsConstructor
public class CheckoffPoster {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final int PROCESSED = 1;

    private final PortfolioCommandSourceWritePlatformService commands;
    private final CheckoffFineractReader reader;

    /** The outcome of one command: the transaction (or purchase) id, or null while it waits for a checker. */
    public record Outcome(Long resourceId, boolean awaitingApproval) {
    }

    public Outcome repayLoan(long loanId, LocalDate date, BigDecimal amount, long paymentTypeId, String receipt, String note, String key) {
        String json = txnJson(date, amount, paymentTypeId, receipt, note);
        return run(() -> new CommandWrapperBuilder().loanRepaymentTransaction(loanId).withJson(json).build(key), key);
    }

    public Outcome deposit(long savingsId, LocalDate date, BigDecimal amount, long paymentTypeId, String receipt, String note, String key) {
        String json = txnJson(date, amount, paymentTypeId, receipt, note);
        return run(() -> new CommandWrapperBuilder().savingsAccountDeposit(savingsId).withJson(json).build(key), key);
    }

    public Outcome applyShares(long shareAccountId, LocalDate date, long shares, String key) {
        JsonObject o = new JsonObject();
        o.addProperty("requestedDate", ISO.format(date));
        o.addProperty("dateFormat", "yyyy-MM-dd");
        o.addProperty("locale", "en");
        o.addProperty("requestedShares", shares);
        String json = o.toString();
        return run(() -> new CommandWrapperBuilder().createAccountCommand("share", shareAccountId, "applyadditionalshares").withJson(json)
                .build(key), key);
    }

    public Outcome approveShares(long shareAccountId, long purchaseId, String key) {
        JsonObject item = new JsonObject();
        item.addProperty("id", purchaseId);
        JsonArray list = new JsonArray();
        list.add(item);
        JsonObject o = new JsonObject();
        o.add("requestedShares", list);
        String json = o.toString();
        return run(() -> new CommandWrapperBuilder().createAccountCommand("share", shareAccountId, "approveadditionalshares").withJson(json)
                .build(key), key);
    }

    /** What Fineract's command log says about a key: present only when that command was processed. */
    public Optional<Outcome> alreadyProcessed(String key) {
        return reader.commandByIdempotencyKey(key).filter(row -> ((Integer) row[0]) == PROCESSED)
                .map(row -> new Outcome(resourceIdFromResult((String) row[1], row[2]), false));
    }

    private Outcome run(Supplier<CommandWrapper> wrapper, String key) {
        // Each command gets a fresh request context, as Fineract's batch API gives each of its requests: otherwise the
        // second command in
        // this HTTP request would find the first one's command id and be treated as a retry of it.
        BatchRequestContextHolder.setRequestAttributes(new HashMap<>());
        try {
            CommandProcessingResult result = commands.logCommandSource(wrapper.get());
            boolean awaiting = result.getResourceId() == null && result.getCommandId() != null;
            return new Outcome(result.getResourceId(), awaiting);
        } catch (IdempotentCommandProcessSucceedException e) {
            return alreadyProcessed(key).orElseGet(() -> new Outcome(null, false));
        } finally {
            BatchRequestContextHolder.resetRequestAttributes();
        }
    }

    private static String txnJson(LocalDate date, BigDecimal amount, long paymentTypeId, String receipt, String note) {
        JsonObject o = new JsonObject();
        o.addProperty("transactionDate", ISO.format(date));
        o.addProperty("dateFormat", "yyyy-MM-dd");
        o.addProperty("locale", "en");
        o.addProperty("transactionAmount", amount.toPlainString());
        o.addProperty("paymentTypeId", paymentTypeId);
        o.addProperty("receiptNumber", receipt);
        o.addProperty("note", note);
        return o.toString();
    }

    private static Long resourceIdFromResult(String result, Object column) {
        if (result != null) {
            try {
                JsonElement e = JsonParser.parseString(result);
                if (e.isJsonObject() && e.getAsJsonObject().has("resourceId") && !e.getAsJsonObject().get("resourceId").isJsonNull()) {
                    return e.getAsJsonObject().get("resourceId").getAsLong();
                }
            } catch (JsonSyntaxException | IllegalStateException | NumberFormatException ignored) {
                // fall back to the column
            }
        }
        return column instanceof Number n ? n.longValue() : null;
    }
}
