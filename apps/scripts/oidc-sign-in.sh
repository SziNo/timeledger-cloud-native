# Sourced by apps/scripts/compose-check.sh and apps/scripts/measure-load.sh: signs a demo user in at the
# local Keycloak with the authorization code flow and PKCE, as a browser does, with curl.
# The caller sets: kc (the realm URL), redirect (an allowed redirect URI), jar (a cookie file);
# so shellcheck cannot see them assigned here (SC2154).
# shellcheck shell=bash disable=SC2154

# An access token for $1 (password "demo"), the way the browser gets one.
sign_in() {
  local verifier challenge page action location code
  : >"$jar"
  verifier=$(head -c 32 /dev/urandom | base64 | tr '+/' '-_' | tr -d '=\n')
  challenge=$(printf '%s' "$verifier" | openssl dgst -sha256 -binary | base64 | tr '+/' '-_' | tr -d '=\n')
  page=$(curl -sf -c "$jar" -G "$kc/protocol/openid-connect/auth" \
    --data-urlencode client_id=timeledger-web --data-urlencode response_type=code \
    --data-urlencode scope=openid --data-urlencode redirect_uri="$redirect" \
    --data-urlencode state=check --data-urlencode code_challenge="$challenge" \
    --data-urlencode code_challenge_method=S256)
  action=$(grep -oE 'action="[^"]+"' <<<"$page" | head -1 | sed -e 's/^action="//' -e 's/"$//' -e 's/&amp;/\&/g')
  location=$(curl -s -b "$jar" -o /dev/null -w '%{redirect_url}' "$action" \
    --data-urlencode "username=$1" --data-urlencode password=demo --data-urlencode credentialId=)
  code=$(grep -oE '[?&]code=[^&]+' <<<"$location" | cut -d= -f2)
  curl -sf "$kc/protocol/openid-connect/token" --data-urlencode grant_type=authorization_code \
    --data-urlencode client_id=timeledger-web --data-urlencode code="$code" \
    --data-urlencode redirect_uri="$redirect" --data-urlencode code_verifier="$verifier" |
    python3 -I -c 'import json, sys; print(json.load(sys.stdin)["access_token"])'
}
