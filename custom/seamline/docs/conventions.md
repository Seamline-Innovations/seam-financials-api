# Seam Financials: shared conventions

The contract between the SACCO demo data (tools/seed), check-off, M-Pesa and SASRA returns. Change it here first.

## Fineract set-up (created by tools/seed, idempotently)

- Tenant `default`. Organisation currency **KES** (0 decimal places shown, amounts in whole shillings for contributions; loans may carry cents).
- Offices: `Head Office` (root), branches `Nairobi Branch`, `Thika Branch`.
- **Members** are Fineract clients (legal form person). **Member number** = client `externalId`, format `M` + 4 digits (`M1001`…).
  It is what members type as the M-Pesa account number and what employers' payroll systems carry.
- Payment types: `Cash`, `M-Pesa` (isCashPayment false), `Check-off`, `Bank Transfer`.

### Employers and payroll numbers

- Fineract code **`Employer`**, one code value per employer, with the employer's check-off code in the code value's description, e.g.
  `Mavuno Tea Factory Ltd` (description `EMP001`), `Jamii Referral Hospital` (`EMP002`), `Upendo Academy` (`EMP003`).
- Datatable **`seam_member_employment`** on `m_client`, single row per client:
  - `Employer` (code lookup on `Employer`, column name in API: `Employer_cd_employer`… use Fineract's naming: create the column as
    `{"name": "Employer", "type": "Dropdown", "code": "Employer"}`; read it back via `GET datatables/seam_member_employment/{clientId}`)
  - `payroll_number` (String 30)
  - `monthly_deposit` (Decimal): the member's agreed monthly BOSA deposit contribution
  - `monthly_shares` (Decimal): agreed monthly share capital contribution (0 when fully paid up)
- Members not on check-off have no row (they pay by M-Pesa or cash).

### Products (short names are the stable keys; look products up by short name, never by id)

| Short name | Product | Type | Notes |
|---|---|---|---|
| `BDEP` | BOSA Deposits | Savings | Non-withdrawable by policy (no withdrawals posted); earns interest on deposits annually; loan security (3× rule) |
| `FSAV` | FOSA Savings | Savings | Withdrawable; ordinary savings |
| `SHC`  | Share Capital | Share product | KES 100 per share; minimum 200 shares (KES 20,000) to be fully paid up |
| `DEVL` | Development Loan | Loan | 12% p.a. declining balance, monthly, up to 48 months, up to 3× BOSA deposits, 2+ guarantors |
| `EMRL` | Emergency Loan | Loan | 12% p.a., monthly, up to 12 months |
| `SCHL` | School Fees Loan | Loan | 12% p.a., monthly, up to 12 months |

Each member has one `BDEP` account; most have one `FSAV`; all have one `SHC` account.

### Chart of accounts (GL codes are the stable keys; SASRA returns map by these codes)

| GL code | Name | Type | Usage |
|---|---|---|---|
| 1100 | Cash in Hand | Asset | Cash payment type fund source |
| 1110 | Cash at Bank - Operations | Asset | Bank Transfer fund source |
| 1120 | M-Pesa Paybill Clearing | Asset | M-Pesa payment type fund source |
| 1130 | Check-off Receivable / Clearing | Asset | Check-off payment type fund source |
| 1200 | Government Securities (T-Bills/Bonds) | Asset | Liquid investments |
| 1210 | Fixed Deposits with Banks | Asset | Liquid investments (≤ 91 days) |
| 1300 | Loans to Members - Development | Asset | DEVL loan portfolio |
| 1310 | Loans to Members - Emergency | Asset | EMRL loan portfolio |
| 1320 | Loans to Members - School Fees | Asset | SCHL loan portfolio |
| 1350 | Interest Receivable on Loans | Asset | |
| 1390 | Loan Loss Provision | Asset (contra, credit balance) | |
| 1400 | Investment in Co-operative Bank Shares | Asset | Non-liquid investment |
| 1500 | Property and Equipment | Asset | |
| 1510 | Accumulated Depreciation | Asset (contra) | |
| 1600 | Prepayments and Other Assets | Asset | |
| 2100 | Members' BOSA Deposits | Liability | BDEP control |
| 2110 | FOSA Savings | Liability | FSAV control |
| 2150 | Interest Payable on Deposits | Liability | |
| 2200 | M-Pesa Suspense (Unallocated Receipts) | Liability | Paybill receipts not yet matched to a member |
| 2210 | Check-off Suspense (Unallocated Remittances) | Liability | |
| 2300 | External Borrowings | Liability | |
| 2400 | Accounts Payable and Accruals | Liability | |
| 2500 | Dividends Payable | Liability | |
| 3100 | Share Capital | Equity | SHC control |
| 3200 | Statutory Reserve | Equity | Institutional capital |
| 3210 | General Reserve | Equity | Institutional capital |
| 3300 | Retained Earnings | Equity | Institutional capital |
| 3400 | Revaluation Reserve | Equity | |
| 4100 | Interest Income on Loans | Income | |
| 4200 | Fees and Commissions | Income | |
| 4300 | Penalty Income | Income | |
| 4400 | Investment Income | Income | |
| 5100 | Interest Expense on Deposits | Expense | |
| 5200 | Staff Costs | Expense | |
| 5300 | Administrative Expenses | Expense | |
| 5400 | Loan Loss Provision Expense | Expense | |

Opening balances (journal entries dated at the start of the demo history) give a realistic balance sheet: cash, bank, government
securities, fixed deposits, property, reserves and retained earnings, external borrowings, so liquidity and capital ratios compute.

### Demo history

- About 60 members across the three employers (roughly 15–20 each) plus ~10 non-check-off members.
- Accounts opened 18–30 months before today; monthly deposits and share contributions posted historically.
- Loans across every SASRA arrears band on today's date: performing (0 days), watch (1–30), substandard (31–180),
  doubtful (181–360) and loss (over 360), by back-dating disbursements and leaving some instalments unpaid. Guarantors on DEVL loans.

## M-Pesa

- Paybill **account number** rules (case-insensitive, spaces ignored):
  - `M1001`: member's default allocation: overdue loan instalments first (oldest loan first), the rest to BOSA deposits.
  - `M1001-D` BOSA deposits; `M1001-S` FOSA savings; `M1001-L` the member's oldest active loan; a Fineract loan or savings account number
    goes straight to that account.
  - `M1001-SH` share capital (the `SHC` account): whole shares at the product's unit price; any part of a share goes to BOSA deposits.
    Posted as Fineract's apply-and-approve additional shares, with a journal moving the debit from the share product's fund source
    (1110) to M-Pesa clearing (1120).
  - Anything else: M-Pesa suspense (GL 2200) until a person allocates it.
- Every M-Pesa receipt number is posted at most once (unique key), with the receipt as the Fineract transaction's receipt number.
- Callbacks (no sign-in; never contain the word "mpesa", which Daraja rejects in URLs), each with a secret path token:
  - `/fineract-provider/api/v1/seam/pay/stk/{token}/callback`
  - `/fineract-provider/api/v1/seam/pay/c2b/{token}/validation`, `/fineract-provider/api/v1/seam/pay/c2b/{token}/confirmation`
- Modes: `Simulator` (default for demos without Daraja credentials: completes a prompt as paid with a receipt starting `SIM`, labelled
  simulated), `Sandbox` (Daraja sandbox, credentials from configuration), `Production` (not enabled in this phase).

## Where the code lives

- Backend: Fineract **custom modules** in this fork, `custom/seamline/sacco/<module>` (`checkoff`, `mpesa`, `portal`, `sasra`), each following
  Fineract's custom-module pattern (see `custom/acme/note`): a Spring Boot auto-configuration ("starter"), JAX-RS resources, services,
  and its own Liquibase changelog under `db/custom-changelog/` with tables prefixed `seam_` (`seam_checkoff_*`, `seam_mpesa_*`,
  `seam_sasra_*`). Core Fineract files are not edited.
- API: `/fineract-provider/api/v1/seam/<module>/...` (signed-in Fineract users; Fineract's own authentication, tenant header and
  permissions). Each module registers its own permissions in its changelog (e.g. `READ_SEAM_CHECKOFF`, `POST_SEAM_CHECKOFF`,
  `READ_SEAM_SASRA`) so roles can be given them in Fineract's admin screens; `ALL_FUNCTIONS` covers all.
- M-Pesa callbacks are the only unauthenticated endpoints: `/fineract-provider/api/v1/seam/pay/...` with a secret path token
  (nginx injects the `Fineract-Platform-TenantId` header for them). Postings from callbacks run inside Fineract as its system user.
- UI: the web app fork, `src/app/seam/<module>/`, calling `SeamApiService` with paths relative to `seam/` (sent to Fineract's API).
- Money is `BigDecimal`, never double; rounding HALF_UP to 2 decimals unless stated. Posting through Fineract's own services/commands
  so accounting, maker-checker and audit apply.
- Demo data loader: `custom/seamline/tools/seed/seed.py`.

## Member portal (self-service)

Members of the SACCO use it on their phones at `https://<host>/member/`. Staff issue access from the member's page in the staff app.

### Sign-in

- **Member number** (client `externalId`, e.g. `M1001`, case-insensitive) **+ 6-digit PIN**. No SMS in this phase.
- Staff issue a **one-time PIN** (shown once to the staff member, never stored in clear). At first sign-in with it the member must set
  their own PIN before anything else. A PIN may not be all one digit or a straight run (`123456`, `654321`) and not the member's
  date of birth (DDMMYY) if known.
- PINs are stored with a slow hash (BCrypt). Five wrong PINs in a row lock the access for 15 minutes; the attempt counter resets
  on success. Staff can disable access or issue a new one-time PIN (which also unlocks).
- Session: opaque random token (32 bytes, URL-safe base64) sent as `Authorization: Bearer <token>`; only its SHA-256 is stored.
  Expires after 10 minutes without a request and at most 12 hours after sign-in. Sign-out deletes it.
- Only active members (client status active) with access enabled may sign in. Error messages never say whether the member
  number exists ("Member number or PIN is wrong").

### API

Member endpoints: `/fineract-provider/api/v1/seam/portal/...`, outside Fineract's own sign-in (own filter chain, like the M-Pesa
callbacks; nginx injects `Fineract-Platform-TenantId: default`). Every read is scoped to the signed-in member's client id: an id
in a path that is not the member's own gives 404. Amounts are numbers in KES; dates `yyyy-MM-dd`.

| Method and path | Body / query | Answer |
|---|---|---|
| `POST auth/login` | `{memberNo, pin}` | `{token, mustChangePin, member: Me}`; 401 `{message}` when wrong or locked (locked says until when) |
| `POST auth/change-pin` | `{currentPin, newPin}` | 204; 400 `{message}` when the new PIN breaks a rule |
| `POST auth/logout` | | 204 |
| `GET me` | | `Me = {memberNo, name, firstName, phone (masked except last 3), office, employer, joinedOn}` |
| `GET summary` | | `{deposits: Account, savings: Account[], shares: {shares, value, minimumShares, minimumValue, accountId}, loans: Loan[], guaranteesGiven: Guarantee[], asOf}` |
| `GET savings/{accountId}/statement` | `from`, `to` (default last 90 days) | `{account: Account, opening, closing, lines: [{date, description, reference, debit, credit, balance}]}` |
| `GET loans/{loanId}` | | `Loan` plus `schedule: [{n, dueDate, principal, interest, fees, total, paid, status: paid|due|overdue|future}]`, `guarantors: [{name, memberNo, amount}]`, `transactions: [{date, type, amount, reference}]` |
| `GET shares/statement` | | `{lines: [{date, description, shares, amount}]}` |
| `POST pay` | `{target: "deposits" \| "savings" \| "shares" \| "loan", loanId?, amount, phone?}` | M-Pesa STK prompt through the M-Pesa module (same account-reference rules: `M1001-D`, `-S`, loan account number; shares go to the share account). Phone defaults to the member's mobile. `{paymentId, status, message}` |
| `GET pay/{paymentId}` | | `{status: pending|paid|failed|cancelled, receipt?, message}` (only the member's own prompts) |
| `GET loan-products` | | `[{shortName, name, maxAmount, maxTermMonths, rate, minGuarantors}]` with `maxAmount` for this member (DEVL: 3 × BOSA deposits less outstanding DEVL balance) |
| `POST loan-requests` | `{productShortName, amount, termMonths, purpose, guarantorMemberNos: []}` | Creates a Fineract loan **application** (status submitted and pending approval) for the member through Fineract's own command, with a note "Requested by the member through the member portal: <purpose>" and the guarantors added. `{loanId, accountNo, status}`; 400 `{message}` with the reason when a rule fails (over maximum, unknown or inactive guarantor, own number as guarantor) |
| `GET loan-requests` | | the member's loans in submitted / approved-not-disbursed state |

`Account = {id, accountNo, product, shortName, balance, available}`. `Loan = {id, accountNo, product, shortName, principal,
outstanding, nextDueDate, nextDueAmount, arrears, daysInArrears, status}`. `Guarantee = {loanAccountNo, borrower (first name + initial),
amount, loanStatus}`.

Staff endpoints (Fineract sign-in and permissions): `/fineract-provider/api/v1/seam/portal-access/...`

| Method and path | Permission | Answer |
|---|---|---|
| `GET {clientId}` | `READ_SEAM_PORTALACCESS` | `{enabled, status: none|pin-issued|active|locked|disabled, lastSignIn, lockedUntil, portalUrl}` |
| `POST {clientId}/issue-pin` | `ISSUEPIN_SEAM_PORTALACCESS` | `{oneTimePin, portalUrl}`: shown once; also enables and unlocks |
| `POST {clientId}/disable` | `DISABLE_SEAM_PORTALACCESS` | 204; ends the member's sessions |

Tables: `seam_portal_access` (client_id unique, pin_hash, must_change_pin, enabled, failed_attempts, locked_until, last_sign_in,
issued_by, issued_on), `seam_portal_session` (token_hash, client_id, created_at, last_seen_at), `seam_portal_audit` (client_id, event,
at, ip). Loan requests from the portal run as Fineract's system user, whose portal role allows only creating loan applications
and guarantors (`CREATE_LOAN`, `CREATE_GUARANTOR`).

### UI

- Member portal: a separate, phone-first Angular application in the web-app workspace (`projects/member-portal`), served by the web
  image at `/member/` with the Seam Financials brand (plum `#82176d`, light and dark) and Angular Material components.
- Staff app: on the member's page, "Portal access" (status, issue one-time PIN, disable) next to the member tasks.
