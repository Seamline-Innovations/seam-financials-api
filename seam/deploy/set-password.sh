#!/bin/zsh
# Replaces Fineract's default administrator (mifos / password, public knowledge) with the Seam Financials demo
# administrator. A person types the password; it goes to the droplet over ssh on stdin, never on a command line or disk.
#   seam/deploy/set-password.sh DROPLET_IP [USERNAME]
set -euo pipefail
host=${1:?usage: set-password.sh DROPLET_IP [USERNAME]}
user=${2:-admin}
read -rs "pw?New password for '$user' (12+ characters): "; echo
read -rs "again?Again: "; echo
[[ $pw == "$again" ]] || { echo "They differ."; exit 1; }
(( ${#pw} >= 12 )) || { echo "Fewer than 12 characters."; exit 1; }
printf '%s' "$pw" | python3 -I -c '
import json, sys
pw = sys.stdin.read()
print(json.dumps({"username": sys.argv[1], "firstname": "Demo", "lastname": "Administrator",
                  "password": pw, "repeatPassword": pw, "sendPasswordToEmail": False}))' "$user" \
| ssh root@$host "k3s kubectl -n seamfinancials exec -i deploy/web -- curl -sS -f -o /dev/null -X PUT \
    -u mifos:password -H 'Fineract-Platform-TenantId: default' -H 'Content-Type: application/json' \
    --data-binary @- http://fineract:8080/fineract-provider/api/v1/users/1" \
  && echo "Password set. Sign in as '$user'." \
  || echo "Not changed (already done before? then sign in with the current password)."
