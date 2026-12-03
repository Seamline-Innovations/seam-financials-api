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

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** A member's active accounts; {@code shareAccount} is null when the member has no active share capital account. */
public record MemberAccounts(long clientId, String memberNumber, String name, long officeId, List<LoanInfo> loans,
        List<SavingsInfo> savings, ShareInfo shareAccount) {

    public MemberAccounts(long clientId, String memberNumber, String name, long officeId, List<LoanInfo> loans, List<SavingsInfo> savings) {
        this(clientId, memberNumber, name, officeId, loans, savings, null);
    }

    public Optional<ShareInfo> shares() {
        return Optional.ofNullable(shareAccount);
    }

    public Optional<SavingsInfo> deposits() {
        return byShortName("BDEP");
    }

    public Optional<SavingsInfo> fosaSavings() {
        return byShortName("FSAV");
    }

    /** Active loans, oldest disbursement first (then oldest account). */
    public List<LoanInfo> loansOldestFirst() {
        return loans.stream().sorted(Comparator.comparing((LoanInfo l) -> l.disbursedOn() == null ? LocalDate.MAX : l.disbursedOn())
                .thenComparingLong(LoanInfo::id)).toList();
    }

    private Optional<SavingsInfo> byShortName(String shortName) {
        return savings.stream().filter(s -> shortName.equalsIgnoreCase(s.shortName())).min(Comparator.comparingLong(SavingsInfo::id));
    }
}
