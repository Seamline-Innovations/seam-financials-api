#!/bin/zsh
# Deploys the Seam Financials demo to the shared k3s demo droplet. Run from the fineract repository root:
#   seam/deploy/deploy.sh DROPLET_IP [--no-build]
# Expects the web-app fork beside this repository (../web-app). Builds both images for linux/amd64 without emulation
# (Fineract through Jib, the web app as static files), sends them into k3s (no registry), creates the secrets on the
# droplet the first time (random, never shown), applies the manifests, and waits for the roll-out. The public address
# (Ingress) is applied only once the default administrator sign-in no longer works: run seam/deploy/set-password.sh first.
set -euo pipefail
cd "$(dirname "$0")/../.."
host=${1:?usage: deploy.sh DROPLET_IP [--no-build]}
ns=seamfinancials
webapp=../web-app
ssh_=(ssh -o ControlMaster=auto -o ControlPath=$HOME/.ssh/cm/%r@%h -o ControlPersist=10m root@$host)
mkdir -p ~/.ssh/cm
kc() { "${ssh_[@]}" k3s kubectl "${(q)@}"; }

if [[ "${2:-}" != --no-build ]]; then
  echo "Building Fineract with the Seam Financials custom modules (linux/amd64)"
  JAVA_HOME=${JAVA_HOME_25:-/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home} \
    ./gradlew --no-daemon -q :custom:docker:jibBuildTar -Djib.arch=amd64 -x test -x check \
    -Porg.gradle.java.installations.paths=${JAVA_HOME_25:-/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home}
  docker load -q -i custom/docker/build/jib-image.tar | awk '{print $NF}' | head -1 | xargs -I{} docker tag {} seamfin-api:demo
  echo "Building the web app"
  (cd $webapp && python3 -I seam/rebrand.py && NODE_OPTIONS=--max-old-space-size=8192 npx ng build --configuration production --output-path=dist-seam >/dev/null)
  echo "Building the member portal (served at /member/)"
  (cd $webapp && npx ng build member-portal --configuration production >/dev/null)
  rm -rf seam/deploy/web/browser && cp -R $webapp/dist-seam/browser seam/deploy/web/browser
  cp -R $webapp/dist-member/browser seam/deploy/web/browser/member
  docker buildx build --platform linux/amd64 -q -t seamfin-web:demo --load seam/deploy/web >/dev/null
  rm -rf seam/deploy/web/browser
fi
[[ $(docker image inspect -f '{{.Architecture}}' seamfin-api:demo) == amd64 ]] || { echo "seamfin-api:demo is not amd64."; exit 1; }

echo "Sending images"
docker save seamfin-api:demo seamfin-web:demo | gzip -1 | "${ssh_[@]}" 'gunzip | k3s ctr -n k8s.io images import - >/dev/null'

awk 'BEGIN{RS="---\n"} /kind: Namespace/' seam/deploy/k8s/seamfinancials.yaml | kc apply -f - >/dev/null
if ! kc -n $ns get secret seamfin-secrets >/dev/null 2>&1; then
  echo "Creating secrets on the droplet"
  "${ssh_[@]}" "k3s kubectl -n $ns create secret generic seamfin-secrets \
    --from-literal=postgres-password=\$(openssl rand -hex 24) \
    --from-literal=fineract-db-password=\$(openssl rand -hex 24) \
    --from-literal=master-password=\$(openssl rand -hex 24) >/dev/null"
fi

echo "Applying manifests"
kc apply -f - < seam/deploy/k8s/seamfinancials.yaml >/dev/null
kc -n $ns rollout restart deploy/fineract deploy/web >/dev/null
kc -n $ns rollout status deploy/db --timeout=300s
echo "Waiting for Fineract (the first start migrates the database and takes several minutes)"
kc -n $ns rollout status deploy/fineract --timeout=1500s
kc -n $ns rollout status deploy/web --timeout=300s

# Public only when Fineract's well-known default sign-in is gone.
code=$(kc -n $ns exec deploy/web -- curl -s -o /dev/null -w '%{http_code}' -u mifos:password \
  -H 'Fineract-Platform-TenantId: default' http://fineract:8080/fineract-provider/api/v1/users/1)
if [[ $code == 200 ]]; then
  echo "The default administrator sign-in still works, so the site is NOT public yet."
  echo "Run: seam/deploy/set-password.sh $host   then run this script again with --no-build."
  exit 2
fi
kc apply -f - < seam/deploy/k8s/ingress.yaml >/dev/null
echo "Seam Financials demo: https://financials-demo.seamlineinnovations.com"
