# Check questions: timeledger-cloud-native

The check questions of every phase, with their answers. Try to answer before opening one. Where the first answer was
wrong, a line "**The trap**" says what it missed. The notes of each phase are in
[project-notes.md](project-notes.md).

## Contents

1. [Phase 0: the repository](#1-phase-0-the-repository)
2. [Phase A: the app in apps/](#2-phase-a-the-app-in-apps)
3. [Phase B: the settings](#3-phase-b-the-settings)
4. [Phase C1: the database and its secrets](#4-phase-c1-the-database-and-its-secrets)
5. [Phase C2: sign-in and the frontend](#5-phase-c2-sign-in-and-the-frontend)
6. [Phase D: the scripts know the app root](#6-phase-d-the-scripts-know-the-app-root)
7. [Phase E: the manifests](#7-phase-e-the-manifests)
8. [Phase F: the deploy](#8-phase-f-the-deploy)
9. [Phase G: observability](#9-phase-g-observability)
10. [Phase H: the live test](#10-phase-h-the-live-test)
11. [Phase I: the README, the first admin](#11-phase-i-the-readme-the-first-admin)
12. [Brought up to the template](#12-brought-up-to-the-template)

## 1. Phase 0: the repository

Notes: "Phase 0: the repository"

**1.1** Why does this repository not keep the template's guides and notes, when they came with the copy?

<details><summary>Answer</summary>

The platform's material keeps changing. One copy, in the template, is kept up to date; a second copy here would fall
behind. This repository links to it instead and keeps only its own notes and questions.

</details>

**1.2** You run `git merge template/main` to bring in a template update. What comes back that should not?

<details><summary>Answer</summary>

The removed learning material (`docs/guides/`, `docs/notes.md`, `docs/eks-jogosultsagok.md`): for git it is part of
the template's history. Remove it again before the commit, or use `git cherry-pick` for single changes.

</details>

**1.3** Why does the application's `compose.yaml` live in `apps/`, and not in `k8s/` next to the manifests?

<details><summary>Answer</summary>

Argo CD's ApplicationSet turns every folder of `k8s/apps/` into an Application and applies what it finds there: only
Kubernetes manifests may go there. Compose is a tool to run the app on a laptop and in the CI's browser tests, not a
deploy. In `apps/` it belongs to the app and comes along with every `git archive` of `apps/`.

**The trap:** `k8s/` "because it is about running containers". Running locally and deploying to the cluster are two
different things; mixing them would let Argo CD try to apply a compose file.

</details>

**1.4** A security header changes in `apps/frontend/security-headers.json`. Is a frontend deploy enough to make it
live?

<details><summary>Answer</summary>

No. CloudFront sends the headers from its response headers policy, which Terraform builds from that file. The change
goes live with a Terraform apply. The frontend deploy only uploads the files to S3.

</details>

## 2. Phase A: the app in apps/

Notes: "Phase A: the app in `apps/`"

**2.1** Why `git archive` of one commit, and not a copy of the app's folder?

<details><summary>Answer</summary>

`git archive` takes exactly what git tracks at that commit: no build output, no `node_modules`, no local settings,
and the file modes as git stored them (the scripts stay executable). The commit's id goes into `app-history.md`, so
every copy can be traced back to the app repository's state.

</details>

**2.2** The template ignores `*.key` and `build/`. Why was it worth checking that no file of the app went missing?

<details><summary>Answer</summary>

`git add` silently skips a new file that matches an ignore rule. An app file named like that would be missing here
without any error, and its absence would show up only when something needs it. Comparing `git ls-files apps` with
the app's `git ls-tree` proves that all 234 files are tracked.

</details>

**2.3** Why does `app-lint` not run actionlint and zizmor, when the app repository's `lint` job did?

<details><summary>Answer</summary>

Here `terraform-pr.yml`'s `workflow-lint` already runs both on every workflow, `app-ci.yml` included. Running them
twice would give two required checks for the same thing and twice the noise on one finding.

</details>

## 3. Phase B: the settings

Notes: "Phase B: the settings (tfvars), the repository settings, the cost"

**3.1** The tfvars hold the account id and the allowed IP address, which must not be in the public repository. How
does `git status` prove that they are not on their way there?

<details><summary>Answer</summary>

`git status --short` printed nothing after the four files were written: `.gitignore` excludes `*.tfvars` (only the
`*.tfvars.example` files are tracked), so git does not even offer them. A `git add -A` would not pick them up either.

</details>

**3.2** Why is `ecr_repositories = []` a deliberate choice here, and not only a saving?

<details><summary>Answer</summary>

The images go to GHCR, so ECR is not needed; but the empty list also tests the template change made after the second
project: with no repositories the CI role gets no `ecr-push` policy (IAM refuses a statement with no resources). That
change was checked only with `terraform validate` so far; this project's apply is its first real run.

</details>

**3.3** The cost estimate says 0.425 USD per hour. Why is that not the price of this project's live test?

<details><summary>Answer</summary>

It counts only the platform (and two app nodes). Phase C adds RDS, Cognito, CloudFront, S3 and Secrets Manager, and a
build pulls the images through the NAT once. The live test's real number comes from the bill afterwards, as in the
earlier projects (Feedback Insights: 1.59 USD).

</details>

## 4. Phase C1: the database and its secrets

Notes: "Phase C1: the database and its secrets"

**4.1** The app repository's tests ran `bootstrap.sql` hundreds of times without an error. Why would it still have
failed on RDS?

<details><summary>Answer</summary>

The tests run it as the container's superuser; on RDS the master user only has `CREATEROLE`. Since PostgreSQL 16 such
a user gets `ADMIN` but not `SET` on the roles it creates, and `CREATE SCHEMA ... AUTHORIZATION` needs `SET`. A
non-superuser also may not name `NOSUPERUSER` and the like in `ALTER ROLE`. A test environment that is more powerful
than production hides exactly this kind of error.

**The trap:** "the tests are green, so it works". Green tests prove what they run, as whom they run it.

</details>

**4.2** Why must `bootstrap.sql` be safe to run again here, when the app repository ran it once per database?

<details><summary>Answer</summary>

Here a Job runs it before every Argo CD sync: on a running database the roles already exist, and a `CREATE ROLE`
would fail the sync. Running it every time also has a use: it sets the passwords from the secrets again, so a
rotation (a new `db_password_version`) takes effect on the next sync.

</details>

**4.3** Why four secrets, and not one with every value?

<details><summary>Answer</summary>

Each process gets only its own: the API the app role's password, the migrate Job the owner's, the bootstrap Job the
master's. With one secret the API would hold the master password too, and a hole in the API would give away the
whole database, row-level security included.

</details>

**4.4** `db_engine_version = "18"`, not `"18.7"`. Why only the major version?

<details><summary>Answer</summary>

`auto_minor_version_upgrade` lets AWS move the database to 18.8 in a maintenance window. With `"18.7"` in the code,
every later plan would want to go back, or fail: a downgrade is not possible. With `"18"`, Terraform accepts any
18.x, and `engine_version_actual` shows which one runs.

</details>

## 5. Phase C2: sign-in and the frontend

Notes: "Phase C2: sign-in (Cognito), the frontend (S3 + CloudFront), the deploy role"

**5.1** Locally, `{identity-provider}` in the CSP becomes one origin; on AWS, two. Why?

<details><summary>Answer</summary>

Keycloak serves the discovery document, the keys and the token endpoint from one origin. Cognito splits them: the
issuer (`cognito-idp.<region>.amazonaws.com`) has the discovery document and the keys, the sign-in domain
(`<prefix>.auth.<region>.amazoncognito.com`) has `/oauth2/token`. The browser calls both with `fetch`, so
`connect-src` must allow both.

**The trap:** the sign-in page itself is a navigation, not a `fetch`, so it works. Only the token request after it
is blocked, and the app looks as if the sign-in "did not finish".

</details>

**5.2** Why is `custom:tenant_id` immutable, and what happens if the schema has to change?

<details><summary>Answer</summary>

Immutable: written once, at creation, then nobody can change it, an administrator neither. So no API call can move a
user into another company's data. A user pool's schema attributes can never be changed or removed: any change to a
`schema` block means a new user pool, and every user is gone.

**The trap:** `terraform plan` shows it as "must be replaced", one line among many. Read every replace of a user pool.

</details>

**5.3** The deploy workflow will skip `config.json` anyway. Why does its role also have an explicit `Deny` on it?

<details><summary>Answer</summary>

Least privilege, and a guard against one wrong flag: an `aws s3 sync --delete` without `--exclude config.json` would
delete Terraform's file, or upload the build's own one, which points to the local Keycloak. The app would then fail
to sign anyone in. An explicit `Deny` beats any `Allow`, so the mistake is refused instead of deployed.

</details>

**5.4** Why must the trigger be event version 2 (`V2_0`)?

<details><summary>Answer</summary>

Version 1 can change only the ID token. The API reads only access tokens (it refuses ID tokens on purpose: they are
meant for the client, not for an API), so the tenant must be in the access token. Version 2 can change it, and it
needs the Essentials tier.

</details>

**5.5** The app client needs CloudFront's address, and CloudFront's headers need Cognito. Why is this not a
dependency cycle?

<details><summary>Answer</summary>

CloudFront's headers need the Cognito **domain**, not the app client. The chain is user pool → domain → headers
policy → distribution → app client. A cycle would come only if the distribution needed the client (for example the
client id in a header).

</details>

## 6. Phase D: the scripts know the app root

Notes: "Phase D: the scripts know the app root"

**6.1** Why does the teardown destroy `terraform/app` before the Gateways, and not last?

<details><summary>Answer</summary>

The app root reads the cluster and the Gateway's NLB with data sources. Even `terraform destroy` makes a plan first,
and that plan reads them: without the cluster it fails before deleting anything. And what the app root made would
block the rest: RDS sits in the VPC's subnets, the CloudFront VPC origin has network interfaces there, so the VPC
delete would fail.

**The trap:** "destroy in the reverse order of the build" sounds right, and it is; the app root was built last, so it
goes first among the Terraform roots. Argo CD's Applications go even before it, because they own the app's namespace.

</details>

**6.2** `apply-all.sh` checks the app's tfvars before it builds anything. What would happen without the check, if
`gateway.scheme` were `internet-facing`?

<details><summary>Answer</summary>

The infra and platform applies (20+ minutes) would succeed, then the app root would make a CloudFront VPC origin to a
public NLB, and the API would also be reachable directly, around CloudFront and its headers. The check stops it in
the first second, while nothing costs money yet.

</details>

**6.3** Why is the app root switched on by the presence of its tfvars, and not by a flag?

<details><summary>Answer</summary>

The tfvars must exist for the root to be applied anyway; its presence says "this repository has a configured app". A
flag would be a second thing to keep in step with it. The template's scripts stay usable for a platform-only build:
without the file they behave as before.

</details>

## 7. Phase E: the manifests

Notes: "Phase E: the manifests (what Argo CD deploys)"

**7.1** The bootstrap and migrate Jobs are Sync hooks in waves -2 and -1. Why not PreSync hooks, which sound made
for "before the app"?

<details><summary>Answer</summary>

A PreSync hook runs before EVERY normal resource of the sync, the waves do not count across phases. On the first
sync the Secrets (ExternalSecrets in wave -3) would not exist yet, and the Jobs would wait for them for ever. In the
Sync phase the waves are kept: -3 the Secrets, -2 bootstrap, -1 migrate, 0 the API, each only after the one before
is healthy.

</details>

**7.2** Why three ExternalSecrets with every key listed, instead of one `dataFrom.extract` per secret?

<details><summary>Answer</summary>

Each process gets only what it needs: the API never sees the owner's or the master's password, the migration never
sees the app role's password. A hole in the API then gives away only what the API can do anyway, and row-level
security still holds. The price is a longer file: every key is written once.

**The trap:** `envFrom` with a whole Secret looks harmless because "the app ignores the keys it does not read". The
keys are still in the process's environment, in `/proc`, and in any crash dump.

</details>

**7.3** The API's management port (8081) has no Service. How do the probes and Prometheus reach it?

<details><summary>Answer</summary>

The kubelet calls the pod's IP and port directly for the probes, and a PodMonitor (phase G) tells Prometheus to
scrape the pods themselves. A Service is only for traffic that should reach the pods through one name; without one,
no HTTPRoute can point at `/metrics` or `/healthz`, even by mistake.

</details>

**7.4** Why `terminationGracePeriodSeconds: 35` when the app needs 25 seconds after SIGTERM?

<details><summary>Answer</summary>

The preStop hook runs first (5 seconds, so Envoy stops sending new requests), and SIGTERM comes only after it. The
grace period counts from the start of the preStop: 5 + 25 = 30, so 30 would leave no margin before the SIGKILL. 35
gives five seconds.

</details>

**7.5** `bootstrap.sql` is copied into `k8s/apps/timeledger/`. What stops the copy from drifting?

<details><summary>Answer</summary>

A step in `app-ci.yml` compares the two files byte by byte (`cmp`) and fails the pull request if they differ; it
compares the PostgreSQL image pin of the Job with the compose file the same way. A copy without a check is a bug
waiting to happen; a copy with one is a deliberate trade for Kustomize's "files only from this folder" rule.

</details>

## 8. Phase F: the deploy

Notes: "Phase F: the deploy"

**8.1** Why can the deploy workflow not open the tag pull request with its own `GITHUB_TOKEN`?

<details><summary>Answer</summary>

A pull request (or push) made with `GITHUB_TOKEN` starts no workflow: GitHub's guard against endless loops. The
required checks would never run, and the ruleset would keep the pull request waiting for ever. The App's token is
another identity, so its pull request runs the checks like anyone's.

**The trap:** it looks like a permissions problem ("give the token `pull-requests: write`"), but the pull request
does get created; it just never gets its checks.

</details>

**8.2** How do you roll back a bad backend deploy, and what does not roll back?

<details><summary>Answer</summary>

`git revert` the bot's commit (through a pull request): the old tag is back in git, Argo CD deploys the old image.
The database does not roll back: the migrations have already run. That is why they only expand (add a column, never
drop or rename one in the same release), so the old code still works on the new schema.

</details>

**8.3** Why is `config.json` excluded from every `aws s3 sync`, when the role is not even allowed to write it?

<details><summary>Answer</summary>

Two guards for one mistake. Without the exclude, the sync would try to upload the build's own `config.json` (the
local Keycloak) and to delete Terraform's with `--delete`; the explicit Deny would refuse it and fail the deploy. With
the exclude, the deploy works, and the Deny only catches someone's future change to the workflow.

</details>

**8.4** The frontend's hashed files are uploaded twice, once at the start and once at the end. Why?

<details><summary>Answer</summary>

The first upload adds the new hashed files without deleting anything; then the new `index.html` (which names them)
goes up; only the last upload deletes the old hashed files. A browser that loads the new `index.html` always finds
its files, and one that still has the old `index.html` keeps working until the very end.

</details>

**8.5** The `helm-charts` check failed twice on schema downloads. Why not just re-run it until it is green?

<details><summary>Answer</summary>

A required check that passes by luck is noise: next time a real failure looks the same, and people learn to click
"re-run" without reading. The cause was in the job's design (every schema downloaded on every run), so the fix is
there: a cache between runs, and a retry only for download errors. A real validation error still fails at once.

</details>

## 9. Phase G: observability

Notes: "Phase G: observability, the one-off Jobs, the live test's checklist"

**9.1** Why is the tenant not a label on the API's metrics, when "requests per tenant" is a panel on the dashboard?

<details><summary>Answer</summary>

Every label value makes new time series: a `tenant` label times every route and status would grow with every
customer, and Prometheus pays for each series in memory. The request log already has the tenant's id, so Loki counts
it there, only when someone looks.

**The trap:** "a label is free, it is just a field". In Prometheus a label is a new series; in a log it is just a field.

</details>

**9.2** The 401 alert needs at least 0.1 requests per second besides "more than half are 401". Why?

<details><summary>Answer</summary>

A ratio alone is wrong at low traffic: one browser with an expired token at night is 100 % 401. The floor makes it
fire only when many requests fail, which is what a broken identity provider (keys unreachable, a wrong client id)
looks like.

</details>

**9.3** Why is there no per-tenant rate limit, when the frontend already handles a `429`?

<details><summary>Answer</summary>

A per-tenant limit at the gateway needs the tenant from the token and a shared counter across Envoy's replicas:
Envoy Gateway's global rate limit with a Redis, a platform feature. A local limit cannot count per tenant, WAF counts
per IP, and a limit in the app is the thing the app left to the platform. So it is on the template's list, the
dashboard shows requests per tenant meanwhile, and the README says plainly that no limit is in place.

</details>

**9.4** The `add-member` Job's e-mail address comes from a ConfigMap made by hand. Why not write it in the Job?

<details><summary>Answer</summary>

This repository is public: an e-mail address in git is personal data published for ever (git history keeps it even
after a delete). The ConfigMap lives only in the lab's cluster and goes with the teardown. Kubernetes puts
`$(MEMBER_EMAIL)` into the argument itself, so no shell is needed in the container.

</details>

## 10. Phase H: the live test

**10.1** Why did the 401 alert never fire, even with only bad tokens coming in?

<details><summary>Answer</summary>

Spring Security checks the token in a filter, before Spring MVC picks a route. Micrometer can only name the route
once one is chosen, so a refused request is recorded with `uri="UNKNOWN"`. The rule filtered on `uri=~"/api.*"`,
so it never saw a single 401. A rule can be valid PromQL and still watch nothing: the only real test is to cause
the problem and see the alert fire.

</details>

**10.2** The first sync passed only at Argo CD's ninth retry. What was the chain, and what fixes it for good?

<details><summary>Answer</summary>

The app root's apply failed once (the Cognito bug), so the config secret in Secrets Manager got its value late. The
ExternalSecret had already failed against an empty secret, and External Secrets waits longer after every failure
(128 s, 256 s, ...). The Sync-hook Jobs need that Kubernetes Secret, so Argo CD's sync kept failing and retrying. Two
fixes: Argo CD retries without a count limit (only the time between tries is capped), and `apply-all.sh` force-syncs
the ExternalSecrets once the app root is applied.

</details>

**10.3** Why did Karpenter delete the two new nodes and keep the old ones?

<details><summary>Answer</summary>

It chooses the nodes that are cheapest to empty. The new ones held one API pod each; the old ones held the platform's
pods (Argo CD, Prometheus, Loki with their EBS volumes, External Secrets). Moving one pod is less disruption than
moving six or eight, and a pod with an EBS volume can only go to a node in the same zone.

</details>

**10.4** The pods went into `Error` when they stopped. Was the shutdown broken?

<details><summary>Answer</summary>

No. The exit code was 143, which is 128 + 15 (SIGTERM): the JVM ran its shutdown and stopped within the 35-second
grace period. Kubernetes calls any non-zero exit `Error`. A pod killed after the grace period would show 137
(SIGKILL), and that would need a fix.

</details>

**10.5** Why is the rollback a `git revert` of the bot's commit, and not `kubectl rollout undo`?

<details><summary>Answer</summary>

Git is the desired state: Argo CD would put the new tag back within minutes after a `rollout undo`. Reverting the
bot's commit puts the previous tag in git, Argo CD syncs it, and no image is built because the commit changes only
`k8s/`. It took 3 minutes 22 seconds, and the history shows who rolled back and when.

</details>

**10.6** The load test's token was refused with `invalid_grant`, though it was copied a minute earlier. Why?

<details><summary>Answer</summary>

Refresh token rotation: every refresh token works once. The app in the browser renewed its tokens with the same
refresh token first, so the copy was already used. The fix is a refresh token from a sign-in nobody else uses (a
private window, closed right away), exchanged by the load test itself in k6's `setup()`.

</details>

## 11. Phase I: the README, the first admin

**11.1** Why does `first-admin.sh` make the Cognito account last, after the two Jobs?

<details><summary>Answer</summary>

An account in Cognito with a tenant id but no member behind it signs in and is refused by the app. If a Job fails,
the script stops before Cognito, and running it again is clean. The account last means: when it exists, the company
and the member exist too. The same fact is the script's guard against a second run.

</details>

**11.2** The admin's e-mail address is marked verified without any mail. Is that safe?

<details><summary>Answer</summary>

Here, yes: only an administrator can create accounts (there is no sign-up page), and the administrator types the
address. The app links an account to a member by a verified e-mail, so the flag must be `true`. In a real service the
invited person would get Cognito's invitation and prove the address by signing in from it.

</details>

## 12. Brought up to the template

**12.1** The template has new commits. Why does `git merge upstream/main` refuse in this repository, while it works in
Dishpatch?

<details><summary>Answer</summary>

This repository was made with "Use this template": GitHub copied the files into a new first commit, without the
template's history, so the two repositories have no commit in common and git has nothing to compare both sides with.
Dishpatch is a clone of its template with the whole history. Here the new changes come as a patch: the difference
between the template's last taken commit and its `main`, applied with `git apply -3`.

</details>

**12.2** All checks are green after the update. What does that prove, and what does it not?

<details><summary>Answer</summary>

That the code is valid: the formatting, `terraform validate`, the charts rendered with our values, the scripts linted,
the app's tests. Not that it builds: the order of the charts, the waits, IAM rights, the Gateway from inside the VPC
and the teardown only show on a real account. That is why the README says "not yet tested live", and names the
commit that was tested.

</details>

**12.3** A browser test was green on 31 December and red on 2 January, with the same app code. Where do you look first?

<details><summary>Answer</summary>

At what the test takes from the clock. Here the page shows "this month so far", and the demo data ends on this week's
Wednesday: on 2 January that was 30 December, so the new month had no entries. Running it again would have failed
again. A test should choose its own period (here: the last four weeks), not depend on the day it runs.

</details>
