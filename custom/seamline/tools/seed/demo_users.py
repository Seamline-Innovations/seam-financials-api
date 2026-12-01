#!/usr/bin/env python3
"""Demo sign-ins for Seam Financials: one person per standard SACCO role (see sacco_roles.py, run that first).

Each user gets a strong generated password that is saved only in the macOS Keychain of the machine running this script,
under "Seam Financials demo" with the username as the account. Nothing is printed. Existing users are left as they are.

    seam/deploy/demo-users.sh            (reads the admin password from the Keychain and runs this)

Standard library only. The administrator's password comes only from the environment (FINERACT_PASSWORD).
"""
import argparse
import os
import secrets
import string
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sacco_roles import Api  # noqa: E402

KEYCHAIN_SERVICE = "Seam Financials demo"

# username: (first name, last name, role)
USERS = {
    "teller": ("Grace", "Wanjiru", "Teller"),
    "loans.officer": ("Brian", "Otieno", "Loans Officer"),
    "credit.manager": ("Faith", "Mutua", "Credit Manager"),
    "accountant": ("Peter", "Kamau", "Accountant"),
    "ceo": ("Jane", "Njeri", "CEO / Manager"),
}


def generate_password():
    """Fineract's policy: 12-50 characters, upper, lower, digit and special character, no character twice in a row."""
    sets = [string.ascii_uppercase, string.ascii_lowercase, string.digits, "-#!@"]
    alphabet = "".join(sets)
    while True:
        p = "".join(secrets.choice(alphabet) for _ in range(20))
        if all(any(c in s for c in p) for s in sets) and all(a != b for a, b in zip(p, p[1:])):
            return p


def save_to_keychain(username, password):
    subprocess.run(
        ["security", "add-generic-password", "-U", "-a", username, "-s", KEYCHAIN_SERVICE,
         "-l", f"{KEYCHAIN_SERVICE} ({username})", "-w", password],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--url", required=True)
    ap.add_argument("--user", default="admin")
    ap.add_argument("--tenant", default="default")
    a = ap.parse_args()
    password = os.environ.get("FINERACT_PASSWORD")
    if not password:
        sys.exit("Set FINERACT_PASSWORD.")
    api = Api(a.url, a.user, password, a.tenant)

    roles = {r["name"]: r["id"] for r in api.call("GET", "roles")}
    head_office = next(o["id"] for o in api.call("GET", "offices") if o.get("parentId") is None)
    existing = {u["username"] for u in api.call("GET", "users")}
    for username, (first, last, role) in USERS.items():
        if role not in roles:
            sys.exit(f"Role '{role}' is missing: run sacco_roles.py first.")
        if username in existing:
            print(f"{username} ({role}): already exists, left unchanged")
            continue
        pw = generate_password()
        # Keychain first: if it fails, no account exists whose password nobody has.
        save_to_keychain(username, pw)
        api.call("POST", "users", {
            "username": username, "firstname": first, "lastname": last,
            "email": f"{username}@seamfinancials.invalid", "officeId": head_office, "roles": [roles[role]],
            "sendPasswordToEmail": False, "passwordNeverExpires": True, "password": pw, "repeatPassword": pw,
        })
        print(f"{username} ({role}): created, password saved in the Keychain")


if __name__ == "__main__":
    main()
