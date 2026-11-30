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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.fineract.organisation.monetary.data.CurrencyData;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.account.service.AccountTransfersReadPlatformService;
import org.apache.fineract.portfolio.savings.SavingsAccountTransactionType;
import org.apache.fineract.portfolio.savings.SavingsCompoundingInterestPeriodType;
import org.apache.fineract.portfolio.savings.SavingsInterestCalculationDaysInYearType;
import org.apache.fineract.portfolio.savings.SavingsInterestCalculationType;
import org.apache.fineract.portfolio.savings.SavingsPostingInterestPeriodType;
import org.apache.fineract.portfolio.savings.data.SavingsAccountData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountSummaryData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountTransactionData;
import org.apache.fineract.portfolio.savings.domain.SavingsHelper;
import org.apache.fineract.portfolio.savings.domain.interest.PostingPeriod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Seam Financials: the interest calculation of the Post Interest For Savings job must not count interest that is
 * already posted twice. Posted interest of an earlier period reaches the next period through compounding; the stored
 * running balance of a later deposit includes it too, so reading that running balance counted it a second time. The job
 * then found a larger amount than the account had posted, reversed the posting and posted again (demo, 29 Nov 2026).
 */
class SavingsAccountPostedInterestNotCountedTwiceTest {

    private static final MathContext MATH_CONTEXT = new MathContext(12, RoundingMode.HALF_EVEN);
    private static final CurrencyData KES = new CurrencyData("KES", "Kenyan Shilling", 0, 0, "KSh", "KES");
    private static final LocalDate ACTIVATION_DATE = LocalDate.of(2024, 1, 1);
    private static final LocalDate POSTING_UP_TO_DATE = LocalDate.of(2026, 1, 1);
    private static final LocalDate SECOND_YEAR = LocalDate.of(2025, 1, 1);

    private MockedStatic<MoneyHelper> moneyHelper;
    private SavingsAccountInterestPostingServiceImpl underTest;

    @BeforeEach
    void setUp() {
        moneyHelper = mockStatic(MoneyHelper.class);
        moneyHelper.when(MoneyHelper::getRoundingMode).thenReturn(RoundingMode.HALF_EVEN);
        moneyHelper.when(MoneyHelper::getMathContext).thenReturn(MATH_CONTEXT);

        final AccountTransfersReadPlatformService accountTransfersReadPlatformService = mock(AccountTransfersReadPlatformService.class);
        when(accountTransfersReadPlatformService.fetchPostInterestTransactionIds(anyLong())).thenReturn(new ArrayList<>());
        underTest = new SavingsAccountInterestPostingServiceImpl(new SavingsHelper(accountTransfersReadPlatformService));
    }

    @AfterEach
    void tearDown() {
        moneyHelper.close();
    }

    @Test
    void interestAlreadyPostedForTheFirstYearDoesNotChangeTheSecondYearsInterest() {
        // 100,000 opened 1 Jan 2024, the first year's interest posted on 1 Jan 2025, a deposit in July 2025 and a
        // withdrawal in October: the July deposit's balance falls wholly within 2025
        final BigDecimal notYetPosted = secondYearInterest(false);
        final BigDecimal alreadyPosted = secondYearInterest(true);

        // what the account posts through the accounting processors (SavingsAccount#calculateInterestUsing): 100,000 and
        // the compounded first-year interest all year, then the deposit and the withdrawal from their dates
        assertEquals(0, notYetPosted.compareTo(alreadyPosted),
                "posted interest was counted twice: " + notYetPosted + " before posting, " + alreadyPosted + " after");
    }

    private BigDecimal secondYearInterest(final boolean firstYearPosted) {
        final List<SavingsAccountTransactionData> transactions = new ArrayList<>();
        transactions.add(transaction(1L, SavingsAccountTransactionType.DEPOSIT, ACTIVATION_DATE, "100000"));
        if (firstYearPosted) {
            transactions.add(transaction(2L, SavingsAccountTransactionType.INTEREST_POSTING, SECOND_YEAR, "5014"));
        }
        transactions.add(transaction(3L, SavingsAccountTransactionType.DEPOSIT, LocalDate.of(2025, 7, 2), "50000"));
        transactions.add(transaction(4L, SavingsAccountTransactionType.WITHDRAWAL, LocalDate.of(2025, 10, 1), "20000"));

        final List<PostingPeriod> postingPeriods = underTest.calculateInterestUsing(MATH_CONTEXT, POSTING_UP_TO_DATE, false, false, 1, null,
                false, account(transactions));

        return postingPeriods.stream().filter(period -> SECOND_YEAR.equals(period.getPeriodInterval().startDate())).findFirst()
                .orElseThrow().getInterestEarned().getAmount();
    }

    private static SavingsAccountTransactionData transaction(final Long id, final SavingsAccountTransactionType type, final LocalDate date,
            final String amount) {
        return SavingsAccountTransactionData.create(id, SavingsEnumerations.transactionType(type), null, 1L, null, date, KES,
                new BigDecimal(amount), null, BigDecimal.ZERO, false, date, false, BigDecimal.ZERO, null);
    }

    private static SavingsAccountData account(final List<SavingsAccountTransactionData> transactions) {
        final SavingsAccountData account = mock(SavingsAccountData.class);
        when(account.getId()).thenReturn(1L);
        when(account.getCurrency()).thenReturn(KES);
        when(account.getSummary()).thenReturn(mock(SavingsAccountSummaryData.class));
        when(account.getSavingsAccountTransactionData()).thenReturn(transactions);
        when(account.getActivationLocalDate()).thenReturn(ACTIVATION_DATE);
        when(account.getStartInterestCalculationDate()).thenReturn(ACTIVATION_DATE);
        when(account.getInterestPostingPeriodTypeId()).thenReturn(SavingsPostingInterestPeriodType.ANNUAL.getValue());
        when(account.getInterestCompoundingPeriodTypeId()).thenReturn(SavingsCompoundingInterestPeriodType.ANNUAL.getValue());
        when(account.getInterestCalculationDaysInYearTypeId()).thenReturn(SavingsInterestCalculationDaysInYearType.DAYS_365.getValue());
        when(account.getInterestCalculationTypeId()).thenReturn(SavingsInterestCalculationType.DAILY_BALANCE.getValue());
        when(account.getNominalAnnualInterestRate()).thenReturn(new BigDecimal("5"));
        when(account.getMinBalanceForInterestCalculation()).thenReturn(BigDecimal.ZERO);
        when(account.getMinOverdraftForInterestCalculation()).thenReturn(BigDecimal.ZERO);
        when(account.isAllowOverdraft()).thenReturn(false);
        return account;
    }
}
