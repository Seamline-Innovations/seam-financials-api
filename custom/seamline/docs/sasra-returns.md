# SASRA statutory returns: regulatory basis and implementation

Module: `custom/seamline/sacco/sasra` (API `/fineract-provider/api/v1/seam/sasra/...`, permission `READ_SEAM_SASRA`).
UI: web app `src/app/seam/sasra/` (menu: SACCO → SASRA Returns).

Status legend: **Confirmed** means read in the primary source and cited. **Not confirmed** means it could not be verified. Where
something is not confirmed, the software uses the regulation's substance and says so on screen and in the Excel export.

## Sources

| # | Source | URL |
|---|---|---|
| S1 | Sacco Societies (Deposit-Taking Sacco Business) Regulations, 2010, Legal Notice 95 of 2010, Kenya Gazette Supplement No. 39, 18 June 2010 (made under s.68 of the Sacco Societies Act No. 14 of 2008). The gazetted text is on SASRA's site, 139-page PDF; the Second Schedule forms start at PDF p.84. | https://www.sasra.go.ke/download/sacco-society-regulations/ |
| S2 | SASRA, Sacco Supervision Annual Report 2025 (published 28 Sep 2026) | https://www.sasra.go.ke/download/sacco-supervision-annual-report-2025/ |
| S3 | Kenya Law version list for LN 95/2010 (could not be fetched; it blocks automated access) | https://new.kenyalaw.org/akn/ke/act/ln/2010/95/eng@2022-12-31 |
| S4 | Kenya News Agency, April 2026, on the Sacco Societies (Amendment) Bill No. 32 of 2025 | https://www.kenyanews.go.ke/sacco-reforms-to-strengthen-financial-stability-and-protect-members/ |
| S5 | ICPAK presentation on the SASRA regulations (deadlines) | https://www.icpak.com/wp-content/uploads/2017/05/cooperatives-sasra-regulations-CPA-Patrick-Kimani.pdf |

### Regulations in force

- **Confirmed:** LN 95/2010 is the regulation in force for deposit-taking SACCOs. S2 still cites it as "Regulations 2010" (S1, S2).
- **Confirmed:** the Non-Deposit-Taking Business Regulations 2020 (LN 82/2020) apply only to non-withdrawable-deposit-taking SACCOs (S2).
- **Not confirmed:** whether the "eng@2022-12-31" Kenya Law version (S3) changes anything of substance. It is assumed to be the Revised
  Edition consolidation only.
- **Not confirmed:** whether Amendment Bill 32/2025 has been enacted. It deals with the Deposit Guarantee Fund and central liquidity, not
  capital or returns (S2 §10.1, S4).

## Form 1: Capital adequacy return (SASRA2/001), regs 9 to 11

**Confirmed (S1):**

- **Reg. 9.** A Sacco must at all times hold:
  - (a) core capital of at least **KES 10,000,000**;
  - (b) core capital of at least **10% of total assets**;
  - (c) institutional capital of at least **8% of total assets**;
  - (d) core capital of at least **8% of total deposits**.
- **Minimum unchanged.** S2 Table 25 still shows KES 10 M.
- **Reg. 3 definitions:**
  - *Core capital*: "fully paid up members' shares, capital issued, disclosed reserves, retained earnings, grants and donations all of
    which are not meant to be expended unless on liquidation".
  - *Institutional capital*: "disclosed reserves, retained earnings, grants and donations". On the form this is core capital less share
    capital.
- **Reg. 11.** The return is monthly, to be received by the 15th of the following month.
- **Form lines:**
  - 1.1.1 to 1.1.7: share capital, statutory reserves, retained earnings, 50% of current-year net surplus after tax (a deficit in full),
    capital grants, general reserves, other reserves.
  - 1.1.8 sub-total.
  - Less 1.1.9 investments in subsidiaries and equity instruments of other institutions, and 1.1.10 other deductions.
  - 1.1.12 core capital, 1.1.13 institutional capital.
  - 2.1 to 2.10: on-balance sheet assets, with loans net of provisions and a reconciliation to the balance sheet.
  - 3: off-balance sheet assets.
  - 4.1 to 4.13: the ratios, the minimums and the excess or deficiency.
- **Instructions:**
  - Revaluation reserves are excluded.
  - Other reserves must be permanent and loss-absorbing.
  - There is no risk weighting: off-balance sheet items are added to total assets.

**Implementation (GL codes from conventions.md):**

| Line | Source |
|---|---|
| 1.1.1 | 3100 |
| 1.1.2 | 3200 |
| 1.1.3 | 3300 plus income less expenses posted before 1 January of the as-at year (not closed to retained earnings in the ledger) |
| 1.1.4 | 50% of income less expenses from 1 January to the as-at date; a deficit in full |
| 1.1.5 | nil (no account) |
| 1.1.6 | 3210 |
| 1.1.7 | nil; 3400 is shown as a memo and excluded |
| 1.1.9 | 1400 |
| 2.1 | 1100 |
| 2.2 | 1200 |
| 2.3 | 1110, 1210, 1120 |
| 2.4 | 1300 + 1310 + 1320 + 1390 (the provision is a credit balance) |
| 2.5 | 1400 |
| 2.6 | 1500 + 1510 |
| 2.7 | every other asset account, including 1130, 1350, 1600 and 1900 |
| 2.9 | sum of all asset accounts |
| 4.4 | 2100 + 2110 + 2150 |

Defects in the official text, and the choices made:

- The 1.1.8 instruction says "1.1.1 to 1.1.5", but the form says 1.1.1 to 1.1.7. **The form is followed.**
- The 1.1.12 instruction is worded backwards. The form's "1.1.8 less 1.1.11" is used.
- Form 8 prints the institutional capital minimum as 10%, but reg. 9(c) says 8%. **8% is used.**

Not confirmed, or assumptions:

- No tax charge or proposed dividend is posted in the ledger, so line 1.1.4 is before tax and dividends. The screen says this line is
  overstated if either applies.
- The financial year is taken as the calendar year.
- SASRA's current electronic template could not be checked. The layout follows the 2010 schedule.
- Amounts are shown in shillings, not KSh '000.

## Form 2: Liquidity statement (SASRA2/002), regs 13 and 14

**Confirmed (S1):**

- **Reg. 13(2):** "fifteen per cent of its savings deposits and short term liabilities in liquid assets".
- **Reg. 3:** "savings" means deposits payable on demand.
- **Reg. 13(3), liquid assets:**
  - notes and coins;
  - balances at banks, net of balances owed to them;
  - treasury bills, and bonds traded in the secondary market;
  - deposits at other Saccos of 90 days or less, net;
  - others as the Authority specifies.
- **Reg. 14(1):** use the average of Wednesday balances in the month.
- **Reg. 14(2):** the return is monthly, by the 15th.
- **Form lines:**
  - 1 notes and coins;
  - 2 bank balances, less time deposits over 90 days and less overdrafts;
  - 3 balances with other institutions;
  - 4 treasury bills and bonds;
  - 5 net liquid assets;
  - 6 deposits (6.3 total);
  - 7 other liabilities (7.1 matured, 7.2 maturing within 91 days);
  - 8 ratio, minimum 15%.

**Conflict on the ratio base:**

- Form 2 line 8.2 as printed is total deposits (6.3) + 7.3.
- Reg. 13(2), and SASRA's published regulatory ratio (S2 Tables 25 and 41: "Liquid Assets/Savings Deposits + Short Term
  Liabilities"), use savings deposits.
- S2 publishes the all-deposits figure separately as a "stressed ratio" (sector 2025: 63.49% regulatory against 17.91% stressed).
- **Implementation:**
  - **The status follows the reg. 13(2) basis:** FOSA savings 2110, plus 2150, plus 7.3.
  - The Form 2 line 8.2 basis is also computed and shown, marked "information only".

**Implementation:**

| Line | Source |
|---|---|
| 1.1 | 1100 |
| 2.1 | 1110 + 1210. The conventions keep only fixed deposits of 91 days or less in 1210; line 2.2 is nil with a note. |
| 4.1 and 4.2 | 1200 (bills and bonds are not split) |
| 6.1 | 2100 + 2110 + 2150 |
| 7.1 | 2200 + 2210 + 2900 |
| 7.2 | 2400 + 2500 |

Not counted, each shown as a memo with its reason:

- 1120 M-Pesa: reg. 13(3) does not name mobile money.
- 1130 check-off receivable: not liquid.
- 2300 external borrowings: no maturity profile in the ledger. The screen says to add any matured part, or any part due within 91 days.

A check flags any other liability with a balance.

Not confirmed:

- Whether SASRA's current template uses savings or total deposits on line 8.2.
- Whether BOSA (non-withdrawable) deposits are outside "savings". The figures in S2 imply that they are; no text says so.
- Wednesday averaging is not applied; figures are as at the end of the as-at date. The screen says so.

## Form 3: Statement of deposit return (SASRA2/003), reg. 24

**Confirmed (S1, gazette p.421 page image):**

- **Reg. 24:** monthly, by the 15th, on non-withdrawable and withdrawable deposits.
- **Columns:** No. | Range | Type of deposit | No. of A/Cs | Amount (KSh '000).
- **Ranges, as printed:** "Less than 50,000", "50,000 to 100,000", "100,000 to 300,000", "300,000 to 1,000,000", "Over 1,000,000".
- **Rows:** each range is split into Non-withdrawable, Savings and Term. There is a TOTAL row.
- **Footnote:** "To include accrued interest and any other form of deposit".

**Implementation:**

- Banding is **per account**, by the account's balance at the end of the as-at date.
- Deposit types:
  - **Non-withdrawable:** product BDEP.
  - **Term:** Fineract fixed (200) and recurring (300) deposit accounts.
  - **Savings:** all other savings accounts.
- **Overlapping ranges.** The printed ranges overlap at 100,000 and 300,000. Each range here includes its upper figure: 100,000 falls in
  "50,000 to 100,000" and 300,000 in "100,000 to 300,000".
- **Accrued interest.** Interest accrued in 2150 but not yet credited to members is shown as a memo, because it is not in the account
  balances.
- **Reconciliation.** Each product's account total is reconciled to its control account (BDEP → 2100, FSAV → 2110). If they do not agree,
  the return is marked "Does not reconcile".

Not confirmed:

- Which range a boundary figure belongs in.
- Whether banding is per account or per member.
- Whether current templates changed the ranges.

## Form 4: Risk classification of assets and provisioning (SASRA2/004), regs 39 to 46

**Confirmed (S1):**

- **Reg. 41(3) classes.** Each class is defined by days unpaid **or** by instalments outstanding:

  | Class | Days unpaid | Instalments outstanding |
  |---|---|---|
  | Performing | up to date | — |
  | Watch | 1 to 30 | 1 |
  | Substandard | 31 to 180 | 2 to 6 |
  | Doubtful | 181 to 360 | 7 to 12 |
  | Loss | over 360 | more than 12 |

- **Reg. 44(1) provision rates:** 1%, 5%, 25%, 50% and 100%, in the order of the classes above. S2 Table 32 gives the same rates.
- **Reg. 40(2):** a missed interest-only payment makes the whole principal delinquent.
- **Reg. 41(4):** restructured loans are reported separately.
- **Reg. 46:** the return is **quarterly**, by the 15th of the month after the quarter.
- **Form columns:** A No. of A/Cs, B Outstanding loan portfolio, C Required provision %, D Required provision amount.
- **Form rows:** rows 1 to 5 are the classes, then a sub-total. Rows 6 to 10 repeat the classes for rescheduled or renegotiated loans,
  then a sub-total. A grand total follows.
- **Instructions.** They add a column E for the discounted value of securities and a column F (D less E). These apply to substandard,
  doubtful and loss only. Columns E and F are **not printed on the form**.

**Implementation:**

- **Days in arrears** = as-at date minus the due date of the oldest instalment that fell due before the as-at date and had not been fully
  paid by it. "Fully paid by it" uses Fineract's `obligations_met_on_date`, set after Fineract's own allocation.
- **Instalments in arrears** = the number of such instalments.
- **Class** = the worse of the class by days and the class by instalments (the regulation's "or").
- **Boundary tests:** 0, 1, 30, 31, 180, 181, 360, 361 days and 0, 1, 2, 6, 7, 12, 13 instalments.
- **Base** = outstanding principal: Fineract's principal balance after the last transaction on or before the as-at date.
- **Required provision** = base × rate, rounded HALF_UP to cents.
- **Not applied, which is more prudent:**
  - Interest in suspense is not added.
  - Security is not netted (columns E and F).
- **Rescheduled** = an approved reschedule request, or a re-age or re-amortisation, on or before the as-at date.
- **Provision held** = credit balance of 1390 as at the date. It is compared with the required total. If held is less than required, the
  return is "Not compliant".
- **Reconciliation.** Classified principal per product is reconciled to 1300, 1310 and 1320. A difference makes the return "Does not
  reconcile".

Not confirmed:

- How the discounted value of security is computed, and whether SASRA still accepts it.
- How the IFRS 9 circular SASRA/700/721/VOL.I(134) of 2 Oct 2018 interacts with the reg. 44 rates (the circular was not read).

## Deadlines (S1, S2 Appendix I, S5)

| Form | Return | Frequency |
|---|---|---|
| Forms 1 to 3 | capital, liquidity, deposits | Monthly, by the 15th of the following month |
| Form 4 | risk classification | Quarterly, by the 15th |
| Form 5 | investments | Quarterly. Not built. |
| Forms 6 and 7 | financial position, comprehensive income | Monthly and annually. Not built. |
| Form 8 | other disclosures | Annually. Not built. |

## How the figures are read (all inside Fineract, one SQL statement each, any past date)

- **GL balance as at D.** Sum of `acc_gl_journal_entry` with `entry_date <= D`, per detail `acc_gl_account`, in natural sign. Reversals
  are posted as opposite entries, so they net out. This does not depend on the running-balance job.
- **Loans.**
  - Selected: `m_loan` disbursed on or before D and not closed by D.
  - Outstanding principal: `outstanding_loan_balance_derived` of the last non-reversed principal-bearing `m_loan_transaction` on or
    before D.
  - Arrears: from `m_loan_repayment_schedule` (`duedate`, `obligations_met_on_date`, `completed_derived`).
- **Deposits.** `running_balance_derived` of the last non-reversed `m_savings_account_transaction` on or before D, for accounts active
  at D.

## Control checks on every return

- **The ledger balances:** assets = liabilities + equity + (income − expenses).
- **Expected GL codes.** Every GL code the returns use exists.
- **Liabilities.** No liability outside the mapping carries a balance (Form 2).
- **Form 1 line 2.10 is nil.**
- **Members' balances.** Per-product member balances equal their control accounts (Form 3).
- **Loans.** Classified loans equal the loan portfolio accounts (Form 4).

If any check fails, the return shows "Does not reconcile" and the failed check, rather than a compliance verdict.
