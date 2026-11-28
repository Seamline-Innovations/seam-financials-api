#!/bin/zsh
# Stores the Daraja (M-Pesa) SANDBOX app's credentials on the demo droplet as the Kubernetes secret seamfin-mpesa, which the
# Fineract deployment reads as SEAM_MPESA_* environment variables (Spring binds them to seam.mpesa.*: SEAM_MPESA_CONSUMERKEY -> seam.mpesa.consumer-key). A person types the values; they travel to the droplet over ssh on stdin,
# never on a command line or disk here. The callback token (the secret part of the callback URLs) is generated on the droplet.
#   seam/deploy/set-mpesa-credentials.sh DROPLET_IP
# Then run seam/deploy/deploy.sh DROPLET_IP --no-build (or a full deploy) so Fineract restarts in Sandbox mode.
set -euo pipefail
host=${1:?usage: set-mpesa-credentials.sh DROPLET_IP}
echo "From https://developer.safaricom.co.ke/dashboard/myapps (your sandbox app) and its Test credentials page."
read -rs "key?Consumer Key: "; echo
read -rs "secret?Consumer Secret: "; echo
read -rs "passkey?Lipa na M-Pesa Online Passkey (sandbox, for shortcode 174379): "; echo
read -r "c2b?C2B test shortcode (6 digits, e.g. 600xxx): "
[[ -n $key && -n $secret && -n $passkey ]] || { echo "All three values are needed. Nothing was changed."; exit 1; }
[[ $c2b == <100000-999999> ]] || { echo "The C2B shortcode is 6 digits. Nothing was changed."; exit 1; }

# The droplet-side script travels as the ssh command (it holds no secrets); the values travel on stdin, one per line.
remote=$(cat <<'REMOTE'
set -euo pipefail
IFS= read -r key; IFS= read -r secret; IFS= read -r passkey; IFS= read -r c2b
token=$(k3s kubectl -n seamfinancials get secret seamfin-mpesa -o jsonpath='{.data.SEAM_MPESA_CALLBACKTOKEN}' 2>/dev/null | base64 -d || true)
[ -n "$token" ] || token=$(openssl rand -hex 24)
k3s kubectl -n seamfinancials create secret generic seamfin-mpesa \
  --from-literal=SEAM_MPESA_MODE=Sandbox \
  --from-literal=SEAM_MPESA_DARAJABASEURL=https://sandbox.safaricom.co.ke/ \
  --from-literal=SEAM_MPESA_CONSUMERKEY="$key" \
  --from-literal=SEAM_MPESA_CONSUMERSECRET="$secret" \
  --from-literal=SEAM_MPESA_SHORTCODE=174379 \
  --from-literal=SEAM_MPESA_PASSKEY="$passkey" \
  --from-literal=SEAM_MPESA_C2BSHORTCODE="$c2b" \
  --from-literal=SEAM_MPESA_CALLBACKBASEURL=https://financials-demo.seamlineinnovations.com \
  --from-literal=SEAM_MPESA_CALLBACKTOKEN="$token" \
  --dry-run=client -o yaml | k3s kubectl apply -f - >/dev/null
echo "Daraja sandbox credentials stored on the droplet (secret seamfin-mpesa)."
REMOTE
)
printf '%s\n%s\n%s\n%s\n' "$key" "$secret" "$passkey" "$c2b" | ${SSH:-ssh} root@$host "bash -c ${(qq)remote}"
