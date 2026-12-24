#!/usr/bin/env bash
# Measures how fast an image of the API starts, and how much memory it uses, with the resources a
# pod gets on the platform. The startupProbe is set from these numbers.
#
# Usage: scripts/measure-startup.sh <image> [cpus] [memory] [runs] [without-database]
#   defaults: cpus=1, memory=768m, runs=5
#   without-database: the database host does not exist (an outage, or the first deploy); then
#   only /healthz is measured, as /readyz stays 503.
#
# For each run: the time from "docker run" until /healthz answers 200, and until /readyz answers
# 200 (a PostgreSQL 18.7 runs next to it), plus Spring's own "Started in" line. Then one more run
# under load (ApacheBench, 30 s): the memory working set right after the start, and the highest
# value under load, read from the container's cgroup (Linux with cgroup v2 only).
#
# The identity provider is not needed for a start (its keys are read at the first token), so its
# settings are invented example.com values; they are required since A3.
#
# Needs: docker, curl. Nothing outside apps/ is used.
set -euo pipefail

image=${1:?usage: measure-startup.sh <image> [cpus] [memory] [runs]}
cpus=${2:-1}
memory=${3:-768m}
runs=${4:-5}
without_database=${5:-}

# The PostgreSQL image of the local stack (apps/compose.yaml), the one place where it is pinned.
postgres_image=$(sed -n 's/^ *image: *\(postgres[:@][^ ]*\) *$/\1/p' "$(dirname "$0")/../../compose.yaml" | sort -u)
if [[ ! "$postgres_image" =~ ^postgres:[^@[:space:]]+@sha256:[0-9a-f]{64}$ ]]; then
  echo "apps/compose.yaml must name exactly one PostgreSQL image, pinned by digest: $postgres_image" >&2
  exit 1
fi
ab_image="httpd:2.4@sha256:1d8c9f08f254f0c26dd44956602919754ee47cc82290f6ab57ea8b89ee9490fc"

suffix="$$"
network="tl-measure-$suffix"
db="tl-measure-db-$suffix"
app="tl-measure-app-$suffix"

cleanup() {
  docker rm -f "$app" "$db" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
}
trap cleanup EXIT

now_ms() { echo $(($(date +%s%N) / 1000000)); }

wait_for() { # wait_for <url> <timeout-ms>; prints the ms it took
  local url=$1 timeout=$2 start
  start=$(now_ms)
  until curl -sf -o /dev/null "$url"; do
    if (($(now_ms) - start > timeout)); then
      echo "timeout waiting for $url" >&2
      return 1
    fi
    sleep 0.05
  done
}

start_app() {
  docker run -d --name "$app" --network "$network" \
    --cpus="$cpus" --memory="$memory" --read-only --tmpfs /tmp \
    -p 127.0.0.1::8081 \
    -e TIMELEDGER_DB_HOST="$db_host" -e TIMELEDGER_DB_NAME=postgres \
    -e TIMELEDGER_DB_USER=postgres -e TIMELEDGER_DB_PASSWORD=measure \
    -e TIMELEDGER_DB_SSLMODE=disable \
    -e TIMELEDGER_AUTH_ISSUER=https://idp.example.com/realms/measure \
    -e TIMELEDGER_AUTH_JWKS_URI=https://idp.example.com/realms/measure/certs \
    -e TIMELEDGER_AUTH_CLIENT_ID=measure \
    "$image" >/dev/null
}

management_url() {
  echo "http://$(docker port "$app" 8081/tcp | head -n 1)"
}

cgroup_dir() {
  local id
  id=$(docker inspect -f '{{.Id}}' "$app")
  for dir in "/sys/fs/cgroup/system.slice/docker-$id.scope" "/sys/fs/cgroup/docker/$id"; do
    if [[ -r "$dir/memory.current" ]]; then
      echo "$dir"
      return
    fi
  done
}

working_set_mib() { # memory.current minus inactive file cache: what Kubernetes compares with the limit
  local dir=$1 current inactive
  current=$(<"$dir/memory.current")
  inactive=$(awk '$1 == "inactive_file" {print $2}' "$dir/memory.stat")
  echo $(((current - inactive) / 1024 / 1024))
}

stats() { # prints "median worst" of the numbers given
  printf '%s\n' "$@" | sort -n | awk '{v[NR] = $1} END {print v[int((NR + 1) / 2)], v[NR]}'
}

docker network create "$network" >/dev/null
if [[ "$without_database" == "without-database" ]]; then
  db_host="database.invalid"
else
  db_host="$db"
  docker run -d --name "$db" --network "$network" -e POSTGRES_PASSWORD=measure "$postgres_image" >/dev/null
  until docker exec "$db" pg_isready -U postgres -q; do sleep 0.2; done
fi

echo "image=$image cpus=$cpus memory=$memory runs=$runs ${without_database}"
healthz=() readyz=() started=()
for run in $(seq 1 "$runs"); do
  t0=$(now_ms)
  start_app
  url=$(management_url)
  wait_for "$url/healthz" 120000
  t_health=$(($(now_ms) - t0))
  if [[ "$db_host" == "$db" ]]; then
    wait_for "$url/readyz" 120000
    t_ready=$(($(now_ms) - t0))
  else
    t_ready=0
  fi
  line=$(docker logs "$app" 2>/dev/null | grep -o '"message":"Started [^"]*"' || true)
  spring=$(echo "$line" | sed -E 's/.* in ([0-9.]+) seconds.*/\1/')
  echo "run $run: healthz ${t_health} ms, readyz ${t_ready} ms, Spring started in ${spring} s"
  healthz+=("$t_health") readyz+=("$t_ready") started+=("$(awk -v s="$spring" 'BEGIN {printf "%d", s * 1000}')")
  docker rm -f "$app" >/dev/null
done

read -r h_median h_worst <<<"$(stats "${healthz[@]}")"
read -r r_median r_worst <<<"$(stats "${readyz[@]}")"
read -r s_median s_worst <<<"$(stats "${started[@]}")"

start_app
url=$(management_url)
wait_for "$url/healthz" 120000
sleep 2
dir=$(cgroup_dir)
after_start="n/a" under_load="n/a" throughput="n/a"
ab_out=$(mktemp)
if [[ -n "$dir" ]]; then
  after_start=$(working_set_mib "$dir")
  under_load=$after_start
  docker run --rm --network "$network" "$ab_image" \
    ab -q -k -c 16 -t 30 -n 10000000 "http://$app:8080/api/version" >"$ab_out" 2>&1 &
  load=$!
  while kill -0 "$load" 2>/dev/null; do
    sample=$(working_set_mib "$dir")
    ((sample > under_load)) && under_load=$sample
    sleep 1
  done
  wait "$load" || true
  throughput=$(awk '/Requests per second/ {print $4}' "$ab_out")
fi
rm -f "$ab_out"

size_mb=$(($(docker image inspect -f '{{.Size}}' "$image") / 1000 / 1000))
echo
echo "summary: image=$image cpus=$cpus memory=$memory runs=$runs ${without_database}"
echo "  healthz ms      median $h_median  worst $h_worst"
echo "  readyz ms       median $r_median  worst $r_worst"
echo "  Spring start ms median $s_median  worst $s_worst"
echo "  working set MiB after start $after_start  highest under load $under_load (load: $throughput req/s for 30 s)"
echo "  image size MB   $size_mb"
