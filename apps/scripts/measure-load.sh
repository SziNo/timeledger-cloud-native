#!/usr/bin/env bash
# Measures the API with its real endpoints on the local stack (A9). A1b measured the memory with
# /api/version only, which does not touch the database; this repeats it with signed-in users,
# the demo data, row-level security, and the heaviest reads.
#
#   apps/scripts/measure-load.sh [seconds]   (per phase; default 90, at most 120: the tokens live 5 min)
#
# The API runs as compose.yaml runs it: half a CPU, a 768 MiB memory limit (a pod's request).
# 1. Cold start: the API is restarted; when /readyz answers, six signed-in requests go at once,
#    then six more (warm). This is the "first requests" cost a new pod pays.
# 2. Load: 16 connections in all, on seven endpoints (ApacheBench), twice: a warm-up phase and a
#    measured phase. With half a CPU the JIT compilers need minutes: in one JVM, three rounds of
#    15 s gave /api/me 27, 84, then 153 requests a second. One phase alone measures mostly that.
# 3. Memory: the working set (memory.current minus inactive file cache, what Kubernetes compares
#    with the limit), right after the start and the highest during both phases, read once a second
#    from the container's cgroup (Linux with cgroup v2).
# The stack and its data are removed at the start and at the end. Not for CI: shared runners are
# too noisy to size a pod on.
set -euo pipefail
cd "$(dirname "$0")/.."

seconds=${1:-90}
if ((seconds < 5 || seconds > 120)); then
  echo "seconds: 5 to 120" >&2
  exit 1
fi
ab_image="httpd:2.4@sha256:1d8c9f08f254f0c26dd44956602919754ee47cc82290f6ab57ea8b89ee9490fc"
kc=http://localhost:8180/realms/timeledger
redirect=http://localhost:4200/
api=http://127.0.0.1:8080
ready=http://127.0.0.1:8081/readyz
# The biggest demo tenant (Quorrel Engineering Ltd): an admin, a manager and a member.
admin=david.bramwick@quorrel.example.com
manager=oliver.jessamy@quorrel.example.com
member=felix.iverdeen@quorrel.example.com

jar=$(mktemp)
out=$(mktemp -d)
cleanup() {
  rm -rf "$jar" "$out"
  docker compose down --volumes >/dev/null 2>&1 || true
}
trap cleanup EXIT
# shellcheck source=apps/scripts/oidc-sign-in.sh
source scripts/oidc-sign-in.sh

cgroup_dir() {
  local id dir
  id=$(docker inspect -f '{{.Id}}' timeledger-api-1)
  for dir in "/sys/fs/cgroup/system.slice/docker-$id.scope" "/sys/fs/cgroup/docker/$id"; do
    if [[ -r "$dir/memory.current" ]]; then
      echo "$dir"
      return
    fi
  done
  echo "no cgroup v2 memory files for the API container" >&2
  exit 1
}

working_set_mib() {
  local current inactive
  current=$(<"$1/memory.current")
  inactive=$(awk '$1 == "inactive_file" {print $2}' "$1/memory.stat")
  echo $(((current - inactive) / 1024 / 1024))
}

wait_ready() {
  for _ in $(seq 1 120); do
    [[ $(curl -s -o /dev/null -w '%{http_code}' "$ready") == 200 ]] && return 0
    sleep 0.5
  done
  echo "the API did not become ready" >&2
  exit 1
}

# Six requests at once, each with its own token; prints the seconds of each, sorted.
six_at_once() {
  local i
  for i in 0 1 2 3 4 5; do
    curl -s -o /dev/null -w '%{http_code} %{time_total}\n' \
      -H "Authorization: Bearer ${tokens[i % 3]}" "$api/api/$1" &
  done | sort -k2 -n
  wait
}

docker compose down --volumes >/dev/null 2>&1
docker compose up --detach --wait api keycloak >/dev/null 2>&1

tokens=("$(sign_in "$admin")" "$(sign_in "$manager")" "$(sign_in "$member")")
for token in "${tokens[@]}"; do
  [[ -n $token ]] || { echo "a sign-in failed" >&2; exit 1; }
done

# The member's current week and the whole quarter, in the tenant's own week start and time zone.
read -r week from to < <(curl -sf -H "Authorization: Bearer ${tokens[2]}" "$api/api/tenant" |
  python3 -I -c '
import datetime, json, sys, zoneinfo
t = json.load(sys.stdin)
today = datetime.datetime.now(zoneinfo.ZoneInfo(t["timeZone"])).date()
start = today - datetime.timedelta(days=(today.isoweekday() - t["weekStart"]) % 7)
print(start, start - datetime.timedelta(weeks=13), today)')

echo "== 1. Cold start (API restarted, half a CPU) =="
docker compose restart api >/dev/null 2>&1
wait_ready
dir=$(cgroup_dir)
after_start=$(working_set_mib "$dir")
echo "first six at once, /api/me (status seconds):"
six_at_once me
echo "the next six, /api/me:"
six_at_once me

declare -A endpoints=(
  [me]="0 2 me"
  [tenant]="2 2 tenant"
  [week]="2 3 weeks/$week"
  [reports]="0 3 reports?from=$from&to=$to&groupBy=project"
  [approvals]="1 2 approvals"
  [audit]="0 2 audit?limit=50"
  [members]="0 2 members"
)
highest=$after_start

# load <phase>: the 16 connections for $seconds; samples the memory; prints a table.
load() {
  local name who connections path pids=() pid sample
  for name in "${!endpoints[@]}"; do
    read -r who connections path <<<"${endpoints[$name]}"
    docker run --rm --network host "$ab_image" ab -q -k -c "$connections" -t "$seconds" \
      -n 10000000 -H "Authorization: Bearer ${tokens[who]}" "$api/api/$path" >"$out/$name" 2>&1 &
    pids+=("$!")
  done
  while kill -0 "${pids[0]}" 2>/dev/null; do
    sample=$(working_set_mib "$dir")
    ((sample > highest)) && highest=$sample
    sleep 1
  done
  for pid in "${pids[@]}"; do wait "$pid" || true; done
  echo
  echo "== 2$1: 16 connections, $seconds s =="
  printf '%-10s %8s %8s %8s %8s\n' endpoint "req/s" "mean ms" "99% ms" "non-2xx"
  for name in me tenant week reports approvals audit members; do
    awk -v name="$name" '
      /Requests per second/ {rps = $4}
      /Time per request:.*\(mean\)$/ && !mean {mean = $4}
      /^ *99%/ {p99 = $2}
      /Non-2xx responses/ {bad = $3}
      END {printf "%-10s %8s %8s %8s %8s\n", name, rps, mean, p99, bad ? bad : 0}' "$out/$name"
  done
}

load "a. Warm-up"
load "b. Warm"

echo
echo "== 3. Memory (limit 768 MiB) =="
echo "working set MiB: after start $after_start, highest under load (both phases) $highest"
