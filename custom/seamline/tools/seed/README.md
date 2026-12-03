# SACCO demo data loader (`seed.py`)

**Synthetic demo data only.** The members, names, phone numbers, payroll numbers, employers and balances are all made up. Do not load this into a tenant that holds real member data.

`seed.py` sets up a Fineract tenant the way the services repo's `docs/conventions.md` describes. It then fills it with a believable small deposit-taking SACCO of roughly KES 55–60 million in total assets. It uses the Python 3 standard library only.

## Run (from the fork root)

```
FINERACT_PASSWORD=... python3 -I custom/seamline/tools/seed/seed.py --url http://localhost:8080/fineract-provider/api/v1/ --user mifos [--tenant default]
```

- `--phase foundations` loads only the set-up, members, accounts and employment rows.
- `--insecure` accepts a self-signed TLS certificate.
- `--workers N` sets the number of parallel requests (6 by default).

The password is read only from `FINERACT_PASSWORD`.

A full run on an empty local Fineract takes well under a minute. Running it again changes nothing. Every item is looked up by a stable key first: name, short name, GL code, externalId, receipt number or journal reference.

When the run finishes, it prints the counts, the loans in each arrears band, total deposits, total loans and the balance-sheet ratios.

The history is planned against a fixed date, `--as-of`, which defaults to 2026-11-28, and uses `random.Random(2026)`. That way every run and every server gets the same data. Keep `--as-of` unchanged on later runs of the same tenant.

## What it creates

- **Set-up**
  - the KES currency
  - offices: `Nairobi Branch` and `Thika Branch` under `Head Office`
  - payment types: `Cash`, `M-Pesa`, `Check-off` and `Bank Transfer`
  - the chart of accounts, keyed by GL code
  - the `Employer` code (EMP001 to EMP003 in each value's description) and `Gender` values
  - the `seam_member_employment` datatable
  - the `SASRA Arrears` delinquency bucket (1–30, 31–180, 181–360 and 361+ days)
- **Products**: `BDEP` (5% p.a., interest posted annually), `FSAV` (2%), `SHC` (KES 100 per share), and the loans `DEVL`, `EMRL` and `SCHL` (12% p.a. on a declining balance). All use cash-based accounting. Each payment type maps to its own fund source: Cash to 1100, Bank Transfer to 1110, M-Pesa to 1120 and Check-off to 1130.
- **Members**: 70 members, `M1001` to `M1070`, held as client `externalId`.
  - 60 are on check-off: 21 with Mavuno Tea, 20 with Jamii Hospital and 19 with Upendo Academy. Each has an employment row.
  - 10 pay by M-Pesa.
  - Every member has a `BDEP` and an `SHC` account, and about 60 have an `FSAV` account. Account external ids are `M1001-BDEP`, `M1001-FSAV` and `M1001-SHC`.
- **History**: members joined 18 to 30 months ago. The history includes:
  - the balance brought forward from the previous system
  - monthly BOSA deposits (Check-off on the 25th, or M-Pesa)
  - monthly share purchases until 200 shares
  - FOSA deposits and withdrawals
  - annual interest for completed years, which Fineract dates 1 January
- **Loans**: 74 loans with external ids `M1001-L1` and so on. Each one goes through back-dated submit, approve and disburse, followed by repayment history.

  | Band | Loans | How the history is planned |
  |---|---|---|
  | Performing | 57 | Paid up to date. The next due date falls between the 5th and the 25th, so it stays clear of the demo week. |
  | Watch (1–30 days) | 6 | Instalments are paid part-way through the loan, then stop, sometimes after a partial payment. The oldest unpaid instalment is 8–22 days overdue. |
  | Substandard (31–180 days) | 5 | Same, with the oldest unpaid instalment 60–150 days overdue. |
  | Doubtful (181–360 days) | 3 | Same, 200–330 days overdue. |
  | Loss (over 360 days) | 3 | Same, 400–600 days overdue. |

  Every DEVL loan has 2 guarantors, who are other members pledging their BDEP accounts.
- **Journal entries**, each with reference number `SEED-...`:
  - opening balances, including the loan loss provision brought forward against retained earnings
  - monthly staff and admin costs, investment income, and loan fees and commissions
  - each employer's monthly check-off remittance (1130 to 1110)
  - the monthly M-Pesa sweep (1120 to 1110)
  - the current year's loan loss provision increase to the SASRA requirement (1, 5, 25, 50 and 100% of principal outstanding by band), charged to 5400 in equal monthly entries from January to the as-of month
- **Jobs**: it runs Fineract's `Update Non Performing Assets` and `Update Accounting Running Balances` jobs.

## Departures from `docs/conventions.md` (other modules should know)

1. **Extra GL accounts.** Fineract requires these two; nothing else uses them.
   - **1900** "Inter-account Transfers Suspense - Loans" (asset): Fineract needs an asset account for transfers in suspense on loan products.
   - **2900** "Inter-account Transfers and Share Application Suspense" (liability): transfers in suspense for savings, and share purchases awaiting approval.
2. **Share purchases post to 1110 (bank).** Share products allow only one reference account and can't map payment types. Only savings and loan transactions use the Check-off (1130) and M-Pesa (1120) payment types. Share purchases paid by M-Pesa (paybill account `M1001-SH`, or the member portal) are the exception: the M-Pesa module adds a journal moving each one's debit from 1110 to 1120.
3. **Loans use cash-based accounting.** Interest is recognised when it is received, so 1350 Interest Receivable stays at zero. Loan appraisal, ledger and statement fees are booked as monthly summary journals to 4200, not as Fineract loan charges.
4. **The 200-share paid-up rule is policy, not a product setting.** The SHC product minimum is 1 share, because members buy up to 200 over time. `monthly_shares` in the datatable drops to 0 once a member is fully paid up.
5. **The dropdown column is `Employer_cd_Employer`.** Fineract names the `Employer` dropdown column this way, both when writing a row and when reading it back with `GET datatables/seam_member_employment/{clientId}`.
6. **Decimal places.** Savings and share products use 0 decimal places (whole shillings); loans use 2.
7. **Gender values.** The seed adds `Female` and `Male` to the system Gender code, which Fineract ships empty.
8. **Arrears days.** A loan's `delinquent.delinquentDays` is returned only with `GET loans/{id}?associations=collection`. `delinquencyRange` (the SASRA band) comes back on a plain `GET`.
9. **Savings interest.** The nightly "Post Interest For Savings" job did not post interest on back-dated accounts. The seed calls `postInterest` on each savings account instead, which posts completed years only.
10. **Global configuration.** The seed turns on `allow-transactions-on-non-workingday`. It requires `allow-backdated-transaction-before-interest-posting` to be on, which is Fineract's default.

## Member portal access (demo)

The seed creates no portal access: a member can't sign in to the member portal (`/member/`) until staff issue a one-time PIN. Do this
after Fineract runs the `portal` module (its changelog adds the permissions):

1. Run `sacco_roles.py` again. Teller gets `READ_SEAM_PORTALACCESS` and `ISSUEPIN_SEAM_PORTALACCESS`, and Loans Officer also gets
   `DISABLE_SEAM_PORTALACCESS`. Run it only after the deploy, because it stops on permission codes Fineract doesn't know yet.
2. Open the demo member in the staff app and choose **Portal access**, then **Issue one-time PIN**. You can also call
   `POST /fineract-provider/api/v1/seam/portal-access/{clientId}/issue-pin` as a signed-in staff user. The PIN is shown once.
3. The member signs in at `/member/` with their member number (`M1001`) and that PIN. They must set their own PIN before anything else.
