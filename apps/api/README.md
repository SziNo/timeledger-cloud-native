# timeledger-api

The Timeledger backend: Java 25, Spring Boot 4.2, Maven. Everything in this folder is self-contained, so it can be
copied into the platform repository without changes.

## Commands

The first argument decides what the process does (one image, several commands):

| Command         | What                                                                        | Since |
| --------------- | --------------------------------------------------------------------------- | ----- |
| `api` (default) | the web application                                                         | A1a   |
| `migrate`       | applies the database migrations as the owner role, then exits (`0` or `1`)  | A2a   |
| `create-tenant` | makes a tenant as the owner role and logs its id (`0`, `1`, `64`)           | A3    |
| `add-member`    | adds a person to a tenant by e-mail, as the app role (`0`, `1`, `64`)       | A3    |
| `seed-demo`     | writes the demo tenants into an empty database, then exits (`0`, `1`, `64`) | A2b   |
| anything else   | prints the usage and exits with code `64`                                   | A1a   |

Migrations never run when the API starts. Exit codes: `0` done, `1` refused or failed (the JSON log line says why),
`64` a wrong command line (the usage goes to stderr).

```bash
create-tenant --name="Example Ltd" [--time-zone=Europe/Budapest] [--week-start=1..7] [--rounding=1|5|6|10|15|30]
add-member --tenant=ID --email=admin@example.com --name="Ada Example" --role=admin|manager|member [--approver=E-MAIL]
seed-demo [--anchor-week=YYYY-MM-DD] [--if-empty]
```

- `create-tenant` needs only the owner's settings (like `migrate`); its log line has the new id in `tenantId`.
- `add-member` needs only the API's database settings. The approver must be an active admin or manager of the same
  tenant. The person's account at the identity provider is made there, not here; the first sign-in with a verified
  e-mail address links it.
- `seed-demo --if-empty`: when the demo tenants are already there, write nothing and exit with `0` (for
  `docker compose up`, which runs it on every start).

## Ports and endpoints

| Port | Path           | What                                                           |
| ---- | -------------- | -------------------------------------------------------------- |
| 8080 | `/api/version` | the running build: `{"version": "0.1.0", "commit": "abc1234"}` |
| 8080 | `/api/me`      | the signed-in member: id, tenant, e-mail, name, role           |
| 8081 | `/healthz`     | liveness: the process is alive. Never touches the database.    |
| 8081 | `/readyz`      | readiness: `200` when the database answers, `503` otherwise    |
| 8081 | `/metrics`     | Prometheus metrics                                             |

- Health and metrics are only on the management port (8081), never under `/api`, so CloudFront never reaches them.
- `HEAD` on a `GET` route answers like `GET`, without a body.
- Every error is `application/problem+json` (RFC 9457) with a `requestId`, for any `Accept` header. No stack trace
  ever reaches a client.
- The process starts even while the database is down: `/healthz` is `200`, `/readyz` is `503` until the database
  answers.
- On SIGTERM the requests in flight get up to 25 seconds to finish.

## The API (so far)

Every route below needs a token (see "Sign-in"). Ids are UUIDs; other tenants' rows are `404`, never `403`.

| Method and path                                  | Who            | What                                                                                                                     |
| ------------------------------------------------ | -------------- | ------------------------------------------------------------------------------------------------------------------------ |
| `GET /api/me`                                    | everyone       | the signed-in member                                                                                                     |
| `GET /api/tenant`                                | everyone       | the settings: name, time zone, first day of the week, rounding                                                           |
| `PUT /api/tenant`                                | admin          | change them (the first day is locked after the first submitted week)                                                     |
| `GET /api/members`, `GET .../{id}`               | admin          | the members                                                                                                              |
| `PUT /api/members/{id}`                          | admin          | name, role, approver, active (members are never deleted)                                                                 |
| `GET /api/projects`                              | everyone       | admin: all; others: the projects they work on or lead                                                                    |
| `POST /api/projects`                             | admin          | a new project (name, lead)                                                                                               |
| `PUT /api/projects/{id}`                         | admin          | name, lead, archived (projects are never deleted)                                                                        |
| `GET /api/projects/{id}/members`                 | admin          | who works on it                                                                                                          |
| `PUT`/`DELETE .../members/{memberId}`            | admin          | put someone on it, or take them off (both repeatable; entries stay)                                                      |
| `GET /api/audit?before=ID&limit=1..100`          | admin          | the audit log, newest first; `next` is the `before` of the next page                                                     |
| `GET /api/weeks/{weekStart}`                     | everyone       | their own week: state, entries, day totals, the projects they can log time on                                            |
| `POST /api/entries`                              | everyone       | a new entry of their own (project, date, minutes, note)                                                                  |
| `PUT /api/entries/{id}`, `DELETE ...?version=`   | everyone       | change or delete their own entry                                                                                         |
| `POST /api/weeks/{weekStart}/copy-previous`      | everyone       | copy last week's rows: project and minutes, no note, never over an existing entry                                        |
| `POST /api/weeks/{weekStart}/submit`             | everyone       | submit their own week (a week that has started; an empty week too)                                                       |
| `POST /api/weeks/{weekStart}/withdraw`           | everyone       | take their submitted week back to draft, while nobody has decided                                                        |
| `GET /api/approvals`                             | manager, admin | the submitted weeks they may decide on                                                                                   |
| `GET /api/timesheets/{id}`                       | see the rules  | a week with its entries: its member, their approver and the admins                                                       |
| `POST /api/timesheets/{id}/approve`              | manager, admin | approve (`version`, an optional `comment`); final                                                                        |
| `POST /api/timesheets/{id}/reject`               | manager, admin | reject (`version`, a required `comment`); the member can change and submit again                                         |
| `GET /api/reports?from=&to=&groupBy=&status=`    | everyone       | minutes by `project`, `member` or `week`, in all and per state; filters: `status` (one or more), `projectId`, `memberId` |
| `GET /api/reports/entries.csv?from=&to=&status=` | everyone       | every entry as CSV, one line each (the same filters)                                                                     |

- **Versions:** every editable row has a `version`. A `PUT` sends the version it was made on; if the row changed in
  the meantime, the answer is `409` with `urn:timeledger:problem:stale`. Reload and retry.
- **Errors:** invalid input is `400` with `errors: [{field, message}]`. A broken rule is `409` with its own type:
  `stale`, `last-admin`, `week-start-locked`, `duplicate-name`, `project-archived`
  (`urn:timeledger:problem:<name>`).
- **Entries:** minutes are rounded on save with the tenant's unit (to the nearest unit, half way up, at least one
  unit) and stored rounded. A day has at most 24 hours; a date is at most the end of the current week (in the
  tenant's time zone); time goes only on a project the member is on and that is not archived. A submitted or approved
  week is read-only (`409 week-locked`); a rejected one can be changed again. More problem types: `day-full`,
  `week-locked`.
- **Reports:** every logged minute counts, whatever the state of its week; the totals are also split by state, and
  `status` leaves states out. A member sees their own time; a manager their own, the projects they lead and the
  people they approve; an admin everything. A report covers at most 366 days.
- **The CSV:** UTF-8 with a byte order mark, commas, CRLF, quoted where needed (RFC 4180). Columns: `date`,
  `week_start`, `member`, `project`, `status`, `minutes` (a whole number), `hours` (a dot and two decimals), `note`.
  A text cell that starts with `=`, `+`, `-`, `@`, a tab or a carriage return gets a leading `'` (CSV injection).
  In a Hungarian Excel, open it with Data → From Text/CSV (comma as the separator, dot as the decimal sign); the
  `minutes` column adds up in any locale.
- **Weeks:** a week is decided by the member's approver or by any admin, never by the member. Others do not see it
  (`404`). A decision names the version it was made on: a week withdrawn and submitted again in the meantime is
  `409 stale`. More problem types: `not-submitted`, `no-approver`.
- **Rules:** the approver is an active admin or manager, never the member; the tenant keeps an active admin; someone
  who is demoted to member or deactivated stops being anyone's approver and any project's lead (those weeks go to
  the admins). A project's lead is an active admin or manager. Every change has an audit row.

## The OpenAPI document

`openapi.json` is the API's contract, made by springdoc from the code and committed. The frontend's types are
generated from it (`apps/frontend/tools/openapi`). The running API never serves it (`springdoc.api-docs.enabled:
false`; `/v3/api-docs` is a `404`).

- After an API change: `./mvnw verify -Dit.test=OpenApiDocumentIT -Dtimeledger.openapi.write=true`, then
  `npm run api:types` in `apps/frontend`, and commit both files.
- CI fails if either file is out of date (`OpenApiDocumentIT`, and `npm run api:check` in the frontend job).
- Schema names: a nested record is named with its outer class (`Members.View` is `MembersView`). Fields are
  required unless `@Nullable`, which also allows `null`.

## Sign-in

Every `/api` route except `/api/version` needs `Authorization: Bearer <access token>` from the identity provider
(Keycloak locally, Cognito on the platform). No session, no cookie.

| Answer | When                                                                                                           |
| ------ | -------------------------------------------------------------------------------------------------------------- |
| `401`  | no token, or a token that fails a check below; also while the provider's keys cannot be read                   |
| `403`  | a valid token, but no membership (`urn:timeledger:problem:no-membership`), a deactivated one, or the role      |
| `403`  | an unverified e-mail address that would have linked a membership (`urn:timeledger:problem:email-not-verified`) |

The token checks: RS256 only (`none`, HMAC and EC are refused); `exp` required, `exp` and `nbf` with 30 seconds of clock
skew; the issuer; the client (`azp`, or `client_id` on Cognito); no ID tokens; a tenant claim that is a UUID. The keys
come from the JWKS address when the first token arrives, are cached, and are read again for an unknown key id (key
rotation). While they cannot be read, requests get `401` but `/readyz` stays `200`: a provider outage does not take
the pods out.

The tenant comes from the token. The member is found by the token's `sub`; at the first sign-in, a member added with
`add-member` is linked by e-mail (case ignored, only with `email_verified: true`, only once, never overwritten). The
role comes from the database, never from the token: admin > manager > member.

## Settings

Only environment variables. A missing or invalid value stops the start with a message that names the variable.

| Variable                       | Required | Default                                   | What                                                             |
| ------------------------------ | -------- | ----------------------------------------- | ---------------------------------------------------------------- |
| `TIMELEDGER_DB_HOST`           | yes      |                                           | database host                                                    |
| `TIMELEDGER_DB_PORT`           | no       | `5432`                                    | database port                                                    |
| `TIMELEDGER_DB_NAME`           | yes      |                                           | database name                                                    |
| `TIMELEDGER_DB_USER`           | yes      |                                           | the **app's** database role (never the owner)                    |
| `TIMELEDGER_DB_PASSWORD`       | yes      |                                           | its password                                                     |
| `TIMELEDGER_DB_SSLMODE`        | no       | `verify-full`                             | `disable`, `require`, `verify-ca`, `verify-full`, ...            |
| `TIMELEDGER_DB_SSLROOTCERT`    | no       | (the driver's default)                    | path of the CA bundle, for example the RDS bundle                |
| `TIMELEDGER_DB_POOLSIZE`       | no       | `10`                                      | connections per process (1-100)                                  |
| `TIMELEDGER_TRUSTED_PROXIES`   | no       | private and loopback ranges (IPv4 + IPv6) | CIDR ranges whose `X-Forwarded-For` is believed, comma separated |
| `TIMELEDGER_AUTH_ISSUER`       | yes      |                                           | the `iss` every token must have, exactly                         |
| `TIMELEDGER_AUTH_JWKS_URI`     | yes      |                                           | the provider's public keys (`http` or `https`)                   |
| `TIMELEDGER_AUTH_CLIENT_ID`    | yes      |                                           | the frontend's client id; tokens of other clients are refused    |
| `TIMELEDGER_AUTH_CLIENT_CLAIM` | no       | `azp`                                     | the claim with the client id (`client_id` on Cognito)            |
| `TIMELEDGER_AUTH_TENANT_CLAIM` | no       | `tenant_id`                               | the claim with the tenant's id                                   |

`migrate` reads the same `TIMELEDGER_DB_HOST`, `_PORT`, `_NAME`, `_SSLMODE` and `_SSLROOTCERT`, plus:

| Variable                       | Required | What                                                                               |
| ------------------------------ | -------- | ---------------------------------------------------------------------------------- |
| `TIMELEDGER_DB_USER`           | yes      | the app's role, to which the migrations grant their rights (a lower-case SQL name) |
| `TIMELEDGER_DB_OWNER_USER`     | yes      | the owner role, which runs the migrations                                          |
| `TIMELEDGER_DB_OWNER_PASSWORD` | yes      | its password                                                                       |

`migrate` and `create-tenant` never need `TIMELEDGER_DB_PASSWORD`, and `api` and `add-member` never need the owner's
settings: give each process only its own. The `TIMELEDGER_AUTH_*` settings are for `api` only. `seed-demo` is the exception: it is for local and demo databases only, and needs both (the API's settings plus
`TIMELEDGER_DB_OWNER_USER` and `TIMELEDGER_DB_OWNER_PASSWORD`).

Example of the error when settings are missing:

```text
The configuration is not valid:
  TIMELEDGER_DB_HOST: must not be blank
  TIMELEDGER_DB_NAME: must not be blank
  TIMELEDGER_DB_PASSWORD: must not be blank
  TIMELEDGER_DB_USER: must not be blank
```

## The database

PostgreSQL 18, schema `timeledger`, two roles. Details and the reasons: `docs/project-notes.md`, phase A2a.

1. **Before `migrate`**, an administrator of the server (the RDS master user) runs `db/bootstrap.sql` with `psql`.
   It creates the owner role and the app role, the `timeledger` schema (owned by the owner), sets both roles'
   `search_path`, and closes the `public` schema and temporary tables. **Safe to run again:** a role that exists gets
   the password from the environment again (a rotated secret takes effect), and nothing else changes. It needs no
   superuser: the RDS master user only has `CREATEROLE`, and the script takes the right to create the owner's schema
   for that one statement (PostgreSQL 16+; the platform repository's phase C1). The names and passwords come from the
   environment, not from the command line:

   ```bash
   TIMELEDGER_DB_USER=timeledger_app TIMELEDGER_DB_PASSWORD=... \
   TIMELEDGER_DB_OWNER_USER=timeledger_owner TIMELEDGER_DB_OWNER_PASSWORD=... \
   psql -v ON_ERROR_STOP=1 -h <host> -U <admin> -d <database> -f db/bootstrap.sql
   ```

2. **On every release**, `migrate` (the same image) applies `src/main/resources/db/migration` as the owner role.
   Several copies at once are safe (Flyway's advisory lock). `V1` the tables and row-level security, `V2` the
   `version` columns (A4a), `V3` the entries' `version` (A4b), `V4` the timesheets' `version` (A5a). Migrations are expand/contract: the old version of the
   API keeps running while they run.

**Row-level security** is enabled and forced on every table, so neither the app nor the owner sees a row unless
`app.tenant_id` is set for the transaction. Only `TenantAwareJpaTransactionManager` sets it, from
`TenantContext.runAs(tenantId, ...)`. **A data migration** (an `UPDATE` over existing rows) therefore runs per tenant
through `runAs`, not as a plain Flyway SQL file, which would change 0 rows without an error.

## The demo data

`seed-demo [--anchor-week=YYYY-MM-DD]` writes three invented companies and one quarter (13 weeks) of their time. The
anchor is the Monday of the "current" week; the default is this week in Budapest.

| Tenant                     | Domain                    | People | Admins | Managers | Members | Projects | Rounding |
| -------------------------- | ------------------------- | ------ | ------ | -------- | ------- | -------- | -------- |
| Lindqvale Ltd              | `lindqvale.example.com`   | 8      | 2      | 1        | 5       | 4        | 15 min   |
| Brackenmoor Consulting Ltd | `brackenmoor.example.com` | 25     | 2      | 4        | 19      | 8        | 5 min    |
| Quorrel Engineering Ltd    | `quorrel.example.com`     | 60     | 3      | 8        | 49      | 14       | 6 min    |

- **Deterministic:** the same anchor week gives the same data, byte for byte (the log prints its checksum). The
  tenants' ids depend only on the seed, so a second run with any anchor finds them and stops with exit code `1`.
- **Through the product's own path:** the tenant rows are written as the owner role, everything else as the app role
  inside `TenantContext.runAs`, so the demo data passes row-level security.
- **The weeks:** working days only, without the Hungarian public holidays (24 December is off as a demo
  simplification; bridging Saturdays are left out). Some leave days and overtime weeks. Older weeks are approved, some
  after a rejection; a few recent ones are rejected and still open; last week is submitted; the current week is a
  draft, Monday to Wednesday.

## Logs

JSON, one object per line, on stdout. These names are stable: dashboards and alerts are built on them.

| Field        | In                         | What                                                                        |
| ------------ | -------------------------- | --------------------------------------------------------------------------- |
| `timestamp`  | every log                  | ISO-8601, UTC                                                               |
| `level`      | every log                  | `INFO`, `WARN`, `ERROR`, ...                                                |
| `logger`     | every log                  | the logger's name; the request log is `timeledger.request`                  |
| `message`    | every log                  | the text; the request log's is `request`                                    |
| `requestId`  | every log during a request | from `X-Request-Id` if well formed, else a new UUID; echoed in the response |
| `stackTrace` | errors                     | only in the log, never in an answer                                         |
| `method`     | request log                | the HTTP method                                                             |
| `path`       | request log                | the **route template** (`/api/projects/{id}`), or `UNMATCHED`               |
| `status`     | request log                | the HTTP status                                                             |
| `durationMs` | request log                | the time to answer                                                          |
| `ip`         | request log                | the client's address (see `TIMELEDGER_TRUSTED_PROXIES`)                     |
| `tenant`     | request log                | the token's tenant id, never its name (empty without a valid token)         |

The health and metrics requests on the management port are not in the request log.

## Metrics

The standard Spring Boot and Micrometer metrics, in Prometheus format, with the label `application="timeledger-api"`.
The requests are `http_server_requests_seconds_*`; their `uri` label is the route template
(`uri="/api/projects/{id}"`), never the raw path. A request that matches no route has `uri="NOT_FOUND"` or
`uri="UNKNOWN"` (Micrometer's names).

## The image

```bash
docker buildx build --platform linux/amd64 --load --build-arg GIT_COMMIT=$(git rev-parse --short HEAD) \
  -t timeledger-api apps/api
apps/api/scripts/smoke-test.sh timeledger-api                  # the platform contract, see below
apps/api/scripts/measure-startup.sh timeledger-api 0.5 768m 5  # start time and memory
```

- A `jlink` runtime (Temurin 25.0.5.1, only the modules the app uses) on `gcr.io/distroless/base-debian13`, with a
  Java AOT cache made at build time. Base images are pinned by digest; Dependabot updates them.
- Runs as `10001:10001`; works with a read-only root filesystem and a writable `/tmp`. No shell in the image.
- `ENTRYPOINT` is the JVM with the AOT cache; `CMD` is `api`. Another command: `docker run timeledger-api <command>`.
- **The JVM options are all in `JDK_JAVA_OPTIONS`** (SerialGC, `MaxRAMPercentage=75`, JVM warnings to stderr). The
  AOT training run at build time uses the same variable, so the cache matches the real run. To change an option,
  replace the whole variable (start from the image's value: `docker image inspect`).
- The API formats nothing with a locale: dates are ISO-8601, numbers are plain JSON numbers, and the frontend
  formats them for the user. That is why the runtime has no `jdk.localedata` module. Code that needs a locale must
  use `Locale.ROOT`.

Suggested pod resources (from the measurements in `docs/project-notes.md`, phase A1b): requests `cpu: 500m`,
`memory: 768Mi`; limits `memory: 768Mi`, no CPU limit. `startupProbe` on `/healthz` (port 8081) with
`periodSeconds: 2`, `failureThreshold: 15` (30 s).

### The smoke test

`scripts/smoke-test.sh <image> [expected-commit]` runs the image like the platform would and checks: UID 10001,
read-only root filesystem, the AOT cache really used (`-XX:AOTMode=on`, so the JVM refuses to start otherwise), a TLS
connection to PostgreSQL 18.7 with `sslmode=verify-full` against a CA made for the run (and a refused connection with
a CA that did not sign the server), the database set up with `db/bootstrap.sql` and `migrate` (twice: the second
run has nothing to do), `seed-demo`, `create-tenant` as the owner only and `add-member` as the app role only, the API
as the app role, `/api/me` without a token (a `401` problem), the ports and endpoints, `HEAD`, problem+json, JSON-only stdout, a stop within
25 s with exit code 143, and exit code 64 for an unknown command. Needs docker, curl, openssl and jq.

## Build and test

Needs JDK 25 (Temurin, see `.sdkmanrc` here), Docker (for Testcontainers) and `unzip` (the Maven
wrapper checks the checksum of the Maven `.zip`; without `unzip` it would fetch the `.tar.gz`, and the check fails).
Maven comes through the wrapper.

```bash
./mvnw verify          # format check, enforcer, javac -Werror + Error Prone, unit and integration tests
./mvnw spotless:apply  # fix the formatting
./mvnw test            # unit tests only (*Test), no Docker needed
```

- Unit tests are `*Test`; integration tests are `*IT` and run against PostgreSQL in Testcontainers: the image that
  `../compose.yaml` pins (tag and digest), read by `src/test/java/.../support/TestDatabase.java`. The smoke test and
  `scripts/measure-startup.sh` read it there too, so one Dependabot update moves them all.
- The integration tests use real HTTP on the real ports, through the real filters.
- The tenant isolation tests (`RowLevelSecurityIT`, plain JDBC, and `TenantTransactionIT`, the real application
  context) run on a database set up like the platform's: `db/bootstrap.sql`, then the migrations as the owner role.
- Routes used only by the tests live in `src/test` (`TestRoutesController`) and are never in the jar.
- Sign-in tests use `TestIdentityProvider` (RSA keys and a JWKS endpoint in the test, which can rotate its key or go
  down). `KeycloakIT` runs the real Keycloak with the committed realm and signs in like a browser.
- `dev/keycloak/timeledger-realm.json` is generated from the demo data by `KeycloakRealmTest`; after a change to the
  demo people: `./mvnw test -Dtest=KeycloakRealmTest -Dtimeledger.realm.write=true`.

## Run locally

The easiest way is `apps/compose.yaml` (run it from `apps/`):

```bash
docker compose up --build    # PostgreSQL, Keycloak, bootstrap -> migrate -> seed-demo -> the API, the web edge
```

- The API is on `http://localhost:8080`, its management port on `8081`, Keycloak on `http://localhost:8180`. All
  ports are bound to `127.0.0.1` only.
- Sign in as any demo person, for example `cili.thornaby@lindqvale.example.com`, with the password `demo`. Keycloak's
  admin console: `admin` / `admin-local-only`.
- **Every password in `apps/compose.yaml` and the realm is a local demo value.** Never use them on a server.
- `docker compose down -v` removes everything, the data included.
- `apps/scripts/compose-check.sh` checks the whole stack, sign-in included; CI runs it.

Without compose, by hand:

```bash
docker run -d --name timeledger-db -e POSTGRES_PASSWORD=dev -p 5432:5432 postgres:18   # the exact image: ../compose.yaml
docker cp db/bootstrap.sql timeledger-db:/tmp/bootstrap.sql
docker exec -e TIMELEDGER_DB_USER=timeledger_app -e TIMELEDGER_DB_PASSWORD=dev-app \
  -e TIMELEDGER_DB_OWNER_USER=timeledger_owner -e TIMELEDGER_DB_OWNER_PASSWORD=dev-owner \
  timeledger-db psql -v ON_ERROR_STOP=1 -U postgres -d postgres -f /tmp/bootstrap.sql

export TIMELEDGER_DB_HOST=localhost TIMELEDGER_DB_NAME=postgres TIMELEDGER_DB_SSLMODE=disable
TIMELEDGER_DB_USER=timeledger_app TIMELEDGER_DB_OWNER_USER=timeledger_owner TIMELEDGER_DB_OWNER_PASSWORD=dev-owner \
  ./mvnw -q spring-boot:run -Dspring-boot.run.arguments=migrate
TIMELEDGER_DB_USER=timeledger_app TIMELEDGER_DB_PASSWORD=dev-app TIMELEDGER_DB_OWNER_USER=timeledger_owner \
  TIMELEDGER_DB_OWNER_PASSWORD=dev-owner ./mvnw -q spring-boot:run -Dspring-boot.run.arguments=seed-demo
TIMELEDGER_DB_USER=timeledger_app TIMELEDGER_DB_PASSWORD=dev-app \
  TIMELEDGER_AUTH_ISSUER=http://localhost:8180/realms/timeledger TIMELEDGER_AUTH_CLIENT_ID=timeledger-web \
  TIMELEDGER_AUTH_JWKS_URI=http://localhost:8180/realms/timeledger/protocol/openid-connect/certs ./mvnw spring-boot:run
curl -s localhost:8080/api/version
curl -s -o /dev/null -w '%{http_code}\n' localhost:8081/readyz
```

The passwords here are for a local throw-away database only.

The live test (phase H) shipped this line once, to prove the whole path: image build, deploy bot pull request, Argo CD sync, and a rollback with git revert.
