#!/usr/bin/env python3
"""Seam Financials SACCO demo data loader for Apache Fineract.

Creates the set-up described in the services repo docs/conventions.md (offices, KES, payment types, Employer code,
seam_member_employment datatable, products by short name, chart of accounts by GL code) and a synthetic
SACCO history: ~70 members, monthly BOSA deposits and share contributions, FOSA savings activity,
opening-balance and monthly journal entries, and loans in every SASRA arrears band.

All people, numbers and employers are synthetic. Standard library only.

    FINERACT_PASSWORD=... python3 -I custom/seamline/tools/seed/seed.py --url http://localhost:8080/fineract-provider/api/v1/ --user mifos

Idempotent: everything is looked up by a stable key (names, short names, GL codes, client externalId, account
externalId, receipt numbers, journal reference numbers) and skipped when it exists.
"""

import argparse
import base64
import calendar
import datetime as dt
import json
import os
import random
import ssl
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from decimal import ROUND_HALF_UP, Decimal

DATE_FMT = "yyyy-MM-dd"
LOCALE = "en"
CURRENCY = "KES"
DEFAULT_AS_OF = dt.date(2026, 11, 28)  # the demo history is planned relative to this date (stable across runs)
SEED = 2026
OPENING_PROVISION = Decimal("2000000")  # loan loss provision brought forward (prior years), GL 1390

# --------------------------------------------------------------------------------------------------------------
# HTTP
# --------------------------------------------------------------------------------------------------------------


class ApiError(Exception):
    def __init__(self, method, path, status, body):
        super().__init__(f"{method} {path} -> HTTP {status}: {body[:1500]}")
        self.status = status
        self.body = body


class Api:
    def __init__(self, base_url, user, password, tenant, insecure=False):
        self.base = base_url.rstrip("/") + "/"
        token = base64.b64encode(f"{user}:{password}".encode()).decode()
        self.headers = {
            "Authorization": "Basic " + token,
            "Fineract-Platform-TenantId": tenant,
            "Content-Type": "application/json",
            "Accept": "application/json",
        }
        self.ctx = ssl.create_default_context()
        if insecure:
            self.ctx.check_hostname = False
            self.ctx.verify_mode = ssl.CERT_NONE
        self.calls = 0
        self.lock = threading.Lock()

    def request(self, method, path, body=None, params=None):
        url = self.base + path.lstrip("/")
        if params:
            url += ("&" if "?" in url else "?") + urllib.parse.urlencode(params)
        data = json.dumps(body).encode() if body is not None else None
        for attempt in range(4):
            req = urllib.request.Request(url, data=data, method=method, headers=self.headers)
            try:
                with urllib.request.urlopen(req, context=self.ctx, timeout=180) as resp:
                    raw = resp.read().decode()
                    with self.lock:
                        self.calls += 1
                    return json.loads(raw) if raw else {}
            except urllib.error.HTTPError as e:
                raw = e.read().decode(errors="replace")
                if e.code in (502, 503, 504) and attempt < 3:
                    time.sleep(2 * (attempt + 1))
                    continue
                raise ApiError(method, path, e.code, raw) from None
            except (urllib.error.URLError, TimeoutError, ConnectionError):
                if attempt < 3:
                    time.sleep(2 * (attempt + 1))
                    continue
                raise

    def get(self, path, **params):
        return self.request("GET", path, params=params or None)

    def post(self, path, body, **params):
        return self.request("POST", path, body, params or None)

    def put(self, path, body, **params):
        return self.request("PUT", path, body, params or None)


# --------------------------------------------------------------------------------------------------------------
# Helpers
# --------------------------------------------------------------------------------------------------------------


def iso(d):
    return d.isoformat()


def add_months(d, n):
    m = d.month - 1 + n
    y = d.year + m // 12
    m = m % 12 + 1
    return dt.date(y, m, min(d.day, calendar.monthrange(y, m)[1]))


def month_end(y, m):
    return dt.date(y, m, calendar.monthrange(y, m)[1])


def to_date(v):
    """Fineract returns dates as [y, m, d] arrays."""
    if isinstance(v, list):
        return dt.date(v[0], v[1], v[2])
    if isinstance(v, str):
        return dt.date.fromisoformat(v[:10])
    return v


def money(x, places=2):
    q = Decimal(1).scaleb(-places)
    return Decimal(str(x)).quantize(q, rounding=ROUND_HALF_UP)


def dated(**kw):
    kw.setdefault("locale", LOCALE)
    kw.setdefault("dateFormat", DATE_FMT)
    return kw


def loc(**kw):
    kw.setdefault("locale", LOCALE)
    return kw


def log(msg):
    print(msg, flush=True)


# --------------------------------------------------------------------------------------------------------------
# Static reference data (from docs/conventions.md)
# --------------------------------------------------------------------------------------------------------------

OFFICES = [("Nairobi Branch", dt.date(2012, 1, 2)), ("Thika Branch", dt.date(2015, 3, 2))]

PAYMENT_TYPES = [  # name, isCashPayment, position, description
    ("Cash", True, 1, "Cash over the counter"),
    ("M-Pesa", False, 2, "Safaricom M-Pesa Paybill"),
    ("Check-off", False, 3, "Employer payroll check-off remittance"),
    ("Bank Transfer", False, 4, "Bank transfer / EFT / RTGS"),
]

EMPLOYERS = [  # name, check-off code, office
    ("Mavuno Tea Factory Ltd", "EMP001", "Thika Branch"),
    ("Jamii Referral Hospital", "EMP002", "Nairobi Branch"),
    ("Upendo Academy", "EMP003", "Nairobi Branch"),
]

# GL code, name, type (1 asset, 2 liability, 3 equity, 4 income, 5 expense), description
GL_ACCOUNTS = [
    ("1100", "Cash in Hand", 1, "Cash payment type fund source"),
    ("1110", "Cash at Bank - Operations", 1, "Bank Transfer fund source"),
    ("1120", "M-Pesa Paybill Clearing", 1, "M-Pesa payment type fund source"),
    ("1130", "Check-off Receivable / Clearing", 1, "Check-off payment type fund source"),
    ("1200", "Government Securities (T-Bills/Bonds)", 1, "Liquid investments"),
    ("1210", "Fixed Deposits with Banks", 1, "Liquid investments (<= 91 days)"),
    ("1300", "Loans to Members - Development", 1, "DEVL loan portfolio"),
    ("1310", "Loans to Members - Emergency", 1, "EMRL loan portfolio"),
    ("1320", "Loans to Members - School Fees", 1, "SCHL loan portfolio"),
    ("1350", "Interest Receivable on Loans", 1, ""),
    ("1390", "Loan Loss Provision", 1, "Contra asset (credit balance)"),
    ("1400", "Investment in Co-operative Bank Shares", 1, "Non-liquid investment"),
    ("1500", "Property and Equipment", 1, ""),
    ("1510", "Accumulated Depreciation", 1, "Contra asset"),
    ("1600", "Prepayments and Other Assets", 1, ""),
    # Not in the conventions table: Fineract loan products need an ASSET transfers-in-suspense account.
    ("1900", "Inter-account Transfers Suspense - Loans", 1, "Fineract system suspense for loan account transfers"),
    ("2100", "Members' BOSA Deposits", 2, "BDEP control"),
    ("2110", "FOSA Savings", 2, "FSAV control"),
    ("2150", "Interest Payable on Deposits", 2, ""),
    ("2200", "M-Pesa Suspense (Unallocated Receipts)", 2, "Paybill receipts not yet matched to a member"),
    ("2210", "Check-off Suspense (Unallocated Remittances)", 2, ""),
    ("2300", "External Borrowings", 2, ""),
    ("2400", "Accounts Payable and Accruals", 2, ""),
    ("2500", "Dividends Payable", 2, ""),
    # Not in the conventions table: Fineract product accounting needs a transfers-in-suspense account
    # (savings/loans) and a share-application suspense account (shares). Kept apart from 2200/2210.
    ("2900", "Inter-account Transfers and Share Application Suspense", 2,
     "Fineract system suspense for account transfers and share purchases awaiting approval"),
    ("3100", "Share Capital", 3, "SHC control"),
    ("3200", "Statutory Reserve", 3, "Institutional capital"),
    ("3210", "General Reserve", 3, "Institutional capital"),
    ("3300", "Retained Earnings", 3, "Institutional capital"),
    ("3400", "Revaluation Reserve", 3, ""),
    ("4100", "Interest Income on Loans", 4, ""),
    ("4200", "Fees and Commissions", 4, ""),
    ("4300", "Penalty Income", 4, ""),
    ("4400", "Investment Income", 4, ""),
    ("5100", "Interest Expense on Deposits", 5, ""),
    ("5200", "Staff Costs", 5, ""),
    ("5300", "Administrative Expenses", 5, ""),
    ("5400", "Loan Loss Provision Expense", 5, ""),
]

PAYMENT_FUND_SOURCE = {"Cash": "1100", "M-Pesa": "1120", "Check-off": "1130", "Bank Transfer": "1110"}

LOAN_PRODUCTS = {  # short: name, portfolio GL, max term, default term, min/max principal, description
    "DEVL": ("Development Loan", "1300", 48, 36, 50000, 5000000,
             "12% p.a. declining balance, monthly, up to 48 months, up to 3x BOSA deposits, 2+ guarantors"),
    "EMRL": ("Emergency Loan", "1310", 12, 12, 5000, 300000, "12% p.a., monthly, up to 12 months"),
    "SCHL": ("School Fees Loan", "1320", 12, 12, 10000, 500000, "12% p.a., monthly, up to 12 months"),
}

SASRA_BANDS = [  # key, label, min days, max days, provision rate
    ("performing", "Performing (0 days)", 0, 0, Decimal("0.01")),
    ("watch", "Watch (1-30 days)", 1, 30, Decimal("0.05")),
    ("substandard", "Substandard (31-180 days)", 31, 180, Decimal("0.25")),
    ("doubtful", "Doubtful (181-360 days)", 181, 360, Decimal("0.50")),
    ("loss", "Loss (over 360 days)", 361, None, Decimal("1.00")),
]

# Synthetic Kenyan names (common given names and surnames, combined at random; no real people intended)
MALE = ["Kamau", "Otieno", "Kiprono", "Mwangi", "Wafula", "Mutua", "Onyango", "Kibet", "Njoroge", "Ochieng",
        "Barasa", "Musyoka", "Kipchumba", "Gitau", "Omondi", "Wekesa", "Kilonzo", "Cheruiyot", "Karanja", "Odhiambo",
        "Simiyu", "Mulwa", "Langat", "Kariuki", "Juma", "Nyaga", "Mutiso", "Rotich", "Maina", "Owino",
        "Peter", "John", "Joseph", "Samuel", "Daniel", "David", "Brian", "Kevin", "Dennis", "Collins"]
FEMALE = ["Wanjiku", "Achieng", "Chebet", "Njeri", "Nafula", "Mwende", "Akinyi", "Jepkosgei", "Wambui", "Atieno",
          "Nekesa", "Mutheu", "Jeruto", "Nyokabi", "Adhiambo", "Naliaka", "Kanini", "Chepkemoi", "Wairimu", "Awino",
          "Grace", "Mary", "Faith", "Mercy", "Esther", "Lucy", "Ann", "Joyce", "Caroline", "Purity",
          "Beatrice", "Jane", "Eunice", "Sharon", "Winnie", "Rose", "Catherine", "Agnes", "Irene", "Lilian"]
SURNAMES = ["Kamau", "Otieno", "Mwangi", "Wanyama", "Kiprotich", "Mutua", "Ochieng", "Njoroge", "Kiptoo", "Wafula",
            "Kariuki", "Odhiambo", "Muthoni", "Chepngetich", "Nyambura", "Barasa", "Musyoka", "Korir", "Gachanja",
            "Omondi", "Wekesa", "Kilonzo", "Kosgei", "Ndungu", "Owuor", "Simiyu", "Mulwa", "Kirui", "Githinji",
            "Oduor", "Makokha", "Nzioka", "Biwott", "Macharia", "Okoth", "Wanjala", "Kyalo", "Sang", "Gathoni",
            "Opiyo", "Masinde", "Muema", "Kemboi", "Kinyua", "Ouma", "Khaemba", "Nthenya", "Tanui", "Waweru",
            "Onyango", "Nyongesa", "Mbithi", "Rono", "Mugo", "Atieno", "Wasike", "Kioko", "Chirchir", "Muriuki",
            "Ogola", "Mukhwana", "Mwendwa", "Keter", "Njuguna", "Achola", "Sifuna", "Ndambuki", "Lagat", "Kahindi",
            "Baya", "Nyamweya", "Onsongo", "Mokaya", "Kerubo", "Gitonga", "Kimathi"]
SAFARICOM_PREFIXES = [10, 11, 12, 13, 14, 15, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 40, 41, 42, 43, 45,
                      46, 48, 57, 58, 59, 68, 69, 90, 91, 92, 93, 94, 95, 96, 97, 98, 99]


# --------------------------------------------------------------------------------------------------------------
# Deterministic plan
# --------------------------------------------------------------------------------------------------------------


class Member:
    pass


class LoanPlan:
    pass


def build_plan(as_of):
    rnd = random.Random(SEED)
    members = []
    used_names, used_mobiles = set(), set()
    n_checkoff = [21, 20, 19]
    layout = []
    for e, n in enumerate(n_checkoff):
        layout += [e] * n
    layout += [None] * 10  # members not on check-off (pay by M-Pesa / cash)
    payroll_seq = {code: 0 for _, code, _ in EMPLOYERS}
    for i, emp in enumerate(layout):
        m = Member()
        m.idx = i
        m.no = f"M{1001 + i}"
        m.female = rnd.random() < 0.5
        while True:
            first = rnd.choice(FEMALE if m.female else MALE)
            last = rnd.choice(SURNAMES)
            if first != last and (first, last) not in used_names:
                used_names.add((first, last))
                break
        m.first, m.last = first, last
        while True:
            mob = f"2547{rnd.choice(SAFARICOM_PREFIXES):02d}{rnd.randrange(1000000):06d}"
            if mob not in used_mobiles:
                used_mobiles.add(mob)
                break
        m.mobile = mob
        m.dob = dt.date(rnd.randint(1968, 2000), rnd.randint(1, 12), rnd.randint(1, 28))
        months_ago = rnd.randint(18, 30)
        m.join = add_months(as_of, -months_ago).replace(day=rnd.randint(1, 28))
        if m.join > add_months(as_of, -18):
            m.join = add_months(as_of, -18)
        if emp is not None:
            ename, ecode, office = EMPLOYERS[emp]
            m.employer, m.emp_code, m.office = ename, ecode, office
            payroll_seq[ecode] += 1
            prefix = {"EMP001": "MTF", "EMP002": "JRH", "EMP003": "UPA"}[ecode]
            m.payroll = f"{prefix}/{rnd.randint(2008, 2023)}/{rnd.randint(100, 999)}{payroll_seq[ecode]:02d}"
            m.channel = "Check-off"
        else:
            m.employer = m.emp_code = m.payroll = None
            m.office = "Nairobi Branch" if i % 2 == 0 else "Thika Branch"
            m.channel = "M-Pesa"
        m.monthly_deposit = rnd.choices([2000, 3000, 4000, 5000, 6000, 8000, 10000, 12000, 15000, 20000],
                                        weights=[4, 8, 8, 12, 8, 10, 10, 6, 5, 3])[0]
        # Balance carried forward from the SACCO's previous system on joining Seam Financials (80% of members)
        m.bf_deposit = rnd.randrange(40, 900) * 1000 if rnd.random() < 0.8 else 0
        if rnd.random() < 0.65:
            m.bf_shares, m.monthly_share_units = 200, 0  # fully paid up on joining
        else:
            m.bf_shares, m.monthly_share_units = rnd.randint(15, 70), rnd.choice([5, 5, 10])
        m.has_fsav = rnd.random() < 0.86
        m.office_id = None
        members.append(m)

    # ---- monthly history per member ----
    for m in members:
        r = random.Random(f"{SEED}-{m.no}")
        m.bdep_txns = []  # (date, amount, payment type, receipt, kind)
        if m.bf_deposit:
            m.bdep_txns.append((m.join, m.bf_deposit, "Bank Transfer", f"SEED-{m.no}-BDEP-BF", "deposit"))
        month = add_months(m.join.replace(day=1), 1)
        while month <= as_of:
            y, mo = month.year, month.month
            if m.channel == "Check-off":
                d = dt.date(y, mo, 25)
                if d <= as_of and r.random() > 0.02:  # the odd missed remittance
                    m.bdep_txns.append((d, m.monthly_deposit, "Check-off", f"SEED-{m.no}-BDEP-{y}{mo:02d}", "deposit"))
            else:
                d = dt.date(y, mo, r.randint(1, 10))
                if d <= as_of and r.random() > 0.12:
                    amt = m.monthly_deposit if r.random() > 0.2 else m.monthly_deposit * 2
                    m.bdep_txns.append((d, amt, "M-Pesa", f"SEED-{m.no}-BDEP-{y}{mo:02d}", "deposit"))
            month = add_months(month, 1)

        # shares: initial purchase on joining (on the share account application), then monthly units until 200
        m.share_txns = []  # (date, units, receipt)
        units = m.bf_shares
        month = add_months(m.join.replace(day=1), 1)
        while m.monthly_share_units and units < 200 and month <= as_of:
            d = dt.date(month.year, month.month, 25 if m.channel == "Check-off" else 8)
            if d <= as_of:
                u = min(m.monthly_share_units, 200 - units)
                m.share_txns.append((d, u, f"SEED-{m.no}-SHC-{month.year}{month.month:02d}"))
                units += u
            month = add_months(month, 1)
        m.final_shares = units
        m.monthly_shares_amount = 0 if units >= 200 else m.monthly_share_units * 100

        # FOSA savings: opening deposit, irregular deposits and withdrawals, never overdrawn
        m.fsav_txns = []
        if m.has_fsav:
            bal = r.randrange(1, 40) * 500
            m.fsav_txns.append((m.join, bal, "Cash", f"SEED-{m.no}-FSAV-OPEN", "deposit"))
            month = add_months(m.join.replace(day=1), 1)
            while month <= as_of:
                y, mo = month.year, month.month
                if r.random() < 0.55:
                    d = dt.date(y, mo, r.randint(1, 27))
                    if d <= as_of:
                        amt = r.randrange(2, 60) * 500
                        m.fsav_txns.append((d, amt, "M-Pesa", f"SEED-{m.no}-FSAV-D{y}{mo:02d}", "deposit"))
                        bal += amt
                if r.random() < 0.3 and bal > 5000:
                    d = dt.date(y, mo, 28)
                    if d <= as_of:
                        amt = int(bal * r.uniform(0.2, 0.6) / 100) * 100
                        if amt > 0:
                            m.fsav_txns.append((d, amt, "Bank Transfer", f"SEED-{m.no}-FSAV-W{y}{mo:02d}", "withdrawal"))
                            bal -= amt
                month = add_months(month, 1)

    plan_loans(members, as_of, rnd)
    return members


def bdep_balance_at(m, d):
    return sum(a for (td, a, _, _, k) in m.bdep_txns if td <= d)


def plan_loans(members, as_of, rnd):
    spec = (
        [("loss", "DEVL")] * 2 + [("loss", "EMRL")] +
        [("doubtful", "DEVL")] * 2 + [("doubtful", "SCHL")] +
        [("substandard", "DEVL")] * 3 + [("substandard", "EMRL"), ("substandard", "SCHL")] +
        [("watch", "DEVL")] * 3 + [("watch", "EMRL"), ("watch", "SCHL"), ("watch", "SCHL")] +
        [("performing", "DEVL")] * 20 + [("performing", "EMRL")] * 5 + [("performing", "SCHL")] * 6 +
        [("performing", "DEVL")] * 26
    )
    target_days = {"watch": (8, 22), "substandard": (60, 150), "doubtful": (200, 330), "loss": (400, 600)}
    pool = members[:]
    rnd.shuffle(pool)
    # arrears loans lean towards members not on check-off (deductions are what keep check-off loans current)
    pool.sort(key=lambda m: 0 if m.channel != "Check-off" else 1)
    loans_by_member = {}
    for n, (band, prod) in enumerate(spec):
        lr = random.Random(f"{SEED}-loan-{n}")
        _, _, max_term, _, pmin, pmax, _ = LOAN_PRODUCTS[prod]
        term = {"DEVL": lr.choice([24, 36, 36, 48]), "EMRL": lr.choice([6, 9, 12]), "SCHL": lr.choice([6, 10, 12])}[prod]
        chosen = None
        for m in pool:
            existing = loans_by_member.get(m.no, [])
            if band != "performing" and existing:
                continue
            if len(existing) >= 2 or any(lp.product == prod for lp in existing):
                continue
            if any(lp.band != "performing" for lp in existing):
                continue
            eligible_from = add_months(m.join, 6)
            if band == "performing":
                lo = max(eligible_from, add_months(as_of, -(term - 2)))
                hi = add_months(as_of, -2)
                if lo > hi:
                    continue
                span = (hi - lo).days
                disb = lo + dt.timedelta(days=lr.randint(0, span))
                if not 5 <= disb.day <= 25:  # keeps the next due date clear of the demo week
                    disb = disb.replace(day=lr.randint(5, 25))
                    if disb > hi or disb < lo:
                        continue
                paid_k = None
            else:
                x = lr.randint(*target_days[band])
                t = as_of - dt.timedelta(days=x)  # due date of the oldest unpaid instalment
                k_max = min(term - 1, 0)
                for k in range(term - 1, 0, -1):
                    if add_months(t, -(k + 1)) >= eligible_from:
                        k_max = k
                        break
                if k_max < 1:
                    continue
                k = lr.randint(1, k_max) if band != "watch" else lr.randint(max(1, k_max - 4), k_max)
                disb = add_months(t, -(k + 1))
                paid_k = k
            chosen = (m, disb, paid_k)
            break
        if not chosen:
            raise SystemExit(f"plan: no eligible member for loan {n} {band} {prod}")
        m, disb, paid_k = chosen
        lp = LoanPlan()
        lp.n, lp.band, lp.product, lp.term, lp.member = n, band, prod, term, m
        lp.disb = disb
        lp.submitted = disb - dt.timedelta(days=lr.randint(5, 12))
        lp.approved = disb - dt.timedelta(days=lr.randint(1, 3))
        if lp.submitted < m.join:
            lp.submitted = m.join
        if lp.approved < lp.submitted:
            lp.approved = lp.submitted
        lp.paid_k = paid_k
        lp.partial = (lr.choice([0, 0, 0.3, 0.5, 0.7]) if band != "performing" else 0)
        bal = bdep_balance_at(m, disb)
        if prod == "DEVL":
            cap = max(3 * bal, 300000)
            if band != "performing":
                cap = min(cap, 600000)  # arrears loans are mostly smaller development loans
            amt = min(cap, lr.randrange(30, 260) * 10000)
            lp.principal = max(100000, int(amt / 10000) * 10000)
        elif prod == "EMRL":
            lp.principal = lr.randrange(2, 15) * 5000
        else:
            lp.principal = lr.randrange(3, 20) * 5000
        lp.seq = len(loans_by_member.get(m.no, [])) + 1
        lp.external_id = f"{m.no}-L{lp.seq}"
        loans_by_member.setdefault(m.no, []).append(lp)
        # once a member holds a non-performing loan, move them out of the pool front
    for m in members:
        m.loans = loans_by_member.get(m.no, [])
    # guarantors for DEVL: two other members (check-off members with deposits), deterministic
    for m in members:
        for lp in m.loans:
            lp.guarantors = []
            if lp.product != "DEVL":
                continue
            gr = random.Random(f"{SEED}-guar-{lp.external_id}")
            cands = [g for g in members if g is not m and g.join <= lp.submitted and bdep_balance_at(g, lp.submitted) > 0]
            cands.sort(key=lambda g: -bdep_balance_at(g, lp.submitted))
            top = cands[:25]
            gr.shuffle(top)
            share = int(lp.principal / 2 / 1000) * 1000
            for g in top[:2]:
                lp.guarantors.append((g, min(share, int(bdep_balance_at(g, lp.submitted)))))


# --------------------------------------------------------------------------------------------------------------
# Seeder
# --------------------------------------------------------------------------------------------------------------


class Seeder:
    def __init__(self, api, as_of, workers):
        self.api = api
        self.as_of = as_of
        self.workers = workers
        self.gl = {}
        self.pt = {}
        self.office = {}
        self.products = {}
        self.code_values = {}
        self.created = {}
        self.ledger_lock = threading.Lock()
        # check-off and M-Pesa clearing totals per (key, yyyymm): used for the monthly remittance / sweep entries
        self.clearing = {}

    def count(self, what, n=1):
        with self.ledger_lock:
            self.created[what] = self.created.get(what, 0) + n

    def clear(self, key, d, amount):
        with self.ledger_lock:
            k = (key, d.year, d.month)
            self.clearing[k] = self.clearing.get(k, Decimal(0)) + Decimal(str(amount))

    # ---------------- configuration ----------------
    def configure(self):
        cfgs = {c["name"]: c for c in self.api.get("configurations")["globalConfiguration"]}
        wanted = {
            "allow-transactions-on-non-workingday": True,  # history includes weekend dates
            "allow-backdated-transaction-before-interest-posting": True,  # deposits are posted back-dated
        }
        for name, enabled in wanted.items():
            c = cfgs.get(name)
            if c and c["enabled"] != enabled:
                self.api.put(f"configurations/{c['id']}", {"enabled": enabled})
                log(f"  config {name} -> {enabled}")
                self.count("config")
        bd = cfgs.get("enable-business-date")
        if bd and bd["enabled"]:
            log("  note: business date is enabled; history is dated relative to --as-of, check business date >= as-of")
        cur = self.api.get("currencies")
        codes = [c["code"] for c in cur["selectedCurrencyOptions"]]
        if CURRENCY not in codes:
            self.api.put("currencies", {"currencies": sorted(set(codes) | {CURRENCY})})
            log("  currency KES enabled")
            self.count("currency")

    def offices(self):
        existing = {o["name"]: o for o in self.api.get("offices")}
        head = next(o for o in existing.values() if not o.get("parentId"))
        if head["name"] != "Head Office":
            log(f"  warning: root office is named {head['name']!r}")
        self.office["Head Office"] = head["id"]
        for name, opened in OFFICES:
            if name in existing:
                self.office[name] = existing[name]["id"]
                continue
            r = self.api.post("offices", dated(name=name, parentId=head["id"], openingDate=iso(opened),
                                               externalId=name.upper().replace(" ", "_")))
            self.office[name] = r["resourceId"]
            self.count("offices")

    def payment_types(self):
        existing = {p["name"]: p for p in self.api.get("paymenttypes")}
        for name, is_cash, pos, desc in PAYMENT_TYPES:
            if name not in existing:
                r = self.api.post("paymenttypes", {"name": name, "description": desc, "isCashPayment": is_cash,
                                                   "position": pos})
                self.pt[name] = r["resourceId"]
                self.count("payment types")
            else:
                self.pt[name] = existing[name]["id"]

    def gl_accounts(self):
        existing = {g["glCode"]: g for g in self.api.get("glaccounts")}
        for code, name, typ, desc in GL_ACCOUNTS:
            if code in existing:
                self.gl[code] = existing[code]["id"]
                continue
            body = {"name": name, "glCode": code, "type": typ, "usage": 1, "manualEntriesAllowed": True}
            if desc:
                body["description"] = desc
            r = self.api.post("glaccounts", body)
            self.gl[code] = r["resourceId"]
            self.count("GL accounts")

    def codes(self):
        codes = {c["name"]: c for c in self.api.get("codes")}
        if "Employer" not in codes:
            r = self.api.post("codes", {"name": "Employer"})
            emp_id = r["resourceId"]
            self.count("codes")
        else:
            emp_id = codes["Employer"]["id"]
        vals = {v["name"]: v for v in self.api.get(f"codes/{emp_id}/codevalues")}
        for pos, (name, code, _) in enumerate(EMPLOYERS, 1):
            if name not in vals:
                r = self.api.post(f"codes/{emp_id}/codevalues",
                                  {"name": name, "description": code, "position": pos, "isActive": True})
                self.code_values[("Employer", name)] = r["subResourceId"] if "subResourceId" in r else r["resourceId"]
                self.count("Employer code values")
            else:
                self.code_values[("Employer", name)] = vals[name]["id"]
        # Gender values (Fineract ships the code empty)
        gid = codes["Gender"]["id"]
        gvals = {v["name"]: v for v in self.api.get(f"codes/{gid}/codevalues")}
        for pos, name in enumerate(["Female", "Male"], 1):
            if name not in gvals:
                r = self.api.post(f"codes/{gid}/codevalues", {"name": name, "position": pos, "isActive": True})
                self.code_values[("Gender", name)] = r.get("subResourceId", r.get("resourceId"))
                self.count("Gender code values")
            else:
                self.code_values[("Gender", name)] = gvals[name]["id"]

    def datatable(self):
        names = {d["registeredTableName"] for d in self.api.get("datatables")}
        if "seam_member_employment" in names:
            return
        self.api.post("datatables", {
            "datatableName": "seam_member_employment",
            "apptableName": "m_client",
            "entitySubType": "PERSON",
            "multiRow": False,
            "columns": [
                {"name": "Employer", "type": "Dropdown", "code": "Employer", "mandatory": False},
                {"name": "payroll_number", "type": "String", "length": 30, "mandatory": False},
                {"name": "monthly_deposit", "type": "Decimal", "mandatory": False},
                {"name": "monthly_shares", "type": "Decimal", "mandatory": False},
            ],
        })
        self.count("datatables")

    def delinquency_bucket(self):
        buckets = {b["name"]: b for b in self.api.get("delinquency/buckets")}
        if "SASRA Arrears" in buckets:
            return buckets["SASRA Arrears"]["id"]
        ranges = {r["classification"]: r for r in self.api.get("delinquency/ranges")}
        ids = []
        for key, label, lo, hi, _ in SASRA_BANDS[1:]:
            cls = f"SASRA {key.capitalize()}"
            if cls not in ranges:
                body = {"classification": cls, "minimumAgeDays": lo, "locale": LOCALE}
                if hi is not None:
                    body["maximumAgeDays"] = hi
                rid = self.api.post("delinquency/ranges", body)["resourceId"]
                self.count("delinquency ranges")
            else:
                rid = ranges[cls]["id"]
            ids.append(rid)
        r = self.api.post("delinquency/buckets", {"name": "SASRA Arrears", "bucketType": "REGULAR", "ranges": ids})
        self.count("delinquency buckets")
        return r["resourceId"]

    def channel_mappings(self):
        return [{"paymentTypeId": self.pt[n], "fundSourceAccountId": self.gl[g]} for n, g in PAYMENT_FUND_SOURCE.items()]

    def savings_products_(self):
        existing = {p["shortName"]: p for p in self.api.get("savingsproducts")}
        defs = [
            ("BDEP", "BOSA Deposits", "2100", "5",
             "Members' non-withdrawable BOSA deposits (no withdrawals by policy); interest posted annually; "
             "loan security (3x rule)"),
            ("FSAV", "FOSA Savings", "2110", "2", "Withdrawable ordinary FOSA savings"),
        ]
        for short, name, control, rate, desc in defs:
            if short in existing:
                self.products[short] = existing[short]["id"]
                continue
            body = loc(
                name=name, shortName=short, description=desc, currencyCode=CURRENCY, digitsAfterDecimal=0,
                inMultiplesOf=0, nominalAnnualInterestRate=rate, interestCompoundingPeriodType=7,
                interestPostingPeriodType=7, interestCalculationType=1, interestCalculationDaysInYearType=365,
                withdrawalFeeForTransfers=False, allowOverdraft=False, enforceMinRequiredBalance=False,
                withHoldTax=False, isDormancyTrackingActive=False, accountingRule=2,
                savingsReferenceAccountId=self.gl["1110"], savingsControlAccountId=self.gl[control],
                transfersInSuspenseAccountId=self.gl["2900"], interestOnSavingsAccountId=self.gl["5100"],
                incomeFromFeeAccountId=self.gl["4200"], incomeFromPenaltyAccountId=self.gl["4300"],
                overdraftPortfolioControlId=self.gl[control], incomeFromInterestId=self.gl["4100"],
                writeOffAccountId=self.gl["5400"], interestPayableAccountId=self.gl["2150"],
                paymentChannelToFundSourceMappings=self.channel_mappings(),
            )
            body["overdraftPortfolioControlId"] = self.gl["1600"]
            self.products[short] = self.api.post("savingsproducts", body)["resourceId"]
            self.count("savings products")

    def share_product(self):
        existing = {p["shortName"]: p for p in self.api.get("products/share").get("pageItems", [])}
        if "SHC" in existing:
            self.products["SHC"] = existing["SHC"]["id"]
            return
        body = loc(
            name="Share Capital", shortName="SHC",
            description="Member share capital, KES 100 per share; 200 shares (KES 20,000) to be fully paid up",
            currencyCode=CURRENCY, digitsAfterDecimal=0, inMultiplesOf=0, totalShares=1000000,
            sharesIssued=1000000, unitPrice=100, minimumShares=1, nominalShares=200, maximumShares=100000,
            allowDividendCalculationForInactiveClients=False, accountingRule=2,
            minimumActivePeriodForDividends=30, minimumactiveperiodFrequencyType=0,
            lockinPeriodFrequency=12, lockinPeriodFrequencyType=2,
            shareReferenceId=self.gl["1110"], shareSuspenseId=self.gl["2900"], shareEquityId=self.gl["3100"],
            incomeFromFeeAccountId=self.gl["4200"],
        )
        body["shareCapital"] = 100000000
        self.products["SHC"] = self.api.post("products/share", body)["resourceId"]
        self.count("share products")

    def loan_products(self, bucket_id):
        existing = {p["shortName"]: p for p in self.api.get("loanproducts")}
        for short, (name, portfolio, max_term, term, pmin, pmax, desc) in LOAN_PRODUCTS.items():
            if short in existing:
                self.products[short] = existing[short]["id"]
                continue
            body = dated(
                name=name, shortName=short, description=desc, currencyCode=CURRENCY, digitsAfterDecimal=2,
                inMultiplesOf=0, principal=pmin * 4, minPrincipal=pmin, maxPrincipal=pmax,
                numberOfRepayments=term, minNumberOfRepayments=1, maxNumberOfRepayments=max_term,
                repaymentEvery=1, repaymentFrequencyType=2, interestRatePerPeriod=12, minInterestRatePerPeriod=0,
                maxInterestRatePerPeriod=24, interestRateFrequencyType=3, amortizationType=1, interestType=0,
                interestCalculationPeriodType=1, allowPartialPeriodInterestCalculation=False,
                transactionProcessingStrategyCode="mifos-standard-strategy", inArrearsTolerance=0,
                daysInMonthType=1, daysInYearType=1, isInterestRecalculationEnabled=False,
                overdueDaysForNPA=90, accountMovesOutOfNPAOnlyOnArrearsCompletion=False,
                holdGuaranteeFunds=False, canDefineInstallmentAmount=False, isEqualAmortization=False,
                loanScheduleType="CUMULATIVE", delinquencyBucketId=bucket_id, accountingRule=2,
                fundSourceAccountId=self.gl["1110"], loanPortfolioAccountId=self.gl[portfolio],
                transfersInSuspenseAccountId=self.gl["1900"], interestOnLoanAccountId=self.gl["4100"],
                incomeFromFeeAccountId=self.gl["4200"], incomeFromPenaltyAccountId=self.gl["4300"],
                incomeFromRecoveryAccountId=self.gl["4300"], writeOffAccountId=self.gl["5400"],
                overpaymentLiabilityAccountId=self.gl["2400"],
                incomeFromChargeOffInterestAccountId=self.gl["4100"], incomeFromChargeOffFeesAccountId=self.gl["4200"],
                incomeFromChargeOffPenaltyAccountId=self.gl["4300"],
                incomeFromGoodwillCreditInterestAccountId=self.gl["4100"],
                incomeFromGoodwillCreditFeesAccountId=self.gl["4200"],
                incomeFromGoodwillCreditPenaltyAccountId=self.gl["4300"],
                goodwillCreditAccountId=self.gl["5300"], chargeOffExpenseAccountId=self.gl["5400"],
                chargeOffFraudExpenseAccountId=self.gl["5400"],
                paymentChannelToFundSourceMappings=self.channel_mappings(),
            )
            self.products[short] = self.api.post("loanproducts", body)["resourceId"]
            self.count("loan products")

    # ---------------- members (phase 1) ----------------
    def member_foundation(self, m):
        api = self.api
        found = api.get("clients", externalId=m.no).get("pageItems", [])
        if found:
            cid = found[0]["id"]
        else:
            body = dated(officeId=self.office[m.office], legalFormId=1, firstname=m.first, lastname=m.last,
                         externalId=m.no, mobileNo=m.mobile, dateOfBirth=iso(m.dob),
                         genderId=self.code_values[("Gender", "Female" if m.female else "Male")],
                         active=True, activationDate=iso(m.join), submittedOnDate=iso(m.join))
            cid = api.post("clients", body)["clientId"]
            self.count("members")
        m.client_id = cid
        accts = api.get(f"clients/{cid}/accounts")
        sav = {a.get("externalId"): a for a in accts.get("savingsAccounts", [])}
        m.bdep_id = self.ensure_savings(m, "BDEP", sav)
        m.fsav_id = self.ensure_savings(m, "FSAV", sav) if m.has_fsav else None
        shares = {a.get("externalId"): a for a in accts.get("shareAccounts", [])}
        ext = f"{m.no}-SHC"
        if ext in shares:
            m.shc_id = shares[ext]["id"]
        else:
            existing_by_product = [a for a in accts.get("shareAccounts", []) if a.get("productId") == self.products["SHC"]]
            if existing_by_product:
                m.shc_id = existing_by_product[0]["id"]
            else:
                body = dated(clientId=cid, productId=self.products["SHC"], submittedDate=iso(m.join),
                             applicationDate=iso(m.join), requestedShares=m.bf_shares, externalId=ext,
                             savingsAccountId=m.fsav_id or m.bdep_id)
                sid = api.post("accounts/share", body)["resourceId"]
                api.post(f"accounts/share/{sid}", dated(approvedDate=iso(m.join)), command="approve")
                api.post(f"accounts/share/{sid}", dated(activatedDate=iso(m.join)), command="activate")
                m.shc_id = sid
                self.count("share accounts")
        if m.employer:
            rows = api.get(f"datatables/seam_member_employment/{cid}")
            if not rows:
                api.post(f"datatables/seam_member_employment/{cid}", {
                    "Employer_cd_Employer": self.code_values[("Employer", m.employer)],
                    "payroll_number": m.payroll,
                    "monthly_deposit": m.monthly_deposit,
                    "monthly_shares": m.monthly_shares_amount,
                    "locale": LOCALE,
                })
                self.count("employment rows")

    def ensure_savings(self, m, short, sav):
        ext = f"{m.no}-{short}"
        if ext in sav:
            a = sav[ext]
            status = a.get("status", {})
            sid = a["id"]
            if status.get("submittedAndPendingApproval"):
                self.api.post(f"savingsaccounts/{sid}", dated(approvedOnDate=iso(m.join)), command="approve")
                status = {"approved": True}
            if status.get("approved") and not status.get("active"):
                self.api.post(f"savingsaccounts/{sid}", dated(activatedOnDate=iso(m.join)), command="activate")
            return sid
        r = self.api.post("savingsaccounts", dated(clientId=m.client_id, productId=self.products[short],
                                                   submittedOnDate=iso(m.join), externalId=ext))
        sid = r["savingsId"] if "savingsId" in r else r["resourceId"]
        self.api.post(f"savingsaccounts/{sid}", dated(approvedOnDate=iso(m.join)), command="approve")
        self.api.post(f"savingsaccounts/{sid}", dated(activatedOnDate=iso(m.join)), command="activate")
        self.count(f"{short} accounts")
        return sid

    # ---------------- history (phase 2) ----------------
    def savings_history(self, sid, txns, emp_code):
        acc = self.api.get(f"savingsaccounts/{sid}", associations="transactions")
        have = set()
        for t in acc.get("transactions", []):
            pd = t.get("paymentDetailData") or {}
            if pd.get("receiptNumber") and not t.get("reversed"):
                have.add(pd["receiptNumber"])
        for d, amount, ptype, receipt, kind in sorted(txns, key=lambda x: (x[0], x[4] != "deposit")):
            self.track(ptype, emp_code, d, amount if kind == "deposit" else -amount)
            if receipt in have:
                continue
            body = dated(transactionDate=iso(d), transactionAmount=amount, paymentTypeId=self.pt[ptype],
                         receiptNumber=receipt)
            cmd = "deposit" if kind == "deposit" else "withdrawal"
            self.api.post(f"savingsaccounts/{sid}/transactions", body, command=cmd)
            self.count(f"savings {cmd}s")

    def track(self, ptype, emp_code, d, signed_amount):
        if ptype == "Check-off":
            self.clear(f"CHECKOFF-{emp_code}", d, signed_amount)
        elif ptype == "M-Pesa":
            self.clear("MPESA", d, signed_amount)

    def share_history(self, m):
        if not m.share_txns:
            return
        acc = self.api.get(f"accounts/share/{m.shc_id}")
        purchases = acc.get("purchasedShares", [])
        have = {(to_date(p["purchasedDate"]), int(p["numberOfShares"])) for p in purchases
                if p.get("type", {}).get("code", "").endswith("purchased")}
        # the initial application purchase is also a "purchase"; it is dated m.join so never collides
        posted = False
        for d, units, _ in m.share_txns:
            if (d, units) in have:
                continue
            self.api.post(f"accounts/share/{m.shc_id}", dated(requestedDate=iso(d), requestedShares=units,
                                                               unitPrice=100), command="applyadditionalshares")
            posted = True
            self.count("share purchases")
        acc = self.api.get(f"accounts/share/{m.shc_id}") if posted else acc
        pending = [p["id"] for p in acc.get("purchasedShares", []) if p.get("status", {}).get("code", "").endswith("applied")
                   and p.get("type", {}).get("code", "").endswith("purchased")]
        if pending:
            self.api.post(f"accounts/share/{m.shc_id}", {"requestedShares": [{"id": i} for i in pending]},
                          command="approveadditionalshares")

    def loan_history(self, lp):
        api, m = self.api, lp.member
        found = api.get("loans", externalId=lp.external_id).get("pageItems", [])
        if found:
            lid = found[0]["id"]
        else:
            body = dated(clientId=m.client_id, productId=self.products[lp.product], principal=lp.principal,
                         loanTermFrequency=lp.term, loanTermFrequencyType=2, numberOfRepayments=lp.term,
                         repaymentEvery=1, repaymentFrequencyType=2, interestRatePerPeriod=12, amortizationType=1,
                         interestType=0, interestCalculationPeriodType=1,
                         transactionProcessingStrategyCode="mifos-standard-strategy",
                         expectedDisbursementDate=iso(lp.disb), submittedOnDate=iso(lp.submitted),
                         loanType="individual", externalId=lp.external_id)
            lid = api.post("loans", body)["loanId"]
            self.count("loans")
        lp.loan_id = lid
        loan = api.get(f"loans/{lid}", associations="guarantors")
        st = loan["status"]
        if lp.guarantors:
            have = {g.get("entityId") for g in api.get(f"loans/{lid}/guarantors") if g.get("status", True)}
            for g, amount in lp.guarantors:
                if g.client_id in have:
                    continue
                if not st.get("pendingApproval"):
                    break  # guarantors are added while the application is pending
                api.post(f"loans/{lid}/guarantors", {"guarantorTypeId": 1, "entityId": g.client_id,
                                                     "savingsId": g.bdep_id, "amount": amount, "locale": LOCALE})
                self.count("guarantors")
        if st.get("pendingApproval"):
            api.post(f"loans/{lid}", dated(approvedOnDate=iso(lp.approved), approvedLoanAmount=lp.principal,
                                           expectedDisbursementDate=iso(lp.disb)), command="approve")
            st = {"waitingForDisbursal": True}
        if st.get("waitingForDisbursal"):
            api.post(f"loans/{lid}", dated(actualDisbursementDate=iso(lp.disb), transactionAmount=lp.principal,
                                           paymentTypeId=self.pt["Bank Transfer"],
                                           receiptNumber=f"SEED-{lp.external_id}-DISB"), command="disburse")
        loan = api.get(f"loans/{lid}", associations="repaymentSchedule,transactions")
        have = set()
        for t in loan.get("transactions", []):
            pd = t.get("paymentDetailData") or {}
            if pd.get("receiptNumber") and not t.get("manuallyReversed"):
                have.add(pd["receiptNumber"])
        periods = [p for p in loan["repaymentSchedule"]["periods"] if p.get("period")]
        ptype = m.channel
        payments = []
        for p in periods:
            due = to_date(p["dueDate"])
            amt = money(p["totalDueForPeriod"])
            if lp.paid_k is None:  # performing: everything due to date is paid on the due date
                if due <= self.as_of:
                    payments.append((due, amt, p["period"]))
            else:
                if p["period"] <= lp.paid_k:
                    payments.append((due, amt, p["period"]))
                elif p["period"] == lp.paid_k + 1 and lp.partial:
                    pay_on = min(due + dt.timedelta(days=12), self.as_of)
                    payments.append((pay_on, money(amt * Decimal(str(lp.partial))), p["period"]))
        for d, amt, period in payments:
            receipt = f"SEED-{lp.external_id}-R{period:02d}"
            self.track(ptype, m.emp_code, d, amt)
            if receipt in have:
                continue
            api.post(f"loans/{lid}/transactions", dated(transactionDate=iso(d), transactionAmount=str(amt),
                                                        paymentTypeId=self.pt[ptype], receiptNumber=receipt),
                     command="repayment")
            self.count("loan repayments")

    def run_job(self, name):
        jobs = {j["displayName"]: j for j in self.api.get("jobs")}
        job = jobs.get(name)
        if not job:
            log(f"  job {name!r} not found; skipped")
            return
        before = (job.get("lastRunHistory") or {}).get("version")
        self.api.post(f"jobs/{job['jobId']}", {}, command="executeJob")
        for _ in range(120):
            time.sleep(1)
            j = self.api.get(f"jobs/{job['jobId']}")
            hist = j.get("lastRunHistory") or {}
            if not j.get("currentlyRunning") and hist.get("version") != before:
                status = hist.get("status")
                log(f"  job {name}: {status}" + (f" ({hist.get('jobRunErrorMessage')})" if status != "success" else ""))
                return
        log(f"  job {name}: still running after 120s")

    # ---------------- journal entries ----------------
    def existing_refs(self):
        """referenceNumber -> journal entry lines (manual entries, including reversals)."""
        refs = {}
        offset = 0
        while True:
            page = self.api.get("journalentries", manualEntriesOnly="true", offset=offset, limit=1000)
            items = page.get("pageItems", [])
            for it in items:
                if it.get("referenceNumber"):
                    refs.setdefault(it["referenceNumber"], []).append(it)
            offset += len(items)
            if not items or offset >= page.get("totalFilteredRecords", 0):
                break
        return refs

    def journal(self, refs, ref, d, comments, debits, credits, office="Head Office", force=False):
        if refs.get(ref) and not force:
            return
        debits = [(c, money(a, 2)) for c, a in debits if money(a, 2) != 0]
        credits = [(c, money(a, 2)) for c, a in credits if money(a, 2) != 0]
        assert sum(a for _, a in debits) == sum(a for _, a in credits), ref
        if not debits:
            return
        self.api.post("journalentries", dated(
            officeId=self.office[office], transactionDate=iso(d), referenceNumber=ref, comments=comments,
            currencyCode=CURRENCY,
            debits=[{"glAccountId": self.gl[c], "amount": str(a)} for c, a in debits],
            credits=[{"glAccountId": self.gl[c], "amount": str(a)} for c, a in credits]))
        refs.setdefault(ref, []).append({"posted": True})
        self.count("journal entries")

    def opening_balances(self, refs, start):
        # Head-office balance sheet brought forward when the SACCO moved to Seam Financials (synthetic). The loan
        # loss provision held (1390) was expensed in earlier years, so it sits against retained earnings here;
        # only the current year's increase is charged to 5400 (see provision()).
        debits = [("1100", 350000), ("1110", 1800000), ("1200", 1000000), ("1210", 1000000), ("1400", 5500000),
                  ("1500", 8200000), ("1600", 300000)]
        credits = [("1390", OPENING_PROVISION), ("1510", 1650000), ("2300", 2500000), ("2400", 380000),
                   ("3200", 3100000), ("3210", 1300000), ("3400", 900000)]
        re = sum(a for _, a in debits) - sum(a for _, a in credits)
        credits.append(("3300", re))
        self.journal(refs, "SEED-OPENING-BALANCES", start, "Opening balances brought forward from the previous system",
                     debits, credits)

    def opening_adjustment(self, refs, start):
        # Part of the Co-operative Bank shareholding (1400) was held as Government securities at changeover. Investments
        # in other institutions are deducted from core capital (SASRA Form 1, line 1.1.9), so without this the demo
        # SACCO's core capital falls below the KES 10 million minimum (reg. 9(a)). A separate entry, so a database seeded
        # before it gains only this entry on a re-run.
        self.journal(refs, "SEED-OPENING-ADJUSTMENT", start,
                     "Opening balances: Government securities held at changeover, reclassified from investment shares",
                     [("1200", 3500000)], [("1400", 3500000)])

    def monthly_entries(self, refs, start):
        r = random.Random(f"{SEED}-opex")
        month = start.replace(day=1)
        while month <= self.as_of:
            y, mo = month.year, month.month
            end = min(month_end(y, mo), self.as_of)
            tag = f"{y}{mo:02d}"
            staff = r.randrange(62, 70) * 1000
            admin = r.randrange(20, 28) * 1000
            self.journal(refs, f"SEED-OPEX-{tag}", end, f"Staff salaries and administrative expenses {tag}",
                         [("5200", staff), ("5300", admin)], [("1110", staff + admin)])
            inv = r.randrange(52, 60) * 1000
            self.journal(refs, f"SEED-INVINC-{tag}", end, f"Interest on T-bills and fixed deposits {tag}",
                         [("1110", inv)], [("4400", inv)])
            month = add_months(month, 1)
        # loan appraisal fees (1% of loans disbursed in the month) and sundry commissions, summary-posted
        fr = random.Random(f"{SEED}-fees")
        month = start.replace(day=1)
        while month <= self.as_of:
            y, mo = month.year, month.month
            end = min(month_end(y, mo), self.as_of)
            disbursed = sum(lp.principal for lp in self.loans if (lp.disb.year, lp.disb.month) == (y, mo))
            fees = int(disbursed * 0.01) + fr.randrange(15, 25) * 1000
            self.journal(refs, f"SEED-FEES-{y}{mo:02d}", end,
                         f"Loan appraisal fees (1% of loans disbursed), ledger and statement fees {y}{mo:02d}",
                         [("1110", fees)], [("4200", fees)])
            month = add_months(month, 1)
        # employer check-off remittances and M-Pesa paybill sweeps clear 1130 / 1120 into the bank
        for (key, y, mo), amount in sorted(self.clearing.items()):
            end = min(month_end(y, mo), self.as_of)
            tag = f"{y}{mo:02d}"
            if key.startswith("CHECKOFF-"):
                code = key.split("-", 1)[1]
                emp = next(e for e in EMPLOYERS if e[1] == code)
                self.journal(refs, f"SEED-REMIT-{code}-{tag}", end, f"Check-off remittance {emp[0]} ({code}) {tag}",
                             [("1110", amount)], [("1130", amount)])
            elif key == "MPESA":
                if amount >= 0:
                    self.journal(refs, f"SEED-MPESA-SWEEP-{tag}", end, f"M-Pesa paybill sweep to bank {tag}",
                                 [("1110", amount)], [("1120", amount)])
                else:
                    self.journal(refs, f"SEED-MPESA-SWEEP-{tag}", end, f"M-Pesa float top-up from bank {tag}",
                                 [("1120", -amount)], [("1110", -amount)])

    def provision(self, refs, by_band):
        """Bring 1390 to the SASRA requirement: the increase over the opening provision is charged to 5400 in
        equal monthly entries over the current financial year (Jan to the as-of month)."""
        total = Decimal(0)
        for key, _, _, _, rate in SASRA_BANDS:
            total += money(by_band.get(key, Decimal(0)) * rate)
        increase = total - OPENING_PROVISION
        months = [dt.date(self.as_of.year, mo, 1) for mo in range(1, self.as_of.month + 1)]
        monthly_refs = [f"SEED-LLP-{d:%Y%m}" for d in months]
        posted = [it for ref, items in refs.items() if ref.startswith("SEED-LLP-") for it in items
                  if it.get("glAccountCode") == "5400"]
        if not any(r in refs for r in monthly_refs):
            each = money(increase / len(months))
            for i, (d, ref) in enumerate(zip(months, monthly_refs)):
                amt = each if i < len(months) - 1 else increase - each * (len(months) - 1)
                end = min(month_end(d.year, d.month), self.as_of)
                self._llp(refs, ref, end, amt, f"Loan loss provision charge {d:%b %Y} (SASRA classification)")
            return total
        net = sum((money(it["amount"]) if it["entryType"]["value"] == "DEBIT" else -money(it["amount"])) for it in posted)
        diff = increase - net
        if diff:
            self._llp(refs, f"SEED-LLP-ADJ-{self.as_of:%Y%m%d}", self.as_of, diff,
                      "Loan loss provision true-up to SASRA classification")
        return total

    def _llp(self, refs, ref, d, amount, comments):
        if amount >= 0:
            self.journal(refs, ref, d, comments, [("5400", amount)], [("1390", amount)], force=True)
        else:
            self.journal(refs, ref, d, comments + " (release)", [("1390", -amount)], [("5400", -amount)], force=True)


# --------------------------------------------------------------------------------------------------------------
# Main
# --------------------------------------------------------------------------------------------------------------


def run_parallel(seeder, fn, items, label):
    errors = []
    with ThreadPoolExecutor(max_workers=seeder.workers) as ex:
        futs = {ex.submit(fn, it): it for it in items}
        for f in as_completed(futs):
            try:
                f.result()
            except Exception as e:  # report every failure, then stop
                errors.append(f"{label} {getattr(futs[f], 'no', getattr(futs[f], 'external_id', ''))}: {e}")
    if errors:
        for e in errors[:20]:
            log("ERROR " + e)
        raise SystemExit(f"{len(errors)} {label} step(s) failed")


def band_of(days):
    for key, _, lo, hi, _ in SASRA_BANDS:
        if days >= lo and (hi is None or days <= hi):
            return key
    return "performing"


def main():
    ap = argparse.ArgumentParser(description="Seam Financials SACCO demo data loader (synthetic data only)")
    ap.add_argument("--url", required=True, help="Fineract API base, e.g. http://localhost:8080/fineract-provider/api/v1/")
    ap.add_argument("--user", required=True)
    ap.add_argument("--tenant", default="default")
    ap.add_argument("--phase", choices=["foundations", "all"], default="all",
                    help="foundations = set-up, members, accounts, employment rows; all = also the history")
    ap.add_argument("--as-of", default=DEFAULT_AS_OF.isoformat(),
                    help="date the demo history is planned against (default %(default)s); keep it fixed across runs")
    ap.add_argument("--workers", type=int, default=6)
    ap.add_argument("--insecure", action="store_true", help="skip TLS verification (self-signed certificates)")
    args = ap.parse_args()
    password = os.environ.get("FINERACT_PASSWORD")
    if not password:
        raise SystemExit("FINERACT_PASSWORD is not set")
    as_of = dt.date.fromisoformat(args.as_of)
    if as_of > dt.date.today():
        raise SystemExit(f"--as-of {as_of} is in the future")

    t0 = time.time()
    api = Api(args.url, args.user, password, args.tenant, args.insecure)
    s = Seeder(api, as_of, args.workers)
    members = build_plan(as_of)
    loans = [lp for m in members for lp in m.loans]
    s.loans = loans

    log("[1/4] Set-up: configuration, currency, offices, payment types, GL accounts, codes, datatable, products")
    s.configure()
    s.offices()
    s.payment_types()
    s.gl_accounts()
    s.codes()
    s.datatable()
    bucket = s.delinquency_bucket()
    s.savings_products_()
    s.share_product()
    s.loan_products(bucket)

    log(f"[2/4] Members: {len(members)} clients with BDEP/FSAV/SHC accounts and employment rows")
    run_parallel(s, s.member_foundation, members, "member")

    if args.phase == "all":
        log("[3/4] History: deposits, savings, share contributions, loans, guarantors, repayments")
        refs = s.existing_refs()
        start = min(m.join for m in members).replace(day=1)
        s.opening_balances(refs, start)
        s.opening_adjustment(refs, start)

        def member_history(m):
            s.savings_history(m.bdep_id, m.bdep_txns, m.emp_code)
            if m.fsav_id:
                s.savings_history(m.fsav_id, m.fsav_txns, m.emp_code)
            s.share_history(m)
            # annual interest for completed years (posted by Fineract dated 1 Jan); re-running posts nothing new.
            # Done per account because the "Post Interest For Savings" job does not pick up back-dated accounts.
            for sid in (m.bdep_id, m.fsav_id):
                if sid:
                    s.api.post(f"savingsaccounts/{sid}", {}, command="postInterest")

        run_parallel(s, member_history, members, "member history")
        run_parallel(s, s.loan_history, loans, "loan")
        log("[4/4] Journal entries: monthly expenses, investment income, check-off remittances, M-Pesa sweeps, LLP")
        s.monthly_entries(refs, start)
        # Fineract's own nightly jobs, run now so the demo state is complete: non-performing-asset flags
        # (90+ days overdue) and GL running balances
        for job in ("Update Non Performing Assets", "Update Accounting Running Balances"):
            s.run_job(job)

    # ---------------- summary ----------------
    summary(s, members, loans, args.phase, t0)


def summary(s, members, loans, phase, t0):
    api = s.api
    log("")
    log("Created this run: " + (", ".join(f"{k} {v}" for k, v in sorted(s.created.items())) or "nothing (already seeded)"))
    deposits = Decimal(0)
    fosa = Decimal(0)
    shares = Decimal(0)
    for m in members:
        b = api.get(f"savingsaccounts/{m.bdep_id}")
        deposits += Decimal(str(b["summary"].get("accountBalance", 0)))
        if m.fsav_id:
            f = api.get(f"savingsaccounts/{m.fsav_id}")
            fosa += Decimal(str(f["summary"].get("accountBalance", 0)))
        sh = api.get(f"accounts/share/{m.shc_id}")
        shares += Decimal(str(sh.get("summary", {}).get("totalApprovedShares", 0))) * 100
    log(f"Members: {len(members)} (M1001-M{1000 + len(members)}); check-off "
        f"{sum(1 for m in members if m.employer)}; BDEP {len(members)}, FSAV {sum(1 for m in members if m.fsav_id)}, "
        f"SHC {len(members)} accounts")
    log(f"BOSA deposits KES {deposits:,.0f}; FOSA savings KES {fosa:,.0f}; share capital KES {shares:,.0f}")
    if phase != "all":
        log(f"Done in {time.time() - t0:.0f}s ({api.calls} API calls)")
        return
    by_band = {k: Decimal(0) for k, *_ in SASRA_BANDS}
    count_band = {k: 0 for k, *_ in SASRA_BANDS}
    mismatches = []
    total_out = Decimal(0)
    for lp in loans:
        loan = api.get(f"loans/{lp.loan_id}", associations="collection")
        out = Decimal(str(loan.get("summary", {}).get("principalOutstanding", 0)))
        days = (loan.get("delinquent") or {}).get("delinquentDays") or 0
        band = band_of(days)
        by_band[band] += out
        count_band[band] += 1
        total_out += out
        if band != lp.band:
            mismatches.append(f"{lp.external_id} planned {lp.band} actual {band} ({days} days)")
    for key, label, *_ in SASRA_BANDS:
        log(f"  {label:<28} {count_band[key]:>3} loans  KES {by_band[key]:>14,.2f}")
    log(f"Loans: {len(loans)}; principal outstanding KES {total_out:,.2f}")
    refs = s.existing_refs()
    llp = s.provision(refs, by_band)
    log(f"Loan loss provision KES {llp:,.2f}")
    for mm in mismatches:
        log("  WARNING band " + mm)
    gl_summary(api)
    log(f"Done in {time.time() - t0:.0f}s ({api.calls} API calls)")


def gl_summary(api):
    """Balance sheet from every journal entry line (no reliance on the running-balance job)."""
    bal, typ = {}, {}
    offset = 0
    while True:
        page = api.get("journalentries", offset=offset, limit=5000)
        items = page.get("pageItems", [])
        for it in items:
            c = it["glAccountCode"]
            typ[c] = it["glAccountType"]["value"]
            amt = Decimal(str(it["amount"]))
            bal[c] = bal.get(c, Decimal(0)) + (amt if it["entryType"]["value"] == "DEBIT" else -amt)
        offset += len(items)
        if not items or offset >= page.get("totalFilteredRecords", 0):
            break
    g = lambda *codes: sum((bal.get(c, Decimal(0)) for c in codes), Decimal(0))
    of = lambda kind: sum((v for c, v in bal.items() if typ[c] == kind), Decimal(0))
    assets, liabilities, equity = of("ASSET"), -of("LIABILITY"), -of("EQUITY")
    surplus = -of("INCOME") - of("EXPENSE")
    liquid = g("1100", "1110", "1120", "1130", "1200", "1210")
    deposits = -g("2100", "2110")
    short_term = -g("2150", "2200", "2210", "2400", "2500")
    institutional = -g("3200", "3210", "3300") + surplus
    core = institutional - g("3100")
    log(f"Balance sheet: total assets KES {assets:,.0f}; liabilities {liabilities:,.0f}; equity {equity:,.0f}; "
        f"surplus to date {surplus:,.0f}")
    log(f"  liquid assets {liquid:,.0f}; liquidity ratio {liquid / (deposits + short_term) * 100:.1f}% "
        f"(liquid / all deposits + short-term liabilities)")
    log(f"  core capital before SASRA deductions (see the SASRA Returns screen for Form 1) {core:,.0f} = {core / assets * 100:.1f}% of assets, {core / deposits * 100:.1f}% of deposits; "
        f"institutional capital {institutional / assets * 100:.1f}% of assets")


if __name__ == "__main__":
    main()
