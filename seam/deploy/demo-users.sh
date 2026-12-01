#!/bin/zsh
# Creates one demo sign-in per SACCO role (Teller, Loans Officer, Credit Manager, Accountant, CEO / Manager).
# Signs in as the demo administrator, whose password set-password.sh --generate saved in the Keychain. Each new
# user's password is generated and saved in the Keychain under "Seam Financials demo"; nothing is printed.
#   seam/deploy/demo-users.sh [HOST]          default host: financials-demo.seamlineinnovations.com
set -euo pipefail
host=${1:-financials-demo.seamlineinnovations.com}
here=${0:A:h}
FINERACT_PASSWORD=$(security find-generic-password -a admin -s "Seam Financials demo" -w) \
  || { echo "No 'Seam Financials demo' admin password in the Keychain (run set-password.sh --generate)."; exit 1; }
export FINERACT_PASSWORD
python3 -I "$here/../../custom/seamline/tools/seed/sacco_roles.py" --url "https://$host/fineract-provider/api/v1/" --user admin
python3 -I "$here/../../custom/seamline/tools/seed/demo_users.py" --url "https://$host/fineract-provider/api/v1/" --user admin
