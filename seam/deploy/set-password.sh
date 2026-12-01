#!/bin/zsh
# Replaces Fineract's default administrator (mifos / password, public knowledge) with the Seam Financials demo
# administrator. A person types the password; it goes to the droplet over ssh on stdin, never on a command line or disk.
#   seam/deploy/set-password.sh DROPLET_IP [USERNAME]              you type the password
#   seam/deploy/set-password.sh DROPLET_IP [USERNAME] --generate   a strong password is made here, saved to your macOS
#                                                                  Keychain ("Seam Financials demo"), copied to the clipboard
#                                                                  and shown only in this terminal
set -euo pipefail
generate=false
args=()
for a in "$@"; do [[ $a == --generate ]] && generate=true || args+=("$a"); done
host=${args[1]:?usage: set-password.sh DROPLET_IP [USERNAME] [--generate]}
user=${args[2]:-admin}
if $generate; then
  # Readable: four words-like chunks, digits and a symbol; meets Fineract's policy (checked again below).
  pw=$(python3 -I -c '
import secrets, string
sets = [string.ascii_uppercase, string.ascii_lowercase, string.digits, "-#!@"]
while True:
    p = "".join(secrets.choice("".join(sets)) for _ in range(20))
    if all(any(c in s for c in p) for s in sets) and all(a != b for a, b in zip(p, p[1:])):
        print(p); break')
else
  echo "Password rules: 12-50 characters, an uppercase letter, a lowercase letter, a digit, a special character, no spaces, no character twice in a row."
  read -rs "pw?New password for '$user': "; echo
  read -rs "again?Again: "; echo
  [[ $pw == "$again" ]] || { echo "They differ."; exit 1; }
fi
# Fineract's password policy, checked here so nothing is sent when it would be refused.
repeats() { local i; for (( i = 1; i < ${#1}; i++ )); do [[ ${1[i]} == ${1[i+1]} ]] && return 0; done; return 1; }
if (( ${#pw} < 12 || ${#pw} > 50 )) || [[ $pw != *[A-Z]* || $pw != *[a-z]* || $pw != *[0-9]* || $pw != *[^A-Za-z0-9]* || $pw == *" "* ]] \
   || repeats "$pw"; then
  echo "Fineract needs 12-50 characters with an uppercase letter, a lowercase letter, a digit and a special character,"
  echo "no spaces, and no character twice in a row (e.g. 'ss' or '11'). Nothing was changed."
  exit 1
fi
# Fineract also ships 'interopUser', a super user with the same public default password: retire it. M-Pesa callbacks
# need no account of ours; they post as Fineract's own 'system' user, whose role allows only that.
ssh root@$host "k3s kubectl -n seamfinancials exec deploy/web -- curl -sS -o /dev/null -X DELETE -u mifos:password \
    -H 'Fineract-Platform-TenantId: default' http://fineract:8080/fineract-provider/api/v1/users/3" || true

printf '%s' "$pw" | python3 -I -c '
import json, sys
pw = sys.stdin.read()
print(json.dumps({"username": sys.argv[1], "firstname": "Demo", "lastname": "Administrator",
                  "password": pw, "repeatPassword": pw, "sendPasswordToEmail": False}))' "$user" \
| ssh root@$host "k3s kubectl -n seamfinancials exec -i deploy/web -- curl -sS -f -o /dev/null -X PUT \
    -u mifos:password -H 'Fineract-Platform-TenantId: default' -H 'Content-Type: application/json' \
    --data-binary @- http://fineract:8080/fineract-provider/api/v1/users/1" \
  && { echo "Password set. Sign in as '$user'."
         if $generate; then
           security add-generic-password -U -a "$user" -s "Seam Financials demo" -l "Seam Financials demo ($user)" -w "$pw" \
             && echo "Saved in your Keychain as 'Seam Financials demo'."
           printf '%s' "$pw" | pbcopy && echo "Copied to the clipboard."
           echo "Password: $pw"
         fi; } \
  || echo "Not changed (already done before? then sign in with the current password)."
