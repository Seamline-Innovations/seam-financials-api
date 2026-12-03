#!/usr/bin/env python3
"""Standard SACCO roles for Seam Financials: Teller, Loans Officer, Credit Manager, Accountant, CEO / Manager.

Each role carries only the Fineract permissions its job needs, so the menu shows each person only their own work.
Idempotent: roles are found by name and their permissions are set to exactly the list below on every run.

    FINERACT_PASSWORD=... python3 -I custom/seamline/tools/seed/sacco_roles.py --url https://host/fineract-provider/api/v1/ --user admin

Standard library only. The password comes only from the environment.
"""
import argparse
import base64
import json
import os
import sys
import urllib.error
import urllib.request

ROLES = {
    "Teller": (
        "Receives deposits, withdrawals and loan repayments at the counter, sends M-Pesa payment prompts and gives members their portal PIN.",
        [
            "READ_CLIENT", "READ_CLIENTIDENTIFIER", "READ_CLIENTIMAGE", "READ_DOCUMENT",
            "READ_SAVINGSACCOUNT", "DEPOSIT_SAVINGSACCOUNT", "WITHDRAWAL_SAVINGSACCOUNT",
            "READ_LOAN", "REPAYMENT_LOAN", "READ_GUARANTOR",
            "READ_SEAM_MPESA", "STKPUSH_SEAM_MPESA",
            "READ_SEAM_PORTALACCESS", "ISSUEPIN_SEAM_PORTALACCESS",
        ],
    ),
    "Loans Officer": (
        "Registers members, opens accounts, prepares loan applications with guarantors, collateral and documents, and manages members' portal access.",
        [
            "READ_CLIENT", "CREATE_CLIENT", "UPDATE_CLIENT",
            "READ_CLIENTIDENTIFIER", "CREATE_CLIENTIDENTIFIER", "UPDATE_CLIENTIDENTIFIER",
            "READ_CLIENTIMAGE", "CREATE_CLIENTIMAGE", "READ_CLIENTNOTE", "CREATE_CLIENTNOTE",
            "READ_DOCUMENT", "CREATE_DOCUMENT",
            "READ_SAVINGSACCOUNT", "CREATE_SAVINGSACCOUNT",
            "READ_LOAN", "CREATE_LOAN", "UPDATE_LOAN", "READ_LOANPRODUCT", "READ_LOANNOTE", "CREATE_LOANNOTE",
            "READ_GUARANTOR", "CREATE_GUARANTOR", "UPDATE_GUARANTOR",
            "READ_COLLATERAL", "CREATE_COLLATERAL", "UPDATE_COLLATERAL",
            "READ_SEAM_PORTALACCESS", "ISSUEPIN_SEAM_PORTALACCESS", "DISABLE_SEAM_PORTALACCESS",
            "READ_REPORT",
        ],
    ),
    "Credit Manager": (
        "Approves, rejects and disburses loans and activates members and accounts.",
        [
            "READ_CLIENT", "READ_CLIENTIDENTIFIER", "READ_DOCUMENT", "ACTIVATE_CLIENT", "REJECT_CLIENT",
            "READ_SAVINGSACCOUNT", "APPROVE_SAVINGSACCOUNT", "ACTIVATE_SAVINGSACCOUNT", "REJECT_SAVINGSACCOUNT",
            "READ_LOAN", "APPROVE_LOAN", "REJECT_LOAN", "DISBURSE_LOAN", "READ_LOANNOTE",
            "READ_GUARANTOR", "READ_COLLATERAL", "READ_LOANPRODUCT",
            "READ_REPORT",
        ],
    ),
    "Accountant": (
        "Keeps the books: journal entries, chart of accounts, period closing, check-off posting, M-Pesa suspense and SASRA returns.",
        [
            "READ_JOURNALENTRY", "CREATE_JOURNALENTRY", "READ_GLACCOUNT", "READ_GLCLOSURE", "CREATE_GLCLOSURE",
            "READ_OFFICETRANSACTION",
            "READ_CLIENT", "READ_SAVINGSACCOUNT", "READ_LOAN",
            "READ_SEAM_CHECKOFF", "POST_SEAM_CHECKOFF",
            "READ_SEAM_MPESA", "ALLOCATE_SEAM_MPESA",
            "READ_SEAM_SASRA", "READ_REPORT",
        ],
    ),
    "CEO / Manager": (
        "Sees everything, approves or rejects loans and reads every report, including SASRA returns.",
        ["ALL_FUNCTIONS_READ", "APPROVE_LOAN", "REJECT_LOAN", "REPORTING_SUPER_USER", "READ_SEAM_SASRA"],
    ),
}


class Api:
    def __init__(self, url, user, password, tenant):
        self.url = url if url.endswith("/") else url + "/"
        token = base64.b64encode(f"{user}:{password}".encode()).decode()
        self.headers = {"Authorization": f"Basic {token}", "Fineract-Platform-TenantId": tenant, "Content-Type": "application/json"}

    def call(self, method, path, body=None):
        req = urllib.request.Request(self.url + path, method=method, headers=self.headers,
                                     data=json.dumps(body).encode() if body is not None else None)
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                text = r.read().decode()
                return json.loads(text) if text else None
        except urllib.error.HTTPError as e:
            sys.exit(f"{method} {path} failed: {e.code} {e.read().decode()[:400]}")


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--url", required=True)
    ap.add_argument("--user", required=True)
    ap.add_argument("--tenant", default="default")
    a = ap.parse_args()
    password = os.environ.get("FINERACT_PASSWORD")
    if not password:
        sys.exit("Set FINERACT_PASSWORD.")
    api = Api(a.url, a.user, password, a.tenant)

    known = {p["code"] for p in api.call("GET", "permissions")}
    existing = {r["name"]: r["id"] for r in api.call("GET", "roles")}
    for name, (description, codes) in ROLES.items():
        missing = [c for c in codes if c not in known]
        if missing:
            sys.exit(f"{name}: unknown permission codes {missing}")
        if name in existing:
            role_id = existing[name]
            action = "updated"
        else:
            role_id = api.call("POST", "roles", {"name": name, "description": description})["resourceId"]
            action = "created"
        # Exactly this list: everything else off.
        current = api.call("GET", f"roles/{role_id}/permissions")
        wanted = set(codes)
        flags = {p["code"]: (p["code"] in wanted) for p in current["permissionUsageData"] if p.get("selected") or p["code"] in wanted}
        api.call("PUT", f"roles/{role_id}/permissions", {"permissions": flags})
        print(f"{name}: {action}, {len(codes)} permissions")


if __name__ == "__main__":
    main()
