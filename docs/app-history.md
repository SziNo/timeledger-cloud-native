# App history: where the application came from

The application in `apps/` was not written in this repository. It was built first in its own repository,
[timeledger](https://github.com/SziNo/timeledger), and copied here in phase A unchanged.

## An experiment, the second time: the app was built by Claude Code

The Feedback Insights project asked whether Claude Code can build a production-grade application from a brief, on its
own. Timeledger asked it again, with a stack none of the earlier projects had (Java, Angular, PostgreSQL) and a harder
core: keeping tenants apart.

- **The brief:** [docs/project-brief.md](https://github.com/SziNo/timeledger/blob/main/docs/project-brief.md) in the
  app's repository: what to build, the rules, the platform contract, the lessons of the first two projects.
- **How it worked:** Claude Code planned every phase; I reviewed each plan (often with corrections) and merged every
  pull request myself, behind a ruleset with required checks. Every new rule needed a test that had been seen failing
  (a deliberate mutation of the code), and the record says when a mutation survived.
- **The record of the experiment:**
  [docs/claude-code-log.md](https://github.com/SziNo/timeledger/blob/main/docs/claude-code-log.md): per phase, what it
  did on its own, where it was unsure, what I corrected, what went wrong.
- **The split:** the app's repository is only the application. Everything DevOps (the cloud, IAM, secrets, the
  deploy, the CDN, the security headers in CloudFront, Dependabot for `apps/`) is built here, by hand.

## What the app is

Timeledger: time tracking for teams, as a multi-tenant SaaS. Members log their time on projects, submit their week,
an approver decides on it; managers and admins see reports and export them as CSV. Three generated demo companies.

| Part        | Choice                                                                                                                     |
| ----------- | -------------------------------------------------------------------------------------------------------------------------- |
| backend     | Java 25 (Temurin), Spring Boot 4.2, Spring Security as an OAuth2 resource server, Spring Data JPA, Flyway, Maven           |
| database    | PostgreSQL 18 with row-level security: an owner role (migrations) and an app role (no `BYPASSRLS`), `FORCE` on every table |
| sign-in     | OIDC: Keycloak locally, Cognito on AWS; the token kept in memory only, refresh token rotation                              |
| frontend    | Angular 22, Angular Material, generated API types (openapi-typescript) with a drift check                                  |
| image       | a jlink-ed Temurin JRE on distroless, an AOT cache, SerialGC, UID 10001, read-only root filesystem (measured, phase A1b)   |
| local stack | `apps/compose.yaml`: PostgreSQL, Keycloak, the migrations, the demo seed, the API, a web edge with the security headers    |

**Three layers keep the tenants apart:** the JWT is checked at the Gateway (on the platform), the app checks the token
and the membership itself, and PostgreSQL's row-level security returns no row of another tenant even if the app's code
were wrong.

## What changed on the way here

Nothing in `apps/` at the copy (later changes: the last table). The app repository made `apps/` self-contained in its
last phases (A9 and the PostgreSQL pin): the compose file, the app's scripts and every pinned image live under it, and
a CI step fails on any path that points outside it. So the copy was one command:

```bash
(cd ../timeledger && git archive 0114cbe apps) | tar -x -C .
```

## The copies

| Date       | From commit (timeledger) | What                                              |
| ---------- | ------------------------ | ------------------------------------------------- |
| 2026-12-24 | `0114cbe`                | the whole app, A0 to A9 (phase A of this project) |

## Changed here

| Date       | File                                | What                                                                                                             |
| ---------- | ----------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| 2027-01-02 | `apps/frontend/e2e/reports.spec.ts` | the browser test asks for the last four weeks, not "this month", which is empty in the first days of some months |
