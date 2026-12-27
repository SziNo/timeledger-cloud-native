#!/usr/bin/env bash
# ==========================================================================================
# The first company and its first administrator, on a fresh build: the hand steps of the live test (phase H) in one
# command. Run it once per build, after ./scripts/apply-all.sh, when Argo CD shows the app Synced and Healthy.
#
#   1. create-tenant   the company (the one-off Job in k8s/jobs/create-tenant); its log has the new tenant id
#   2. add-member      the person as the tenant's admin (k8s/jobs/add-member), found by e-mail at the first sign-in
#   3. Cognito         the sign-in account: the e-mail (marked verified), custom:tenant_id, a permanent password
#   4. clean-up        the two ConfigMaps with the name and the e-mail address are deleted (personal data)
#
# Usage:  ./scripts/first-admin.sh --email you@example.com --name "Your Name"
#                                  [--tenant "Example Ltd"] [--time-zone Europe/Budapest]
#
# The password is generated here and printed once: it is not saved anywhere (a new build makes a new user pool, so
# it never outlives the build). The e-mail address stays out of git: it goes only into the cluster and Cognito.
# Cognito sends no e-mail (--message-action SUPPRESS): the address is marked verified, which the app needs to link the
# account to the member (apps/api/README.md, "Sign-in").
# ==========================================================================================
source "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"

NS="timeledger"
email=""
name=""
tenant="Example Ltd"
time_zone="Europe/Budapest"

while [ $# -gt 0 ]; do
  case "$1" in
    --email) email="${2:-}"; shift 2 ;;
    --name) name="${2:-}"; shift 2 ;;
    --tenant) tenant="${2:-}"; shift 2 ;;
    --time-zone) time_zone="${2:-}"; shift 2 ;;
    *) fail "unknown argument: $1 (usage: --email <address> --name \"<name>\" [--tenant \"<company>\"] [--time-zone <zone>])" ;;
  esac
done
[ -n "$email" ] || fail "--email is required"
[ -n "$name" ] || fail "--name is required"
[[ "$email" == *@*.* ]] || fail "--email does not look like an e-mail address: $email"

require_tools terraform aws kubectl openssl git
require_aws
kubectl get namespace "$NS" > /dev/null 2>&1 || fail "no namespace $NS: is the app deployed? (kubectl -n argocd get applications)"
kubectl -n "$NS" get configmap rds-ca > /dev/null 2>&1 || fail "the app's first sync is not done yet (no ConfigMap rds-ca): wait for Synced, Healthy"
kubectl -n "$NS" get secret migrate api > /dev/null 2>&1 || fail "the Secrets migrate and api are not there yet (External Secrets): wait for the first sync"

region=$(tfvar "$TF_DIR/bootstrap/terraform.tfvars" region)
pool_id=$(tf app output -raw cognito_user_pool_id 2> /dev/null) || fail "no cognito_user_pool_id output: is terraform/app applied?"
frontend_url=$(tf app output -raw frontend_url 2> /dev/null) || fail "no frontend_url output: is terraform/app applied?"

# Once per build: a second run would make a second company. Cognito tells whether this person exists already.
if aws cognito-idp admin-get-user --region "$region" --user-pool-id "$pool_id" --username "$email" > /dev/null 2>&1; then
  fail "a Cognito user with this e-mail exists already: this build has its first admin (nothing was changed)"
fi
for job in create-tenant add-member; do
  kubectl -n "$NS" get job "$job" > /dev/null 2>&1 \
    && fail "the Job $job is still there (from an earlier run, kept 10 minutes): check its log, or delete it first"
done

# The ConfigMaps go at the end, also after a failure: they hold a name and an e-mail address.
cleanup() { kubectl -n "$NS" delete configmap first-tenant first-admin --ignore-not-found > /dev/null 2>&1 || true; }
trap cleanup EXIT

# run_job <folder> <job>: apply the one-off Job, wait for it, print its log; fail with the log if it failed
run_job() {
  kubectl apply -k "$REPO_ROOT/k8s/jobs/$1" > /dev/null
  if ! kubectl -n "$NS" wait --for=condition=complete "job/$2" --timeout=5m > /dev/null; then
    kubectl -n "$NS" logs "job/$2" --tail=30 >&2 || true
    fail "the Job $2 did not complete (its log is above)"
  fi
}

log "1. The company: $tenant ($time_zone)"
kubectl -n "$NS" create configmap first-tenant \
  --from-literal=TENANT_NAME="$tenant" --from-literal=TENANT_TIME_ZONE="$time_zone" > /dev/null
run_job create-tenant create-tenant
tenant_id=$(kubectl -n "$NS" logs job/create-tenant | grep -oE '"tenantId" *: *"[0-9a-f-]{36}"' | grep -oE '[0-9a-f-]{36}' | head -n 1)
[ -n "$tenant_id" ] || fail "no tenantId in create-tenant's log: kubectl -n $NS logs job/create-tenant"
info "tenant id: $tenant_id"

log "2. The admin in the app: $name"
kubectl -n "$NS" create configmap first-admin --from-literal=TENANT_ID="$tenant_id" \
  --from-literal=MEMBER_EMAIL="$email" --from-literal=MEMBER_NAME="$name" > /dev/null
run_job add-member add-member
info "member added (role admin); the app links the sign-in account at the first sign-in"

log "3. The sign-in account in Cognito"
# Letters, digits and symbols, 26 characters: Cognito's policy (12+, upper, lower, digit, symbol) always holds.
password="Tl-$(openssl rand -hex 10)-9X"
aws cognito-idp admin-create-user --region "$region" --user-pool-id "$pool_id" --username "$email" \
  --user-attributes Name=email,Value="$email" Name=email_verified,Value=true Name=custom:tenant_id,Value="$tenant_id" \
  --message-action SUPPRESS > /dev/null
aws cognito-idp admin-set-user-password --region "$region" --user-pool-id "$pool_id" --username "$email" \
  --password "$password" --permanent
info "account made, password permanent (no change asked at the first sign-in)"

log "Done in $(elapsed). Sign in:"
info "address:  $frontend_url"
info "e-mail:   $email"
info "password: $password"
info "(printed only here, saved nowhere; the next build makes a new user pool, so run this again then)"
