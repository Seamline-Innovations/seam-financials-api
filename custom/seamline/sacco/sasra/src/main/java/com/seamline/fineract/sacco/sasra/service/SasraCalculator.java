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
package com.seamline.fineract.sacco.sasra.service;

import com.seamline.fineract.sacco.sasra.data.SasraInputs;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.DepositPosition;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.GlBalance;
import com.seamline.fineract.sacco.sasra.data.SasraInputs.LoanPosition;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Cell;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Check;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.ClassifiedLoan;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Column;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Headline;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Line;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Row;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.SasraReturn;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Section;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Table;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Test;
import com.seamline.fineract.sacco.sasra.domain.DepositBand;
import com.seamline.fineract.sacco.sasra.domain.LoanClass;
import com.seamline.fineract.sacco.sasra.domain.SasraRules;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Computes the four returns from {@link SasraInputs}. Pure: no database, no clock, so every figure is unit-testable.
 * Line numbers and wording follow the Second Schedule forms of the Sacco Societies (Deposit-Taking Sacco Business)
 * Regulations, 2010; where the chart of accounts or the ledger cannot supply a line, the line is still shown, at zero,
 * with the reason. See custom/seamline/docs/sasra-returns.md.
 */
public final class SasraCalculator {

    public static final String CAPITAL_ADEQUACY = "capital-adequacy";
    public static final String LIQUIDITY = "liquidity";
    public static final String DEPOSITS = "deposits";
    public static final String RISK_CLASSIFICATION = "risk-classification";

    private static final String LAYOUT_FORM = "Layout follows the form in the Second Schedule to the 2010 Regulations (Legal Notice 95 of 2010). "
            + "SASRA's current electronic template was not available to confirm; amounts are shown in shillings, not KSh '000.";

    private static final String NO_ACCOUNT = "No account for this line in the chart of accounts, so nothing is reported.";

    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    /** Savings products whose deposits are non-withdrawable (BOSA deposits), by short name (docs/conventions.md). */
    private static final Set<String> NON_WITHDRAWABLE_PRODUCTS = Set.of("BDEP");

    /** Deposit control GL by savings product short name. */
    private static final Map<String, String> DEPOSIT_CONTROL = Map.of("BDEP", SasraChart.BOSA_DEPOSITS, "FSAV", SasraChart.FOSA_SAVINGS);

    /** Loan portfolio GL by loan product short name. */
    private static final Map<String, String> LOAN_PORTFOLIO = Map.of("DEVL", SasraChart.LOANS_DEVELOPMENT, "EMRL",
            SasraChart.LOANS_EMERGENCY, "SCHL", SasraChart.LOANS_SCHOOL_FEES);

    private SasraCalculator() {}

    public static List<SasraReturn> compute(SasraInputs in) {
        Ledger gl = new Ledger(in.gl());
        return List.of(capitalAdequacy(in, gl), liquidity(in, gl), deposits(in, gl), riskClassification(in, gl));
    }

    // ---------------------------------------------------------------- Form 1

    static SasraReturn capitalAdequacy(SasraInputs in, Ledger gl) {
        int year = in.asAt().getYear();
        BigDecimal shareCapital = gl.balance(SasraChart.SHARE_CAPITAL);
        BigDecimal statutory = gl.balance(SasraChart.STATUTORY_RESERVE);
        BigDecimal retained = gl.balance(SasraChart.RETAINED_EARNINGS).add(in.priorYearsSurplus());
        BigDecimal currentSurplus = SasraRules.currentYearSurplusForCoreCapital(in.currentYearSurplus());
        BigDecimal grants = BigDecimal.ZERO;
        BigDecimal general = gl.balance(SasraChart.GENERAL_RESERVE);
        BigDecimal other = BigDecimal.ZERO;
        BigDecimal subTotal = sum(shareCapital, statutory, retained, currentSurplus, grants, general, other);
        BigDecimal investments = gl.balance(SasraChart.INVESTMENT_IN_OTHER_INSTITUTIONS);
        BigDecimal otherDeductions = BigDecimal.ZERO;
        BigDecimal deductions = investments.add(otherDeductions);
        BigDecimal core = subTotal.subtract(deductions);
        BigDecimal institutional = core.subtract(shareCapital);

        List<Line> capital = List.of(
                line("1.1.1", "Share capital", shareCapital, codes(SasraChart.SHARE_CAPITAL), "Members' share capital (3100)."),
                line("1.1.2", "Statutory reserves", statutory, codes(SasraChart.STATUTORY_RESERVE), "Statutory reserve (3200)."),
                line("1.1.3", "Retained earnings / accumulated losses", retained, codes(SasraChart.RETAINED_EARNINGS, "4xxx", "5xxx"),
                        "Retained earnings (3300) plus income less expenses posted before 1 January " + year + " ("
                                + money(in.priorYearsSurplus()) + ") not yet transferred to retained earnings in the ledger."),
                line("1.1.4", "Net surplus after tax, current year to date (50%)", currentSurplus, codes("4xxx", "5xxx"),
                        "Income less expenses from 1 January " + year + " to the as-at date (" + money(in.currentYearSurplus())
                                + "): 50% of a surplus, all of a deficit. No tax charge or proposed dividend is posted in the ledger, so"
                                + " none is deducted; if either applies this line is overstated."),
                line("1.1.5", "Capital grants", grants, List.of(), NO_ACCOUNT),
                line("1.1.6", "General reserves", general, codes(SasraChart.GENERAL_RESERVE), "General reserve (3210)."),
                line("1.1.7", "Other reserves", other, List.of(),
                        "None counted. The revaluation reserve (3400) is excluded: the form's instructions exclude revaluation reserves."),
                subtotal("1.1.8", "Sub-total (1.1.1 to 1.1.7)", subTotal),
                less("1.1.9", "Investments in subsidiary and equity instruments of other institutions", investments,
                        codes(SasraChart.INVESTMENT_IN_OTHER_INSTITUTIONS), "Investment in Co-operative Bank shares (1400)."),
                less("1.1.10", "Other deductions", otherDeductions, List.of(), "None identified in the ledger."),
                subtotal("1.1.11", "Total deductions", deductions), total("1.1.12", "CORE CAPITAL (1.1.8 less 1.1.11)", core),
                total("1.1.13", "INSTITUTIONAL CAPITAL (1.1.12 less 1.1.1)", institutional), memo("", "Revaluation reserve (not counted)",
                        gl.balance(SasraChart.REVALUATION_RESERVE), codes(SasraChart.REVALUATION_RESERVE), "Shown for information only."));

        BigDecimal cash = gl.balance(SasraChart.CASH_IN_HAND);
        BigDecimal govt = gl.balance(SasraChart.GOVERNMENT_SECURITIES);
        BigDecimal balances = gl.sum(SasraChart.CASH_AT_BANK, SasraChart.FIXED_DEPOSITS_WITH_BANKS, SasraChart.MPESA_CLEARING);
        BigDecimal loans = gl.sum(SasraChart.LOANS_DEVELOPMENT, SasraChart.LOANS_EMERGENCY, SasraChart.LOANS_SCHOOL_FEES,
                SasraChart.LOAN_LOSS_PROVISION);
        BigDecimal investmentsAsset = gl.balance(SasraChart.INVESTMENT_IN_OTHER_INSTITUTIONS);
        BigDecimal property = gl.sum(SasraChart.PROPERTY_AND_EQUIPMENT, SasraChart.ACCUMULATED_DEPRECIATION);
        Set<String> placed = Set.of(SasraChart.CASH_IN_HAND, SasraChart.GOVERNMENT_SECURITIES, SasraChart.CASH_AT_BANK,
                SasraChart.FIXED_DEPOSITS_WITH_BANKS, SasraChart.MPESA_CLEARING, SasraChart.LOANS_DEVELOPMENT, SasraChart.LOANS_EMERGENCY,
                SasraChart.LOANS_SCHOOL_FEES, SasraChart.LOAN_LOSS_PROVISION, SasraChart.INVESTMENT_IN_OTHER_INSTITUTIONS,
                SasraChart.PROPERTY_AND_EQUIPMENT, SasraChart.ACCUMULATED_DEPRECIATION);
        List<String> otherAssetCodes = gl.codesOfType(SasraInputs.ASSET).stream().filter(c -> !placed.contains(c)).toList();
        BigDecimal otherAssets = gl.sum(otherAssetCodes.toArray(String[]::new));
        BigDecimal onBalance = sum(cash, govt, balances, loans, investmentsAsset, property, otherAssets);
        BigDecimal perBalanceSheet = gl.totalOfType(SasraInputs.ASSET);
        BigDecimal difference = onBalance.subtract(perBalanceSheet);
        BigDecimal offBalance = BigDecimal.ZERO;
        BigDecimal totalAssets = onBalance.add(offBalance);
        BigDecimal deposits = gl.sum(SasraChart.BOSA_DEPOSITS, SasraChart.FOSA_SAVINGS, SasraChart.INTEREST_PAYABLE_ON_DEPOSITS);

        List<Line> assets = List.of(line("2.1", "Cash (local and foreign)", cash, codes(SasraChart.CASH_IN_HAND), "Cash in hand (1100)."),
                line("2.2", "Government securities", govt, codes(SasraChart.GOVERNMENT_SECURITIES), "Treasury bills and bonds (1200)."),
                line("2.3", "Deposits and balances at other institutions", balances,
                        codes(SasraChart.CASH_AT_BANK, SasraChart.FIXED_DEPOSITS_WITH_BANKS, SasraChart.MPESA_CLEARING),
                        "Bank current account (1110), fixed deposits with banks (1210) and the M-Pesa paybill balance (1120)."),
                line("2.4", "Loans and advances (net of provisions)", loans,
                        codes(SasraChart.LOANS_DEVELOPMENT, SasraChart.LOANS_EMERGENCY, SasraChart.LOANS_SCHOOL_FEES,
                                SasraChart.LOAN_LOSS_PROVISION),
                        "Loan portfolio (1300, 1310, 1320) less the loan loss provision held (1390)."),
                line("2.5", "Investments", investmentsAsset, codes(SasraChart.INVESTMENT_IN_OTHER_INSTITUTIONS),
                        "Co-operative Bank shares (1400)."),
                line("2.6", "Property and equipment (net of depreciation)", property,
                        codes(SasraChart.PROPERTY_AND_EQUIPMENT, SasraChart.ACCUMULATED_DEPRECIATION),
                        "Cost (1500) less accumulated depreciation (1510)."),
                line("2.7", "Other assets", otherAssets, otherAssetCodes,
                        "Every other asset account: check-off receivable, interest receivable, prepayments and any other."),
                subtotal("2.8", "TOTAL (2.1 to 2.7)", onBalance),
                line("2.9", "Total assets per balance sheet", perBalanceSheet, codes("1xxx"), "Sum of every asset account in the ledger."),
                line("2.10", "Difference (2.8 less 2.9)", difference, List.of(), "Must be nil."));

        List<Line> off = List.of(line("3", "Off-balance sheet assets", offBalance, List.of(),
                "No guarantees or other off-balance sheet commitments of the SACCO are recorded in the ledger."));

        List<Line> ratios = List.of(line("4.1", "On-balance sheet assets (2.8)", onBalance, List.of(), ""),
                line("4.2", "Off-balance sheet assets (3)", offBalance, List.of(), ""),
                total("4.3", "Total assets (4.1 + 4.2)", totalAssets), total("4.4", "Total deposit liabilities", deposits),
                memo("", "of which BOSA deposits, FOSA savings and interest payable on deposits", deposits,
                        codes(SasraChart.BOSA_DEPOSITS, SasraChart.FOSA_SAVINGS, SasraChart.INTEREST_PAYABLE_ON_DEPOSITS),
                        "Members' deposits (2100), FOSA savings (2110) and accrued interest payable on deposits (2150)."));

        BigDecimal coreToAssets = SasraRules.ratio(core, totalAssets);
        BigDecimal instToAssets = SasraRules.ratio(institutional, totalAssets);
        BigDecimal coreToDeposits = SasraRules.ratio(core, deposits);
        List<Test> tests = List.of(
                amountTest("core-capital", "Core capital (minimum amount)", "Core capital (1.1.12)", core, SasraRules.MINIMUM_CORE_CAPITAL,
                        "Reg. 9(a): core capital of not less than ten million shillings."),
                ratioTest("core-to-assets", "4.5 Core capital / total assets", "Core capital (1.1.12)", core, "Total assets (4.3)",
                        totalAssets, coreToAssets, SasraRules.CORE_CAPITAL_TO_TOTAL_ASSETS, false,
                        "Reg. 9(b): core capital of not less than 10% of total assets."),
                ratioTest("institutional-to-assets", "4.8 Institutional capital / total assets", "Institutional capital (1.1.13)",
                        institutional, "Total assets (4.3)", totalAssets, instToAssets, SasraRules.INSTITUTIONAL_CAPITAL_TO_TOTAL_ASSETS,
                        false, "Reg. 9(c): institutional capital of not less than 8% of total assets."),
                ratioTest("core-to-deposits", "4.11 Core capital / total deposits", "Core capital (1.1.12)", core, "Total deposits (4.4)",
                        deposits, coreToDeposits, SasraRules.CORE_CAPITAL_TO_TOTAL_DEPOSITS, false,
                        "Reg. 9(d): core capital of not less than 8% of total deposits."));

        List<Check> checks = new ArrayList<>();
        checks.add(balanceSheetCheck(gl));
        checks.add(new Check("Form line 2.10 is nil", difference.abs().compareTo(TOLERANCE) < 0,
                "On-balance sheet assets " + money(onBalance) + " against total assets per balance sheet " + money(perBalanceSheet) + "."));
        checks.add(chartCheck(gl));

        List<String> notes = List.of(
                "Core capital: reg. 3 and Form 1. Institutional capital is core capital less members' share capital (Form 1 line 1.1.13).",
                "The financial year is taken as the calendar year for line 1.1.4.",
                "Off-balance sheet assets are added to total assets without risk weights, as Form 1 does.",
                "Monthly return, to reach SASRA by the 15th of the following month (reg. 11).");
        String status = status(tests, checks, false);
        Headline headline = new Headline("Core capital / total assets", coreToAssets, "percent", SasraRules.CORE_CAPITAL_TO_TOTAL_ASSETS,
                summary(tests));
        return new SasraReturn(CAPITAL_ADEQUACY, "Capital adequacy return", "Form 1 (SASRA2/001), regulations 9 to 11", LAYOUT_FORM,
                "Monthly", in.asAt().toString(), status, headline,
                List.of(new Section("1.1 Core capital", capital), new Section("2 On-balance sheet assets", assets),
                        new Section("3 Off-balance sheet assets", off), new Section("4 Capital ratio calculations", ratios)),
                tests, List.of(), checks, notes, null);
    }

    // ---------------------------------------------------------------- Form 2

    static SasraReturn liquidity(SasraInputs in, Ledger gl) {
        BigDecimal notesLocal = gl.balance(SasraChart.CASH_IN_HAND);
        BigDecimal notesForeign = BigDecimal.ZERO;
        BigDecimal banks = gl.sum(SasraChart.CASH_AT_BANK, SasraChart.FIXED_DEPOSITS_WITH_BANKS);
        BigDecimal timeOver90 = BigDecimal.ZERO;
        BigDecimal bankOverdrafts = BigDecimal.ZERO;
        BigDecimal saccoBalances = BigDecimal.ZERO;
        BigDecimal govt = gl.balance(SasraChart.GOVERNMENT_SECURITIES);
        BigDecimal netLiquid = sum(notesLocal, notesForeign, banks, saccoBalances, govt).subtract(timeOver90).subtract(bankOverdrafts);

        List<Line> liquid = List.of(
                line("1.1", "Notes and coins: local", notesLocal, codes(SasraChart.CASH_IN_HAND), "Cash in hand (1100)."),
                line("1.2", "Notes and coins: foreign", notesForeign, List.of(), NO_ACCOUNT),
                line("2.1", "Balances with banks", banks, codes(SasraChart.CASH_AT_BANK, SasraChart.FIXED_DEPOSITS_WITH_BANKS),
                        "Bank current account (1110) and fixed deposits with banks (1210)."),
                less("2.2", "Time deposits with banks over 90 days", timeOver90, List.of(),
                        "Nil: the chart keeps only fixed deposits of up to 91 days in 1210. Any deposit over 90 days must be deducted here."),
                less("2.3", "Overdrafts and matured loans or advances from banks", bankOverdrafts, List.of(),
                        "No bank overdraft account; no matured borrowing is recorded."),
                line("3.1", "Balances with other Sacco societies", saccoBalances, List.of(), NO_ACCOUNT),
                line("3.2", "Balances with other financial institutions", BigDecimal.ZERO, List.of(), NO_ACCOUNT),
                less("3.3 to 3.5", "Balances and matured loans due to Saccos and financial institutions", BigDecimal.ZERO, List.of(),
                        NO_ACCOUNT),
                line("4.1 and 4.2", "Treasury bills and Treasury bonds", govt, codes(SasraChart.GOVERNMENT_SECURITIES),
                        "Government securities (1200); the chart does not split bills from bonds. Encumbered (pledged) bills must be excluded."),
                total("5", "NET LIQUID ASSETS (1 to 4)", netLiquid),
                memo("", "M-Pesa paybill balance (not counted)", gl.balance(SasraChart.MPESA_CLEARING), codes(SasraChart.MPESA_CLEARING),
                        "Mobile-money balances are not among the liquid assets reg. 13(3) names; not counted until SASRA specifies them."),
                memo("", "Check-off receivable (not counted)", gl.balance(SasraChart.CHECKOFF_RECEIVABLE),
                        codes(SasraChart.CHECKOFF_RECEIVABLE), "Amounts due from employers are not liquid assets."));

        BigDecimal memberDeposits = gl.sum(SasraChart.BOSA_DEPOSITS, SasraChart.FOSA_SAVINGS, SasraChart.INTEREST_PAYABLE_ON_DEPOSITS);
        BigDecimal otherDeposits = BigDecimal.ZERO;
        BigDecimal totalDeposits = memberDeposits.add(otherDeposits);
        BigDecimal netDeposits = totalDeposits;
        List<Line> deposits = List.of(
                line("6.1", "Deposits from members including interest", memberDeposits,
                        codes(SasraChart.BOSA_DEPOSITS, SasraChart.FOSA_SAVINGS, SasraChart.INTEREST_PAYABLE_ON_DEPOSITS),
                        "BOSA deposits (2100), FOSA savings (2110) and interest payable on deposits (2150)."),
                line("6.2", "Deposits from all other sources including interest", otherDeposits, List.of(), NO_ACCOUNT),
                subtotal("6.3", "Total deposits", totalDeposits), less("6.4 to 6.6",
                        "Deposits due to Saccos, banks and other financial institutions", BigDecimal.ZERO, List.of(), NO_ACCOUNT),
                total("6.8", "Net deposit liabilities", netDeposits));

        BigDecimal matured = gl.sum(SasraChart.MPESA_SUSPENSE, SasraChart.CHECKOFF_SUSPENSE, SasraChart.TRANSFER_SUSPENSE);
        BigDecimal within91 = gl.sum(SasraChart.ACCOUNTS_PAYABLE, SasraChart.DIVIDENDS_PAYABLE);
        BigDecimal otherLiabilities = matured.add(within91);
        List<Line> others = List.of(line("7.1", "Matured liabilities", matured,
                codes(SasraChart.MPESA_SUSPENSE, SasraChart.CHECKOFF_SUSPENSE, SasraChart.TRANSFER_SUSPENSE),
                "Unallocated M-Pesa receipts (2200), check-off remittances (2210) and transfer / share application suspense (2900), repayable"
                        + " on demand."),
                line("7.2", "Liabilities maturing within 91 days", within91,
                        codes(SasraChart.ACCOUNTS_PAYABLE, SasraChart.DIVIDENDS_PAYABLE),
                        "Accounts payable and accruals (2400) and dividends payable (2500)."),
                total("7.3", "Total other short-term liabilities", otherLiabilities),
                memo("", "External borrowings (not counted)", gl.balance(SasraChart.EXTERNAL_BORROWINGS),
                        codes(SasraChart.EXTERNAL_BORROWINGS),
                        "The ledger holds no maturity profile for borrowings (2300). Any part matured or due within 91 days must be added to 7.1 or"
                                + " 7.2, which lowers the ratio."));

        BigDecimal savingsDeposits = gl.sum(SasraChart.FOSA_SAVINGS, SasraChart.INTEREST_PAYABLE_ON_DEPOSITS);
        BigDecimal regBase = savingsDeposits.add(otherLiabilities);
        BigDecimal formBase = totalDeposits.add(otherLiabilities);
        BigDecimal regRatio = SasraRules.ratio(netLiquid, regBase);
        BigDecimal formRatio = SasraRules.ratio(netLiquid, formBase);
        List<Line> ratio = List.of(line("8.1", "Net liquid assets (5)", netLiquid, List.of(), ""),
                total("8.2", "Savings deposits and short-term liabilities (reg. 13(2))", regBase),
                memo("", "of which savings deposits payable on demand, with accrued interest", savingsDeposits,
                        codes(SasraChart.FOSA_SAVINGS, SasraChart.INTEREST_PAYABLE_ON_DEPOSITS),
                        "FOSA savings (2110) and interest payable on deposits (2150). Non-withdrawable BOSA deposits (2100) are not savings"
                                + " payable on demand."),
                memo("", "Total deposits and short-term liabilities (Form 2 line 8.2 as printed: 6.3 + 7.3)", formBase, List.of(),
                        "Shown for comparison; SASRA publishes this as the stressed ratio."));
        List<Test> tests = List.of(ratioTest("liquidity", "Liquidity ratio (liquid assets / savings deposits and short-term liabilities)",
                "Net liquid assets (5)", netLiquid, "Savings deposits and short-term liabilities", regBase, regRatio, SasraRules.LIQUIDITY,
                false, "Reg. 13(2): fifteen per cent of savings deposits and short term liabilities in liquid assets."),
                ratioTest("liquidity-all-deposits", "Stressed ratio: liquid assets / all deposits and short-term liabilities",
                        "Net liquid assets (5)", netLiquid, "Total deposits (6.3) and other short-term liabilities (7.3)", formBase,
                        formRatio, SasraRules.LIQUIDITY, true,
                        "Form 2 line 8.2 as printed divides by all deposits; reg. 13(2) and SASRA's published regulatory ratio use savings"
                                + " deposits. Shown for information; it does not decide the status."));
        List<Check> checks = List.of(balanceSheetCheck(gl), chartCheck(gl), unmappedLiabilitiesCheck(gl));
        List<String> notes = List.of(
                "Point-in-time figures at the end of the as-at date. Reg. 14(1) asks for the average of Wednesday balances in the month; that"
                        + " averaging is not applied.",
                "Monthly return, to reach SASRA by the 15th of the following month (reg. 14(2)).");
        Headline headline = new Headline("Liquidity ratio", regRatio, "percent", SasraRules.LIQUIDITY, summary(tests));
        return new SasraReturn(LIQUIDITY, "Liquidity statement", "Form 2 (SASRA2/002), regulations 13 and 14", LAYOUT_FORM, "Monthly",
                in.asAt().toString(), status(tests, checks, false), headline,
                List.of(new Section("Liquid assets (lines 1 to 5)", liquid), new Section("6 Deposit balances", deposits),
                        new Section("7 Other liabilities", others), new Section("8 Liquidity ratio", ratio)),
                tests, List.of(), checks, notes, null);
    }

    // ---------------------------------------------------------------- Form 3

    static String depositType(DepositPosition d) {
        if (d.depositType() == 200 || d.depositType() == 300) {
            return "Term";
        }
        return NON_WITHDRAWABLE_PRODUCTS.contains(d.productShortName()) ? "Non-withdrawable" : "Savings";
    }

    static SasraReturn deposits(SasraInputs in, Ledger gl) {
        String[] types = { "Non-withdrawable", "Savings", "Term" };
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        for (DepositPosition d : in.deposits()) {
            String key = DepositBand.of(d.balance()).name() + "|" + depositType(d);
            counts.computeIfAbsent(key, k -> new long[1])[0]++;
            amounts.merge(key, d.balance(), BigDecimal::add);
        }
        List<Row> rows = new ArrayList<>();
        int no = 1;
        for (DepositBand band : DepositBand.values()) {
            for (String type : types) {
                String key = band.name() + "|" + type;
                rows.add(new Row(List.of(Cell.of(no), Cell.of(band.getLabel()), Cell.of(type),
                        Cell.of(counts.getOrDefault(key, new long[1])[0]), Cell.of(amounts.getOrDefault(key, BigDecimal.ZERO))), false));
            }
            no++;
        }
        BigDecimal total = in.deposits().stream().map(DepositPosition::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        rows.add(new Row(List.of(Cell.of(""), Cell.of("TOTAL"), Cell.of(""), Cell.of(in.deposits().size()), Cell.of(total)), true));
        Table form = new Table("Statement of deposit return",
                List.of(new Column("no", "No.", "count"), new Column("range", "Range (KES)", "text"),
                        new Column("type", "Type of deposit", "text"), new Column("accounts", "No. of A/Cs", "count"),
                        new Column("amount", "Amount (KES)", "money")),
                rows);

        List<Row> byType = new ArrayList<>();
        for (String type : types) {
            List<DepositPosition> of = in.deposits().stream().filter(d -> depositType(d).equals(type)).toList();
            byType.add(new Row(List.of(Cell.of(type), Cell.of(of.size()),
                    Cell.of(of.stream().map(DepositPosition::balance).reduce(BigDecimal.ZERO, BigDecimal::add))), false));
        }
        byType.add(new Row(List.of(Cell.of("Total"), Cell.of(in.deposits().size()), Cell.of(total)), true));
        Table summaryTable = new Table("Totals by type of deposit", List.of(new Column("type", "Type of deposit", "text"),
                new Column("accounts", "No. of A/Cs", "count"), new Column("amount", "Amount (KES)", "money")), byType);

        List<Row> recon = new ArrayList<>();
        List<Check> checks = new ArrayList<>();
        Map<String, List<DepositPosition>> byProduct = new LinkedHashMap<>();
        for (DepositPosition d : in.deposits()) {
            byProduct.computeIfAbsent(d.productShortName(), k -> new ArrayList<>()).add(d);
        }
        Set<String> products = new TreeSet<>(DEPOSIT_CONTROL.keySet());
        products.addAll(byProduct.keySet());
        for (String product : products) {
            List<DepositPosition> accounts = byProduct.getOrDefault(product, List.of());
            BigDecimal members = accounts.stream().map(DepositPosition::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
            String glCode = DEPOSIT_CONTROL.get(product);
            String name = accounts.isEmpty() ? product : accounts.get(0).productName();
            if (glCode == null) {
                recon.add(new Row(List.of(Cell.of(name + " (" + product + ")"), Cell.of(""), Cell.of(accounts.size()), Cell.of(members),
                        Cell.of(""), Cell.of("")), false));
                checks.add(new Check("Product " + product + " has a deposit control account", false,
                        "No GL code is mapped for this product in the SASRA mapping; its balances cannot be reconciled."));
                continue;
            }
            BigDecimal ledger = gl.balance(glCode);
            BigDecimal diff = members.subtract(ledger);
            recon.add(new Row(List.of(Cell.of(name + " (" + product + ")"), Cell.of(glCode), Cell.of(accounts.size()), Cell.of(members),
                    Cell.of(ledger), Cell.of(diff)), false));
            checks.add(new Check("Members' " + product + " balances agree with GL " + glCode, diff.abs().compareTo(TOLERANCE) < 0,
                    "Accounts " + money(members) + ", ledger " + money(ledger) + ", difference " + money(diff) + "."));
        }
        Table reconTable = new Table("Reconciliation to the ledger",
                List.of(new Column("product", "Product", "text"), new Column("gl", "GL code", "text"),
                        new Column("accounts", "Accounts", "count"), new Column("members", "Members' balances (KES)", "money"),
                        new Column("ledger", "Ledger (KES)", "money"), new Column("difference", "Difference (KES)", "money")),
                recon);
        checks.add(chartCheck(gl));

        List<Line> memo = List.of(memo("", "Interest payable on deposits (not allocated to accounts)",
                gl.balance(SasraChart.INTEREST_PAYABLE_ON_DEPOSITS), codes(SasraChart.INTEREST_PAYABLE_ON_DEPOSITS),
                "The form asks for deposits including accrued interest. Interest accrued but not yet credited to members' accounts is held in"
                        + " 2150 and is not in the account balances above."));
        List<String> notes = List.of(
                "Each account is placed in a range by its balance at the end of the as-at date (per account, not per member).",
                "The printed ranges overlap at 100,000 and 300,000; each range here includes its upper figure.",
                "Non-withdrawable: BOSA deposits (BDEP). Savings: FOSA and other demand savings. Term: fixed and recurring deposit accounts.",
                "Monthly return, to reach SASRA by the 15th of the following month (reg. 24).");
        boolean reconciled = checks.stream().allMatch(Check::passed);
        Headline headline = new Headline("Total deposits", total, "money", null, in.deposits().size() + " accounts. "
                + (reconciled ? "Agrees with the ledger." : "Does not agree with the ledger: see the checks."));
        return new SasraReturn(DEPOSITS, "Statement of deposit return", "Form 3 (SASRA2/003), regulation 24",
                LAYOUT_FORM + " The form gives no rule for the overlapping ranges.", "Monthly", in.asAt().toString(),
                reconciled ? "information" : "unreconciled", headline, List.of(new Section("Memorandum", memo)), List.of(),
                List.of(form, summaryTable, reconTable), checks, notes, null);
    }

    // ---------------------------------------------------------------- Form 4

    static ClassifiedLoan classify(LoanPosition l) {
        LoanClass c = SasraRules.classify(l.daysInArrears(), l.instalmentsInArrears());
        String product = l.productShortName().isEmpty() ? l.productName() : l.productShortName() + " " + l.productName();
        return new ClassifiedLoan(l.loanId(), l.accountNo(), l.clientId(), l.memberNumber(), l.memberName(), product,
                l.outstandingPrincipal(), l.daysInArrears(), l.instalmentsInArrears(),
                l.oldestUnpaidDueDate() == null ? null : l.oldestUnpaidDueDate().toString(), c.getLabel(), l.rescheduled(),
                c.getProvisionRate(), SasraRules.requiredProvision(l.outstandingPrincipal(), c));
    }

    static SasraReturn riskClassification(SasraInputs in, Ledger gl) {
        List<ClassifiedLoan> loans = in.loans().stream().map(SasraCalculator::classify)
                .sorted(Comparator.comparingInt((ClassifiedLoan l) -> LoanClass.valueOf(l.loanClass().toUpperCase(Locale.ROOT)).ordinal())
                        .reversed().thenComparing(Comparator.comparingInt(ClassifiedLoan::daysInArrears).reversed())
                        .thenComparing(ClassifiedLoan::accountNo))
                .toList();
        List<Row> rows = new ArrayList<>();
        BigDecimal[] grand = { BigDecimal.ZERO, BigDecimal.ZERO };
        long grandCount = 0;
        int no = 1;
        for (boolean rescheduled : new boolean[] { false, true }) {
            long subCount = 0;
            BigDecimal subOutstanding = BigDecimal.ZERO;
            BigDecimal subProvision = BigDecimal.ZERO;
            for (LoanClass c : LoanClass.values()) {
                List<ClassifiedLoan> of = loans.stream().filter(l -> l.rescheduled() == rescheduled && l.loanClass().equals(c.getLabel()))
                        .toList();
                BigDecimal outstanding = of.stream().map(ClassifiedLoan::outstandingPrincipal).reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal provision = of.stream().map(ClassifiedLoan::requiredProvision).reduce(BigDecimal.ZERO, BigDecimal::add);
                rows.add(new Row(List.of(Cell.of(no++), Cell.of(c.getLabel()), Cell.of(c.getBand()), Cell.of(of.size()),
                        Cell.of(outstanding), Cell.of(c.getProvisionRate()), Cell.of(provision)), false));
                subCount += of.size();
                subOutstanding = subOutstanding.add(outstanding);
                subProvision = subProvision.add(provision);
            }
            rows.add(new Row(List.of(Cell.of(""), Cell.of(rescheduled ? "Sub-total: rescheduled / renegotiated loans" : "Sub-total"),
                    Cell.of(""), Cell.of(subCount), Cell.of(subOutstanding), Cell.of(""), Cell.of(subProvision)), true));
            grandCount += subCount;
            grand[0] = grand[0].add(subOutstanding);
            grand[1] = grand[1].add(subProvision);
        }
        rows.add(new Row(List.of(Cell.of(""), Cell.of("GRAND TOTAL"), Cell.of(""), Cell.of(grandCount), Cell.of(grand[0]), Cell.of(""),
                Cell.of(grand[1])), true));
        Table form = new Table("Portfolio ageing report",
                List.of(new Column("no", "No.", "count"), new Column("class", "Classification", "text"),
                        new Column("band", "Arrears", "text"), new Column("accounts", "A. No. of A/Cs", "count"),
                        new Column("outstanding", "B. Outstanding loan portfolio (KES)", "money"),
                        new Column("rate", "C. Required provision %", "percent"),
                        new Column("provision", "D. Required provision amount (KES)", "money")),
                rows);

        BigDecimal required = grand[1];
        BigDecimal held = gl.balance(SasraChart.LOAN_LOSS_PROVISION).negate();
        BigDecimal surplus = held.subtract(required);
        List<Line> provision = List.of(total("", "Required provision (grand total, column D)", required),
                line("", "Provision held", held, codes(SasraChart.LOAN_LOSS_PROVISION),
                        "Credit balance of the loan loss provision account (1390)."),
                total("", surplus.signum() >= 0 ? "Surplus provision" : "Provision shortfall", surplus.abs()));

        List<Row> recon = new ArrayList<>();
        List<Check> checks = new ArrayList<>();
        Map<String, BigDecimal> byProduct = new LinkedHashMap<>();
        Map<String, Long> countByProduct = new LinkedHashMap<>();
        for (LoanPosition l : in.loans()) {
            byProduct.merge(l.productShortName(), l.outstandingPrincipal(), BigDecimal::add);
            countByProduct.merge(l.productShortName(), 1L, Long::sum);
        }
        Set<String> products = new TreeSet<>(LOAN_PORTFOLIO.keySet());
        products.addAll(byProduct.keySet());
        for (String product : products) {
            BigDecimal loansTotal = byProduct.getOrDefault(product, BigDecimal.ZERO);
            String glCode = LOAN_PORTFOLIO.get(product);
            if (glCode == null) {
                recon.add(new Row(List.of(Cell.of(product), Cell.of(""), Cell.of(countByProduct.getOrDefault(product, 0L)),
                        Cell.of(loansTotal), Cell.of(""), Cell.of("")), false));
                checks.add(new Check("Loan product " + product + " has a portfolio account", false,
                        "No GL code is mapped for this product in the SASRA mapping; its loans cannot be reconciled."));
                continue;
            }
            BigDecimal ledger = gl.balance(glCode);
            BigDecimal diff = loansTotal.subtract(ledger);
            recon.add(new Row(List.of(Cell.of(product), Cell.of(glCode), Cell.of(countByProduct.getOrDefault(product, 0L)),
                    Cell.of(loansTotal), Cell.of(ledger), Cell.of(diff)), false));
            checks.add(new Check("Classified " + product + " loans agree with GL " + glCode, diff.abs().compareTo(TOLERANCE) < 0,
                    "Loans " + money(loansTotal) + ", ledger " + money(ledger) + ", difference " + money(diff) + "."));
        }
        Table reconTable = new Table("Reconciliation to the ledger",
                List.of(new Column("product", "Product", "text"), new Column("gl", "GL code", "text"),
                        new Column("accounts", "Loans", "count"), new Column("loans", "Outstanding principal (KES)", "money"),
                        new Column("ledger", "Ledger (KES)", "money"), new Column("difference", "Difference (KES)", "money")),
                recon);
        checks.add(chartCheck(gl));

        Test test = new Test("provision-cover", "Provision held against required provision", "amount", "Provision held (1390)", held, null,
                null, held, required, held.compareTo(required) >= 0, false,
                "Reg. 44(1): provisions of 1%, 5%, 25%, 50% and 100% of loans classified performing, watch, substandard, doubtful and loss.");
        List<Test> tests = List.of(test);
        BigDecimal nonPerforming = loans.stream()
                .filter(l -> !l.loanClass().equals(LoanClass.PERFORMING.getLabel()) && !l.loanClass().equals(LoanClass.WATCH.getLabel()))
                .map(ClassifiedLoan::outstandingPrincipal).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<String> notes = List.of(
                "Class: reg. 41(3) gives each class by days unpaid or by instalments outstanding; the worse of the two is used. Days are counted"
                        + " from the oldest instalment due before the as-at date and not fully paid by it.",
                "Provision base: outstanding principal (column B). Interest in suspense is not added, and the discounted value of securities"
                        + " (instruction columns E and F) is not deducted: that gives the higher, more prudent, provision.",
                "Rescheduled / renegotiated: an approved reschedule, re-age or re-amortisation on or before the as-at date.",
                "Non-performing loans (substandard, doubtful and loss): " + money(nonPerforming) + ".",
                "Quarterly return, to reach SASRA by the 15th of the month after the quarter (reg. 46).");
        Headline headline = new Headline("Provision held against required", held, "money", required,
                surplus.signum() >= 0 ? "Provision covers the requirement, with " + money(surplus) + " to spare."
                        : "Provision is short by " + money(surplus.abs()) + ".");
        return new SasraReturn(RISK_CLASSIFICATION, "Risk classification of assets and provisioning",
                "Form 4 (SASRA2/004), regulations 39 to 46", LAYOUT_FORM, "Quarterly", in.asAt().toString(), status(tests, checks, false),
                headline, List.of(new Section("Provisioning", provision)), tests, List.of(form, reconTable), checks, notes, loans);
    }

    // ---------------------------------------------------------------- shared

    static Check balanceSheetCheck(Ledger gl) {
        BigDecimal assets = gl.totalOfType(SasraInputs.ASSET);
        BigDecimal liabilities = gl.totalOfType(SasraInputs.LIABILITY);
        BigDecimal equity = gl.totalOfType(SasraInputs.EQUITY);
        BigDecimal surplus = gl.totalOfType(SasraInputs.INCOME).subtract(gl.totalOfType(SasraInputs.EXPENSE));
        BigDecimal diff = assets.subtract(liabilities).subtract(equity).subtract(surplus);
        return new Check("The ledger balances (assets = liabilities + equity + surplus)", diff.abs().compareTo(TOLERANCE) < 0,
                "Assets " + money(assets) + "; liabilities " + money(liabilities) + "; equity " + money(equity) + "; income less expenses "
                        + money(surplus) + "; difference " + money(diff) + ".");
    }

    static Check chartCheck(Ledger gl) {
        List<String> missing = SasraChart.EXPECTED.stream().filter(c -> !gl.has(c)).toList();
        return new Check("Every GL code the returns use exists in the chart of accounts", missing.isEmpty(),
                missing.isEmpty() ? "All " + SasraChart.EXPECTED.size() + " codes found." : "Missing: " + String.join(", ", missing) + ".");
    }

    static Check unmappedLiabilitiesCheck(Ledger gl) {
        List<String> unmapped = gl.codesOfType(SasraInputs.LIABILITY).stream()
                .filter(c -> !SasraChart.MAPPED_LIABILITIES.contains(c) && gl.balance(c).abs().compareTo(TOLERANCE) >= 0).toList();
        return new Check("No liability outside the SASRA mapping carries a balance", unmapped.isEmpty(),
                unmapped.isEmpty() ? "All liabilities with a balance are on a line of the return."
                        : "Not placed on any line: "
                                + String.join(", ", unmapped.stream().map(c -> c + " " + money(gl.balance(c))).toList())
                                + ". Decide whether each is a deposit or a short-term liability.");
    }

    static String status(List<Test> tests, List<Check> checks, boolean informationOnly) {
        if (checks.stream().anyMatch(c -> !c.passed())) {
            return "unreconciled";
        }
        if (informationOnly) {
            return "information";
        }
        return tests.stream().filter(t -> !t.informational()).allMatch(Test::compliant) ? "compliant" : "breach";
    }

    private static String summary(List<Test> tests) {
        List<Test> statutory = tests.stream().filter(t -> !t.informational()).toList();
        long failed = statutory.stream().filter(t -> !t.compliant()).count();
        if (failed == 0) {
            return statutory.size() == 1 ? "Meets the minimum." : "All " + statutory.size() + " statutory tests met.";
        }
        return failed + " of " + statutory.size() + " statutory tests not met: "
                + String.join("; ", statutory.stream().filter(t -> !t.compliant()).map(Test::label).toList()) + ".";
    }

    private static Test ratioTest(String code, String label, String numLabel, BigDecimal num, String denLabel, BigDecimal den,
            BigDecimal value, BigDecimal minimum, boolean informational, String rule) {
        return new Test(code, label, "ratio", numLabel, num, denLabel, den, value, minimum, SasraRules.complies(value, minimum),
                informational, rule);
    }

    private static Test amountTest(String code, String label, String numLabel, BigDecimal num, BigDecimal minimum, String rule) {
        return new Test(code, label, "amount", numLabel, num, null, null, num, minimum, num.compareTo(minimum) >= 0, false, rule);
    }

    private static Line line(String ref, String label, BigDecimal amount, List<String> codes, String derivation) {
        return new Line(ref, label, amount, codes, derivation, "item");
    }

    private static Line less(String ref, String label, BigDecimal amount, List<String> codes, String derivation) {
        return new Line(ref, label, amount, codes, derivation, "less");
    }

    private static Line subtotal(String ref, String label, BigDecimal amount) {
        return new Line(ref, label, amount, List.of(), "", "subtotal");
    }

    private static Line total(String ref, String label, BigDecimal amount) {
        return new Line(ref, label, amount, List.of(), "", "total");
    }

    private static Line memo(String ref, String label, BigDecimal amount, List<String> codes, String derivation) {
        return new Line(ref, label, amount, codes, derivation, "memo");
    }

    private static List<String> codes(String... codes) {
        return List.of(codes);
    }

    private static BigDecimal sum(BigDecimal... values) {
        return Arrays.stream(values).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static String money(BigDecimal value) {
        DecimalFormat f = new DecimalFormat("#,##0.00;(#,##0.00)", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        return "KES " + f.format(value.setScale(2, RoundingMode.HALF_UP));
    }

    /** GL balances by code, with a zero for a code the ledger lacks (reported separately by {@link #chartCheck}). */
    static final class Ledger {

        private final Map<String, GlBalance> balances;

        Ledger(Map<String, GlBalance> balances) {
            this.balances = Objects.requireNonNull(balances);
        }

        boolean has(String code) {
            return balances.containsKey(code);
        }

        BigDecimal balance(String code) {
            GlBalance b = balances.get(code);
            return b == null ? BigDecimal.ZERO : b.balance();
        }

        BigDecimal sum(String... codes) {
            return Arrays.stream(codes).map(this::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        List<String> codesOfType(int type) {
            return balances.values().stream().filter(b -> b.type() == type).map(GlBalance::code).sorted().toList();
        }

        BigDecimal totalOfType(int type) {
            return balances.values().stream().filter(b -> b.type() == type).map(GlBalance::balance).reduce(BigDecimal.ZERO,
                    BigDecimal::add);
        }
    }
}
