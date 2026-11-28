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
# First, while Fineract's default sign-in still works: the services' own account (M-Pesa callbacks post with it). Its password is
# generated on the droplet and kept only in the Kubernetes secret seamfin-service-account.
ssh root@$host 'bash -s' <<'REMOTE'
set -euo pipefail
k() { k3s kubectl -n seamfinancials "$@"; }
if k get secret seamfin-service-account >/dev/null 2>&1; then echo "Service account already set up."; exit 0; fi
pw=$(openssl rand -hex 24)
body=$(printf '{"username":"seam-services","firstname":"Seam","lastname":"Services","email":"services@seamfinancials.invalid","officeId":1,"roles":[1],"sendPasswordToEmail":false,"passwordNeverExpires":true,"password":"%s","repeatPassword":"%s"}' "$pw" "$pw")
printf '%s' "$body" | k exec -i deploy/web -- curl -sS -f -o /dev/null -X POST -u mifos:password \
  -H 'Fineract-Platform-TenantId: default' -H 'Content-Type: application/json' --data-binary @- \
  http://fineract:8080/fineract-provider/api/v1/users
k create secret generic seamfin-service-account --from-literal=username=seam-services --from-literal=password="$pw" >/dev/null
echo "Service account created."
REMOTE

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
