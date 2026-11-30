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
package org.apache.fineract.portfolio.savings.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.fineract.infrastructure.businessdate.domain.BusinessDateType;
import org.apache.fineract.infrastructure.core.domain.ActionContext;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.organisation.monetary.data.CurrencyData;
import org.apache.fineract.portfolio.savings.SavingsAccountTransactionType;
import org.apache.fineract.portfolio.savings.data.SavingsAccountData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountSummaryData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountTransactionData;
import org.apache.fineract.useradministration.domain.AppUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Seam Financials: the journal entries the Post Interest For Savings job writes when it replaces an interest posting.
 * The reversed posting's stored entries must be reversed too, whatever GL accounts they were booked to, and every line
 * is a savings entry (entity type 2).
 */
class SavingsSchedularInterestPosterJournalEntriesTest {

    private static final Long SAVINGS_ACCOUNT_ID = 1L;
    private static final Long OLD_POSTING_ID = 5L;
    private static final Long NEW_POSTING_ID = 7L;
    private static final Long INTEREST_ON_SAVINGS = 101L;
    private static final Long SAVINGS_CONTROL = 102L;
    private static final Long LOSSES_WRITTEN_OFF = 109L;
    private static final CurrencyData KES = new CurrencyData("KES", "Kenyan Shilling", 0, 0, "KSh", "KES");
    private static final LocalDate POSTING_DATE = LocalDate.of(2026, 1, 1);

    private final SavingsAccountWritePlatformService savingsAccountWritePlatformService = mock(SavingsAccountWritePlatformService.class);
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final SavingsAccountReadPlatformService savingsAccountReadPlatformService = mock(SavingsAccountReadPlatformService.class);
    private final PlatformSecurityContext platformSecurityContext = mock(PlatformSecurityContext.class);
    private final SavingsSchedularInterestPoster poster = new SavingsSchedularInterestPoster(savingsAccountWritePlatformService,
            jdbcTemplate, savingsAccountReadPlatformService, platformSecurityContext);

    @BeforeEach
    void setUp() {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, "default", "Default", "Africa/Nairobi", null));
        ThreadLocalContextUtil.setActionContext(ActionContext.DEFAULT);
        ThreadLocalContextUtil.setBusinessDates(new HashMap<>(Map.of(BusinessDateType.BUSINESS_DATE, LocalDate.of(2026, 11, 29))));

        final AppUser user = mock(AppUser.class);
        when(user.getId()).thenReturn(1L);
        when(platformSecurityContext.authenticatedUser()).thenReturn(user);
        when(jdbcTemplate.batchUpdate(anyString(), anyList())).thenReturn(new int[] { 1 });
        // the job reads the inserted transactions back by reference number to learn their ids
        when(savingsAccountReadPlatformService.retrieveAllTransactionData(anyList())).thenAnswer(invocation -> {
            final List<String> refNos = invocation.getArgument(0);
            return refNos.stream().map(refNo -> {
                final SavingsAccountTransactionData fetched = SavingsAccountTransactionData.create(NEW_POSTING_ID);
                fetched.setRefNo(refNo);
                return fetched;
            }).toList();
        });
    }

    @AfterEach
    void tearDown() {
        ThreadLocalContextUtil.reset();
    }

    @Test
    void aReplacedPostingIsReversedInTheLedgerAndTheNewOneIsBookedAsSavings() throws Exception {
        // the old posting was booked Dr Interest on Savings / Cr Savings Control
        storedEntries(OLD_POSTING_ID, List.of(entry(INTEREST_ON_SAVINGS, 2, "6508"), entry(SAVINGS_CONTROL, 1, "6508")));

        final List<Object[]> lines = journalEntriesWhenReplacing(Set.of());

        assertThat(lines.stream().map(SavingsSchedularInterestPosterJournalEntriesTest::describe)).containsExactlyInAnyOrder(
                "S7 CREDIT 102 6544 entity 2", "S7 DEBIT 101 6544 entity 2", //
                "S5 DEBIT 102 6508 entity 2", "S5 CREDIT 101 6508 entity 2");
    }

    @Test
    void theReversalMirrorsWhatWasBookedEvenOnAnotherAccount() throws Exception {
        // a posting the unfixed job booked to the wrong expense account is still reversed off that account
        storedEntries(OLD_POSTING_ID, List.of(entry(SAVINGS_CONTROL, 1, "6508"), entry(LOSSES_WRITTEN_OFF, 2, "6508")));

        final List<Object[]> lines = journalEntriesWhenReplacing(Set.of());

        assertThat(lines.stream().map(SavingsSchedularInterestPosterJournalEntriesTest::describe)).contains("S5 DEBIT 102 6508 entity 2",
                "S5 CREDIT 109 6508 entity 2");
    }

    @Test
    void aPostingReversedBeforeThisRunIsNotReversedAgain() throws Exception {
        storedEntries(OLD_POSTING_ID, List.of(entry(INTEREST_ON_SAVINGS, 2, "6508"), entry(SAVINGS_CONTROL, 1, "6508")));

        final List<Object[]> lines = journalEntriesWhenReplacing(Set.of(OLD_POSTING_ID));

        assertThat(lines.stream().map(SavingsSchedularInterestPosterJournalEntriesTest::describe)).noneMatch(line -> line.startsWith("S5"));
    }

    private List<Object[]> journalEntriesWhenReplacing(final Set<Long> reversedBeforeThisRun) throws Exception {
        final SavingsAccountTransactionData oldPosting = posting(OLD_POSTING_ID, "6508");
        oldPosting.reverse();
        final SavingsAccountTransactionData newPosting = posting(null, "6544");
        newPosting.setAccountDebit(INTEREST_ON_SAVINGS);
        newPosting.setAccountCredit(SAVINGS_CONTROL);

        final SavingsAccountData account = mock(SavingsAccountData.class);
        when(account.getId()).thenReturn(SAVINGS_ACCOUNT_ID);
        when(account.getOfficeId()).thenReturn(1L);
        when(account.getCurrency()).thenReturn(KES);
        when(account.getSummary()).thenReturn(mock(SavingsAccountSummaryData.class));
        when(account.getSavingsAccountTransactionData()).thenReturn(List.of(oldPosting, newPosting));
        when(account.getExistingReversedTransactionIds()).thenReturn(reversedBeforeThisRun);
        when(account.getGlAccountIdForInterestOnSavings()).thenReturn(INTEREST_ON_SAVINGS);
        when(account.getGlAccountIdForSavingsControl()).thenReturn(SAVINGS_CONTROL);
        when(savingsAccountWritePlatformService.postInterest(account, false, null, false)).thenReturn(account);
        poster.setSavingAccounts(List.of(account));

        poster.postInterest();

        final ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.captor();
        verify(jdbcTemplate).batchUpdate(startsWith("INSERT INTO acc_gl_journal_entry"), rows.capture());
        return rows.getValue();
    }

    private void storedEntries(final Long transactionId, final List<Map<String, Object>> entries) {
        when(jdbcTemplate.queryForList(anyString(), eq("S" + transactionId))).thenReturn(entries);
    }

    private static Map<String, Object> entry(final Long accountId, final int typeEnum, final String amount) {
        return Map.of("account_id", accountId, "type_enum", typeEnum, "amount", new BigDecimal(amount));
    }

    private static SavingsAccountTransactionData posting(final Long id, final String amount) {
        return SavingsAccountTransactionData.create(id, SavingsEnumerations.transactionType(SavingsAccountTransactionType.INTEREST_POSTING),
                null, SAVINGS_ACCOUNT_ID, null, POSTING_DATE, KES, new BigDecimal(amount), null, BigDecimal.ZERO, false, POSTING_DATE,
                false, BigDecimal.ZERO, null);
    }

    // transaction_id, type_enum, account_id, amount and entity_type_enum are columns 5, 12, 1, 13 and 15 of the insert
    private static String describe(final Object[] row) {
        return row[4] + " " + (((Long) row[11]) == 1L ? "CREDIT" : "DEBIT") + " " + row[0] + " "
                + ((BigDecimal) row[12]).stripTrailingZeros().toPlainString() + " entity " + row[14];
    }
}
