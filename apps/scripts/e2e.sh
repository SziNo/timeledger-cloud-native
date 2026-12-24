#!/usr/bin/env bash
# The browser tests on a fresh database (A8), the same way locally and in CI:
#
#   apps/scripts/e2e.sh [playwright test arguments]
#
# 1. the local stack goes down with its data (docker compose down --volumes);
# 2. the web edge is built from the working tree (its headers come from security-headers.json),
#    and the stack comes up again: migrations, the demo seed, the API, Keycloak, the web edge;
# 3. the tests run in the Playwright image (the browser and its libraries, pinned), against
#    http://localhost:8000, the production build behind the edge's security headers;
# 4. the stack goes down with its data again, also when a test fails.
#
# Needs: Docker, the API image (built if missing), and `npm ci` in frontend.
set -euo pipefail
cd "$(dirname "$0")/.."

PLAYWRIGHT_IMAGE="mcr.microsoft.com/playwright:v1.66.1-noble@sha256:6e51ecafc37cbc4a35e851b5610767561f89e7f0de7d2e91032b74a24f854199"

# The image's browser belongs to one Playwright version: the same as package.json's.
wanted=$(sed -n 's/.*"@playwright\/test": "\([^"]*\)".*/\1/p' frontend/package.json)
if [[ "$PLAYWRIGHT_IMAGE" != *":v$wanted-"* ]]; then
  echo "apps/scripts/e2e.sh: package.json has @playwright/test $wanted, the image is $PLAYWRIGHT_IMAGE" >&2
  exit 1
fi

docker compose down --volumes
trap 'docker compose down --volumes' EXIT
docker compose build web
docker compose up --detach --wait

docker run --rm --network host \
  --volume "$PWD:/apps" --workdir /apps/frontend \
  --user "$(id -u):$(id -g)" --env HOME=/tmp --env CI="${CI:-}" \
  "$PLAYWRIGHT_IMAGE" npx playwright test "$@"
