#!/usr/bin/env bash
# Checks a built image of the API the way the platform will run it: as UID 10001, with a read-only
# root filesystem, the pod's resources, and a TLS connection to PostgreSQL verified against a CA
# (sslmode=verify-full). A missing TLS module in the image's runtime fails here, not at RDS.
# The database is set up like the platform's: db/bootstrap.sql, then the image's "migrate" command
# as the owner role, then "seed-demo"; the API then runs as the app role.
#
# Usage: scripts/smoke-test.sh <image> [expected-commit]
#
# Needs: docker, curl, openssl, jq. Nothing outside apps/api is used.
set -euo pipefail

image=${1:?usage: smoke-test.sh <image> [expected-commit]}
expected_commit=${2:-}

# The PostgreSQL image of the local stack (apps/compose.yaml), the one place where it is pinned.
postgres_image=$(sed -n 's/^ *image: *\(postgres[:@][^ ]*\) *$/\1/p' "$(dirname "$0")/../../compose.yaml" | sort -u)
if [[ ! "$postgres_image" =~ ^postgres:[^@[:space:]]+@sha256:[0-9a-f]{64}$ ]]; then
  echo "apps/compose.yaml must name exactly one PostgreSQL image, pinned by digest: $postgres_image" >&2
  exit 1
fi
suffix="$$"
network="tl-smoke-$suffix"
db="tl-smoke-db-$suffix"
app="tl-smoke-app-$suffix"
app_wrong_ca="tl-smoke-wrong-ca-$suffix"
certs=$(mktemp -d)
bootstrap_sql="$(cd "$(dirname "$0")/.." && pwd)/db/bootstrap.sql"
# Test-only passwords for the two roles of this throw-away database.
app_role=timeledger_app
app_password=smoke-app
owner_role=timeledger_owner
owner_password=smoke-owner

cleanup() {
  docker rm -f "$app" "$app_wrong_ca" "$db" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
  rm -rf "$certs"
}
trap cleanup EXIT

failures=0
pass() { echo "PASS  $*"; }
fail() {
  echo "FAIL  $*"
  failures=$((failures + 1))
}
check() { # check <description> <command...>
  local description=$1
  shift
  if "$@"; then pass "$description"; else fail "$description"; fi
}

# --- A CA and a server certificate for the database, made for this run only ---------------------
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=timeledger-smoke-ca" \
  -keyout "$certs/ca.key" -out "$certs/ca.crt" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -subj "/CN=$db" \
  -keyout "$certs/server.key" -out "$certs/server.csr" 2>/dev/null
printf 'subjectAltName=DNS:%s\n' "$db" >"$certs/san.ext"
openssl x509 -req -in "$certs/server.csr" -CA "$certs/ca.crt" -CAkey "$certs/ca.key" \
  -CAcreateserial -days 1 -extfile "$certs/san.ext" -out "$certs/server.crt" 2>/dev/null
# A second CA that did not sign the server's certificate: the app must refuse the server.
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=some-other-ca" \
  -keyout "$certs/other-ca.key" -out "$certs/other-ca.crt" 2>/dev/null
# Only TLS connections are allowed, so a plain connection cannot pass by accident.
printf 'local all all trust\nhostssl all all all scram-sha-256\nhost all all all reject\n' \
  >"$certs/pg_hba.conf"
chmod 644 "$certs"/*

docker network create "$network" >/dev/null
docker run -d --name "$db" --network "$network" -e POSTGRES_PASSWORD=smoke \
  -v "$certs:/certs-in:ro" --entrypoint bash "$postgres_image" -c '
    mkdir -p /certs && cp /certs-in/server.crt /certs-in/server.key /certs-in/pg_hba.conf /certs/
    chown postgres /certs/* && chmod 600 /certs/server.key
    exec docker-entrypoint.sh postgres -c ssl=on \
      -c ssl_cert_file=/certs/server.crt -c ssl_key_file=/certs/server.key \
      -c hba_file=/certs/pg_hba.conf' >/dev/null
# The entrypoint first runs a temporary server that listens only on its socket, then restarts.
# Waiting on TCP waits for the real one.
until docker exec "$db" pg_isready -h 127.0.0.1 -U postgres -q 2>/dev/null; do sleep 0.2; done
until [[ "$(docker exec "$db" psql -U postgres -tAc 'show ssl' 2>/dev/null)" == "on" ]]; do
  sleep 0.2
done

# --- The database: the bootstrap as the administrator, then "migrate" as the owner --------------
docker cp "$bootstrap_sql" "$db:/tmp/bootstrap.sql" >/dev/null
docker exec -e TIMELEDGER_DB_USER="$app_role" -e TIMELEDGER_DB_PASSWORD="$app_password" \
  -e TIMELEDGER_DB_OWNER_USER="$owner_role" -e TIMELEDGER_DB_OWNER_PASSWORD="$owner_password" \
  "$db" psql -q -v ON_ERROR_STOP=1 -U postgres -d postgres -f /tmp/bootstrap.sql >/dev/null

migrate() {
  docker run --rm --network "$network" --read-only --tmpfs /tmp \
    -v "$certs/ca.crt:/certs/ca.crt:ro" \
    -e TIMELEDGER_DB_HOST="$db" -e TIMELEDGER_DB_NAME=postgres -e TIMELEDGER_DB_USER="$app_role" \
    -e TIMELEDGER_DB_OWNER_USER="$owner_role" -e TIMELEDGER_DB_OWNER_PASSWORD="$owner_password" \
    -e TIMELEDGER_DB_SSLMODE=verify-full -e TIMELEDGER_DB_SSLROOTCERT=/certs/ca.crt \
    "$image" migrate
}
set +e
first_migrate=$(migrate 2>/dev/null)
first_exit=$?
second_migrate=$(migrate 2>/dev/null)
second_exit=$?
set -e
check "migrate applies the migrations and exits with 0 (got $first_exit)" test "$first_exit" = "0"
[[ "$first_exit" = "0" ]] || echo "$first_migrate" | tail -5
check "a second migrate has nothing to do and exits with 0 (got $second_exit)" \
  grep -q '"Migrations applied: 0' <<<"$second_migrate"
set +e
seed_output=$(docker run --rm --network "$network" --read-only --tmpfs /tmp \
  -v "$certs/ca.crt:/certs/ca.crt:ro" \
  -e TIMELEDGER_DB_HOST="$db" -e TIMELEDGER_DB_NAME=postgres \
  -e TIMELEDGER_DB_USER="$app_role" -e TIMELEDGER_DB_PASSWORD="$app_password" \
  -e TIMELEDGER_DB_OWNER_USER="$owner_role" -e TIMELEDGER_DB_OWNER_PASSWORD="$owner_password" \
  -e TIMELEDGER_DB_SSLMODE=verify-full -e TIMELEDGER_DB_SSLROOTCERT=/certs/ca.crt \
  "$image" seed-demo --anchor-week=2026-12-21 2>/dev/null)
seed_exit=$?
set -e
check "seed-demo writes the demo data and exits with 0 (got $seed_exit)" \
  grep -q '"Demo data written: 3 tenants' <<<"$seed_output"
[[ "$seed_exit" = "0" ]] || echo "$seed_output" | tail -5
set +e
tenant_output=$(docker run --rm --network "$network" --read-only --tmpfs /tmp \
  -v "$certs/ca.crt:/certs/ca.crt:ro" \
  -e TIMELEDGER_DB_HOST="$db" -e TIMELEDGER_DB_NAME=postgres -e TIMELEDGER_DB_USER="$app_role" \
  -e TIMELEDGER_DB_OWNER_USER="$owner_role" -e TIMELEDGER_DB_OWNER_PASSWORD="$owner_password" \
  -e TIMELEDGER_DB_SSLMODE=verify-full -e TIMELEDGER_DB_SSLROOTCERT=/certs/ca.crt \
  "$image" create-tenant --name="Smoke Ltd" --time-zone=Europe/Budapest 2>/dev/null)
tenant_exit=$?
tenant_id=$(jq -r 'select(.tenantId != null) | .tenantId' <<<"$tenant_output" 2>/dev/null | tail -n 1)
member_output=$(docker run --rm --network "$network" --read-only --tmpfs /tmp \
  -v "$certs/ca.crt:/certs/ca.crt:ro" \
  -e TIMELEDGER_DB_HOST="$db" -e TIMELEDGER_DB_NAME=postgres \
  -e TIMELEDGER_DB_USER="$app_role" -e TIMELEDGER_DB_PASSWORD="$app_password" \
  -e TIMELEDGER_DB_SSLMODE=verify-full -e TIMELEDGER_DB_SSLROOTCERT=/certs/ca.crt \
  "$image" add-member --tenant="$tenant_id" --email=admin@smoke.example.com --name="Smoke Admin" \
  --role=admin 2>/dev/null)
member_exit=$?
set -e
check "create-tenant, as the owner only, prints the new id (exit $tenant_exit)" \
  grep -qE '^[0-9a-f-]{36}$' <<<"$tenant_id"
check "add-member, as the app role only, adds the admin (exit $member_exit)" \
  grep -q '"Member added: admin@smoke.example.com' <<<"$member_output"
check "migrate logs only JSON" \
  test -z "$(printf '%s\n%s\n' "$first_migrate" "$second_migrate" |
    jq -R 'select(length > 0) | fromjson? // "NOT JSON" | strings')"

# --- The application, as the platform runs it ---------------------------------------------------
default_options=$(docker image inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$image" |
  sed -n 's/^JDK_JAVA_OPTIONS=//p')
# AOTMode=on: the JVM refuses to start if it cannot use the AOT cache, instead of a warning.
docker run -d --name "$app" --network "$network" \
  --cpus=1 --memory=768m --read-only --tmpfs /tmp \
  -p 127.0.0.1::8080 -p 127.0.0.1::8081 \
  -v "$certs/ca.crt:/certs/ca.crt:ro" \
  -e TIMELEDGER_DB_HOST="$db" -e TIMELEDGER_DB_NAME=postgres \
  -e TIMELEDGER_DB_USER="$app_role" -e TIMELEDGER_DB_PASSWORD="$app_password" \
  -e TIMELEDGER_DB_SSLMODE=verify-full -e TIMELEDGER_DB_SSLROOTCERT=/certs/ca.crt \
  -e TIMELEDGER_AUTH_ISSUER=https://idp.example.com/realms/smoke \
  -e TIMELEDGER_AUTH_JWKS_URI=http://127.0.0.1:9/certs -e TIMELEDGER_AUTH_CLIENT_ID=timeledger-web \
  -e JDK_JAVA_OPTIONS="$default_options -XX:AOTMode=on -Xlog:aot=info:stderr" \
  "$image" >/dev/null
sleep 1
if [[ "$(docker inspect -f '{{.State.Running}}' "$app")" != "true" ]]; then
  echo "FAIL  the application stopped right away; its output:"
  docker logs "$app" 2>&1 | tail -20
  exit 1
fi
api="http://$(docker port "$app" 8080/tcp | head -n 1)"
management="http://$(docker port "$app" 8081/tcp | head -n 1)"

started=false
for _ in $(seq 1 600); do
  if curl -sf -o /dev/null "$management/readyz"; then
    started=true
    break
  fi
  if [[ "$(docker inspect -f '{{.State.Running}}' "$app")" != "true" ]]; then break; fi
  sleep 0.1
done
if [[ "$started" != true ]]; then
  echo "FAIL  the application did not become ready; its output:"
  docker logs "$app" 2>&1 | tail -40
  exit 1
fi
pass "ready: /readyz answers 200 over a TLS connection with sslmode=verify-full, as the app role"

check "the image runs as 10001:10001" \
  test "$(docker image inspect -f '{{.Config.User}}' "$image")" = "10001:10001"
check "the Java process runs as UID 10001" \
  test "$(docker top "$app" -eo pid,uid | awk 'NR > 1 {print $2}' | sort -u)" = "10001"
check "the root filesystem is read-only" \
  test "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$app")" = "true"

stderr=$(docker logs "$app" 2>&1 >/dev/null)
grep -m 2 -E 'Opened (AOT|shared archive)|Using AOT-linked classes' <<<"$stderr" | sed 's/^/      /' || true
check "the AOT cache was opened (AOTMode=on, and the JVM says so)" \
  grep -qE 'Opened (AOT|shared archive)|Using AOT-linked classes' <<<"$stderr"

ssl_rows=$(docker exec "$db" psql -U postgres -tAc \
  "select count(*) filter (where s.ssl), count(*) filter (where not s.ssl)
     from pg_stat_ssl s join pg_stat_activity a using (pid)
    where a.application_name = 'PostgreSQL JDBC Driver' and a.usename = '$app_role'")
all_tls() { [[ "$1" =~ ^[1-9][0-9]*\|0$ ]]; } # at least one TLS connection, none without
check "the app role's database connections use TLS (with TLS|without: $ssl_rows)" all_tls "$ssl_rows"

version=$(curl -sf "$api/api/version")
check "GET /api/version answers JSON" jq -e '.version and .commit' <<<"$version" >/dev/null
if [[ -n "$expected_commit" ]]; then
  check "the image knows its commit ($expected_commit)" \
    test "$(jq -r .commit <<<"$version")" = "$expected_commit"
fi

head_status=$(curl -s -o /dev/null -w '%{http_code}' -I "$api/api/version")
check "HEAD /api/version answers 200" test "$head_status" = "200"

problem_type=$(curl -s -o /dev/null -w '%{content_type}' "$api/nothing-here")
check "an unknown path is a problem+json" test "$problem_type" = "application/problem+json"
no_token=$(curl -s -o /dev/null -w '%{http_code} %{content_type}' "$api/api/me")
check "/api/me without a token is a 401 problem (got $no_token)" \
  test "$no_token" = "401 application/problem+json"

check "no /healthz on the API port" \
  test "$(curl -s -o /dev/null -w '%{http_code}' "$api/healthz")" = "404"
check "no /metrics on the API port" \
  test "$(curl -s -o /dev/null -w '%{http_code}' "$api/metrics")" = "404"
check "no /api on the management port" \
  test "$(curl -s -o /dev/null -w '%{http_code}' "$management/api/version")" = "404"
check "/healthz answers 200" curl -sf -o /dev/null "$management/healthz"
check "/metrics has the request metrics with route templates" \
  grep -q 'uri="/api/version"' <<<"$(curl -sf "$management/metrics")"

# --- verify-full really verifies: with a CA that did not sign the server, the app is never ready ---
docker run -d --name "$app_wrong_ca" --network "$network" \
  --cpus=1 --memory=768m --read-only --tmpfs /tmp -p 127.0.0.1::8081 \
  -v "$certs/other-ca.crt:/certs/ca.crt:ro" \
  -e TIMELEDGER_DB_HOST="$db" -e TIMELEDGER_DB_NAME=postgres \
  -e TIMELEDGER_DB_USER="$app_role" -e TIMELEDGER_DB_PASSWORD="$app_password" \
  -e TIMELEDGER_DB_SSLMODE=verify-full -e TIMELEDGER_DB_SSLROOTCERT=/certs/ca.crt \
  -e TIMELEDGER_AUTH_ISSUER=https://idp.example.com/realms/smoke \
  -e TIMELEDGER_AUTH_JWKS_URI=http://127.0.0.1:9/certs -e TIMELEDGER_AUTH_CLIENT_ID=timeledger-web \
  "$image" >/dev/null
wrong_ca="http://$(docker port "$app_wrong_ca" 8081/tcp | head -n 1)"
until curl -sf -o /dev/null "$wrong_ca/healthz"; do sleep 0.2; done
wrong_ca_ready=$(curl -s -o /dev/null -w '%{http_code}' "$wrong_ca/readyz")
check "with a CA that did not sign the server, /readyz is 503 (got $wrong_ca_ready)" \
  test "$wrong_ca_ready" = "503"
docker rm -f "$app_wrong_ca" >/dev/null

# --- Shutdown -----------------------------------------------------------------------------------
stop_start=$(date +%s%N)
docker stop -t 30 "$app" >/dev/null
stop_ms=$((($(date +%s%N) - stop_start) / 1000000))
check "SIGTERM stops it within 25 s (${stop_ms} ms)" test "$stop_ms" -lt 25000
exit_code=$(docker inspect -f '{{.State.ExitCode}}' "$app")
check "exit code after SIGTERM is 143 (128 + 15), got $exit_code" test "$exit_code" = "143"

not_json=$(docker logs "$app" 2>/dev/null | jq -R 'fromjson? // "NOT JSON: \(.)" | strings' | head -n 3)
check "every line on stdout is JSON" test -z "$not_json"
[[ -z "$not_json" ]] || echo "$not_json"

# --- The command line ---------------------------------------------------------------------------
set +e
docker run --rm --read-only --tmpfs /tmp "$image" no-such-command >/dev/null 2>&1
unknown_exit=$?
set -e
check "an unknown command exits with 64 (got $unknown_exit)" test "$unknown_exit" = "64"

echo
if ((failures > 0)); then
  echo "smoke test FAILED: $failures check(s)"
  exit 1
fi
echo "smoke test passed"
