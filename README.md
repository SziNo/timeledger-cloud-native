# Timeledger, cloud native

A **multi-tenant timesheet** (companies, their people, weekly hours, approvals, reports) running on **Amazon EKS**
the way a real SaaS runs: **tenants kept apart in the database** (PostgreSQL row-level security, the tenant taken from
the sign-in token), **sign-in by Amazon Cognito** with short tokens and rotating refresh tokens, **deployed by
GitOps** (Argo CD pulls from this repository; nothing outside the cluster can change it), a managed database reached
only over TLS, a CDN with a strict CSP in front, secrets that never touch git, metrics, logs and alerts.

The cluster underneath comes from [eks-platform-template](https://github.com/SziNo/eks-platform-template). The
application was built by Claude Code in its own repository, [timeledger](https://github.com/SziNo/timeledger) (the
experiment: [docs/app-history.md](docs/app-history.md)); this repository puts it on the platform.

> **Status:** built and tested live (phase H, 2026-12-27): the walkthrough below ran on AWS, from an empty account to
> a signed-in admin, a load test that took the API from 2 to 6 pods and Karpenter from 2 to 4 nodes and back, an alert
> caused on purpose, a deploy and a rollback, and back to an empty account. The three bugs the live test found are
> fixed (the notes, "Phase H").

> **Two versions, until the next live test (2027-01-02):**
>
> | Version                                                                                                     | State                                  | What it is                                                                                                                |
> | ----------------------------------------------------------------------------------------------------------- | -------------------------------------- | ------------------------------------------------------------------------------------------------------------------------- |
> | [`0d2bb26`](https://github.com/SziNo/timeledger-cloud-native/tree/0d2bb26ffff973620ee8d1a4440a3fd735fcf9b7) | **tested live (2026-12-27), it works** | built, used and torn down on AWS with the walkthrough below (after it only documents and `first-admin.sh` were added)     |
> | `main`                                                                                                      | **updated, not yet tested live**       | the same application on the platform of [eks-platform-template](https://github.com/SziNo/eks-platform-template) `844c1a9` |
>
> `main` adds: a retry on outside outages, the order of the platform's charts, a smoke test that reaches an internal
> Gateway, a teardown that removes what EKS leaves behind, `leftovers.sh`, `ui.sh`, Argo CD's own alerts. It was checked
> offline and by the CI only. To build the tested version instead: `git switch -c tested 0d2bb26` before step 1. To take
> the update back on `main`: [docs/project-notes.md](docs/project-notes.md), "Brought up to the template", which also
> says what the next live test must show.

The deploy bot (the GitHub App that writes a new image tag into git for Argo CD) is explained, with this project as
one of the examples, in the template's guide
[docs/guides/ci-cd/05-the-deploy-bot.md](https://github.com/SziNo/eks-platform-template/blob/main/docs/guides/ci-cd/05-the-deploy-bot.md).

| Part          | Stack                                                                                                                           |
| ------------- | ------------------------------------------------------------------------------------------------------------------------------- |
| Backend       | Java 25, Spring Boot 4.2, Flyway: the API and the one-off commands, one image ([README](apps/api/README.md))                    |
| Frontend      | Angular 22, Angular Material, strict TypeScript, OIDC code flow with PKCE ([README](apps/frontend/README.md))                   |
| Sign-in       | Amazon Cognito (Essentials): managed login, a Lambda that puts the tenant into the access token, refresh token rotation         |
| Database      | Amazon RDS for PostgreSQL 18, TLS required (`verify-full`), row-level security on every table, one role per process             |
| Delivery      | CloudFront (one HTTPS domain), S3 for the frontend, a VPC origin to an internal NLB and Envoy Gateway for the API, a strict CSP |
| Deployment    | **Argo CD (GitOps)**; the image on GHCR; a GitHub App writes the new tag into git through a pull request                        |
| Secrets       | AWS Secrets Manager, fixed names, brought in by External Secrets (Pod Identity, read-only)                                      |
| Observability | Prometheus (a PodMonitor), Grafana (the dashboard ships with the app), Loki, eight alert rules                                  |

## Architecture

```text
  browser ── HTTPS ──► CloudFront (one domain, a strict CSP on every answer)
     │                   ├── /api/* ──► VPC origin ──► internal NLB ──► Envoy Gateway ──► API pods (2-6, HPA)
     │                   │                                                                  │ the app role,
     │                   └── default ─► S3: index.html + assets/ + config.json (private, OAC) ▼ row-level security
     │                                                                              RDS PostgreSQL 18 (TLS)
     └── sign-in ──► Cognito (managed login) ──► Lambda: tenant_id, email into the access token (5 minutes)

  GitOps:   a merge in apps/api ──► CI builds ghcr.io/.../api:<sha> ──► the deploy bot's pull request (newTag)
            ──► the 9 checks ──► auto-merge ──► Argo CD (in the cluster) syncs:
            wave -2 the bootstrap (roles, grants) ──► wave -1 the migration ──► the API, a rolling update
  Secrets:  Secrets Manager (timeledger/*) ──► External Secrets ──► one Kubernetes Secret per process
```

The diagrams with every part and the network it lives in: [docs/architecture.md](docs/architecture.md). Nobody
outside the cluster holds a right on it: the CI pushes an image and gets a commit into git, nothing more.

## Decisions

Every step with its reasons and the rejected alternatives: [docs/project-notes.md](docs/project-notes.md).

| Question                    | Chosen                                                                                  | Instead of                                                                  |
| --------------------------- | --------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| Who signs people in         | Cognito; accounts made only by an administrator, with the tenant set once (immutable)   | the app's own passwords; self sign-up (an account without a tenant)         |
| Where the tenant comes from | a claim in the ACCESS token (Pre Token Generation V2), checked by the API as a UUID     | the ID token (not meant for APIs); a header the client sets                 |
| Keeping tenants apart       | PostgreSQL row-level security, forced on every table; the app role is never the owner   | a `WHERE tenant_id = ?` in every query (one forgotten line leaks a company) |
| The database's roles        | the bootstrap makes them on RDS without a superuser, as an Argo CD Sync hook (wave -2)  | one shared login for the migration and the app                              |
| Deployment                  | **GitOps: Argo CD pulls**; the CI only writes a commit                                  | a push deploy (the helpdesk project: CodeBuild inside the VPC)              |
| The image registry          | GHCR, and **no ECR at all** (`ecr_repositories = []`)                                   | ECR (its address holds the account id, and git is public)                   |
| The API's exposure          | CloudFront's VPC origin to an internal NLB: no public address in the VPC                | an internet-facing NLB behind CloudFront                                    |
| The first company and admin | one-off Jobs plus Cognito, run by hand once per build (`scripts/first-admin.sh`)        | a seed in the migration (personal data in git); a sign-up page              |
| A per-tenant rate limit     | not in this project: a platform feature (a Redis and Envoy's global limit), on its list | WAF (counts per IP, not per tenant); a limit in the app                     |

## Repository structure

```text
apps/api/                     the backend: the API and the one-off commands (copied from the app's repository)
apps/frontend/                the Angular app
terraform/bootstrap|account|infra|platform   the template's roots (the platform)
terraform/app/                this project's AWS parts: RDS, Cognito + its trigger, CloudFront + S3 + the VPC origin,
                              the secrets, External Secrets, the frontend's deploy role
k8s/apps/timeledger/          what Argo CD deploys: the API, the HPA, the PDB, the bootstrap and migration hooks,
                              the ExternalSecrets, the PodMonitor, the alert rules, the dashboard
k8s/jobs/                     create-tenant, add-member: one-off Jobs, applied by hand (scripts/first-admin.sh)
scripts/                      apply-all, teardown, cost-estimate, cost-guardian, github-setup, github-ci-secrets,
                              first-admin, smoke-test, ui, leftovers
docs/                         the architecture, the notes, the check questions, the app's history
```

## Run it on AWS, step by step

> Run end to end in the live test (phase H) and corrected where it was wrong. Steps 0-3 and the cost guardian are the
> template's; its README has the longer version:
> [eks-platform-template, "Step by step"](https://github.com/SziNo/eks-platform-template#step-by-step-on-your-aws-account).

### 0. What you need

- An AWS account with an administrator identity (never the root user), a GitHub account, and **your own copy** of
  this repository (the CI, the deploy bot and Argo CD trust only your copy).
- Terraform 1.16, AWS CLI v2, kubectl 1.37, Helm 3, the GitHub CLI, jq, curl, openssl, git; Docker only for the app's
  tests.
- **Cost** while it runs: **about 0.41 USD per hour** (`./scripts/cost-estimate.sh --app-nodes 1`), about 10 USD for
  a day forgotten. The live test's bill: **1.33 USD** for 2.2 hours with a load test (0.40 an hour, plus 0.44 once for
  the images through the NAT). Always finish with step 9.

### 1. Log in, your copy, your values

```bash
aws sts get-caller-identity && gh auth status
gh repo fork SziNo/timeledger-cloud-native --clone --default-branch-only && cd timeledger-cloud-native
gh api "repos/$(gh api user --jq .login)/timeledger-cloud-native" --jq '"repo:\(.owner.login)@\(.owner.id)/\(.name)@\(.id)"'
for root in bootstrap account infra platform app; do
  cp terraform/$root/terraform.tfvars.example terraform/$root/terraform.tfvars
done
```

The `gh api` line prints your copy's OIDC subject: `github_oidc_subject_prefix` in `infra` **and** `app`. Every value is
explained in the `.example` files; this project's settings: `az_count = 2`, `single_nat_gateway = true`,
**`ecr_repositories = []`** (the image is on GHCR), the Gateway `scheme = "internal"`, `enable_observability = true`,
**`enable_gitops = true`** with `repo_url` = your copy. In `k8s/apps/timeledger` and `k8s/jobs/*`, the image name
`ghcr.io/szino/...` becomes your own (lowercase).

### 2. Repository settings and the deploy bot (once)

```bash
./scripts/github-setup.sh
```

The ruleset with the required checks, the `production` environment, squash merges and auto-merge. Then **the deploy
bot**, a GitHub App (the CI's own token cannot open a pull request that runs the checks): create it with the
pre-filled link below (Contents and Pull requests: read and write, no webhook, only on your account), install it
**only on your copy**, generate a private key.

```text
https://github.com/settings/apps/new?name=<you>-deploy-bot&url=https://github.com/<you>/timeledger-cloud-native&webhook_active=false&public=false&contents=write&pull_requests=write
```

```bash
gh variable set DEPLOY_BOT_CLIENT_ID --body "<the Client ID>"   # Iv...; from the App's page, not secret
gh secret set DEPLOY_BOT_PRIVATE_KEY < ~/Downloads/<you>-deploy-bot.*.private-key.pem && rm ~/Downloads/<you>-deploy-bot.*.private-key.pem
gh workflow run deploy-api.yml   # the first image; the bot's pull request writes its tag into git
```

A new GHCR package takes the repository's visibility: check that the cluster can pull it without logging in:
`docker logout ghcr.io; docker manifest inspect ghcr.io/<you>/timeledger-cloud-native/api:<sha>`.

### 3. The cost guardian, then the build

```bash
./scripts/cost-guardian.sh apply      # then confirm the subscription in the e-mail from AWS
./scripts/cost-estimate.sh --app-nodes 1
time ./scripts/apply-all.sh           # the infra alone took 14 minutes in the live test
```

`apply-all.sh` asks twice whether to connect GitHub: **no** the first time, **yes** the second (after the app root:
it then sets the frontend's values and `CI_AWS_ENABLED` in one go). It ends with a summary: the app's address
(`frontend_url`) and the commands for the passwords.

### 4. The GitOps deploy: check it

```bash
kubectl -n argocd get applications.argoproj.io           # timeledger: Synced, Healthy
kubectl -n timeledger get externalsecrets,jobs,pods -o wide
```

Expected: the three ExternalSecrets `SecretSynced`, the `bootstrap` and `migrate` Jobs `Complete`, 2 `api` pods on
two different nodes, `1/1`. **If an ExternalSecret says `SecretSyncedError`** (its secret got a value only after a
failed apply), External Secrets waits longer after every failure. `apply-all.sh` asks every ExternalSecret to read
again after the app root; if one still waits, ask it by hand, then Argo CD's next retry passes:

```bash
for es in $(kubectl -n timeledger get externalsecret -o name); do
  kubectl -n timeledger annotate "$es" force-sync="$(date +%s)" --overwrite
done
```

### 5. The first company, its admin, and the frontend

```bash
./scripts/first-admin.sh --email you@example.com --name "Your Name" --tenant "Example Ltd" --time-zone Europe/Budapest
gh workflow run deploy-frontend.yml   # approve it: Actions -> the run -> Review deployments -> production
```

`first-admin.sh` runs the two one-off Jobs (the company, then you as its admin), makes your Cognito account with the
tenant and a permanent password, deletes the ConfigMaps that held your name and e-mail address, and prints the
address and the password once. Open the address and sign in: the header shows your name, the company and `admin`.
The browser's console must show no CSP error.

### 6. The checks of the live test

The full list, with what each point showed: the notes, "Phase H, the checklist, point by point". The quick ones:

| Check                   | Command                                                                                                                 | Expected                                                         |
| ----------------------- | ----------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------- |
| the security headers    | `curl -sI "$URL/" \| grep -iE '^(content-security-policy\|strict-transport-security\|cache-control)'`                   | the CSP with both Cognito origins, HSTS, `no-cache` on the index |
| no token, no data       | `curl -s -o /dev/null -w '%{http_code}\n' "$URL/api/me"`                                                                | `401`, with the same headers                                     |
| the running version     | `curl -s "$URL/api/version"`                                                                                            | the commit of the tag in git                                     |
| the client IP           | `curl -s "$URL/api/me" > /dev/null; kubectl -n timeledger logs -l app.kubernetes.io/name=api --since=1m \| grep api/me` | `"ip"` = your public address, not `10.0.x.x`                     |
| the API's spread        | `kubectl -n timeledger get pods -o wide`                                                                                | two pods, two nodes                                              |
| the tenant in the token | decode your access token locally (the browser's network tab, `oauth2/token`)                                            | `tenant_id`, `email`, `email_verified: true` (a boolean)         |

`URL=$(terraform -chdir=terraform/app output -raw frontend_url)` first. `./scripts/ui.sh urls` lists every address,
`./scripts/ui.sh grafana` opens Grafana with its password. By hand (user `admin`):

```bash
terraform -chdir=terraform/platform output -raw grafana_admin_password; echo
kubectl -n monitoring port-forward svc/kube-prometheus-stack-grafana 3000:80   # Dashboards -> Timeledger
```

### 7. Optional: load, an alert, a deploy and a rollback

What the live test did, with its numbers in the notes ("Phase H"):

- **Load:** k6 in the cluster, 60 users for 4 minutes: 434,819 requests, 0 failed; the HPA 2 → 6, Karpenter 2 → 4
  apps nodes; back to 2 pods 10 minutes after the load, and to 2 nodes about 10 minutes after that. The load needs its **own** refresh token (a
  sign-in in a private window, closed at once), exchanged in k6's `setup()`: the app in the browser would use the same
  token first, and with rotation the second use is refused.
- **An alert:** about one request a second with a wrong token through CloudFront: `TimeledgerApiMostlyUnauthorized`
  goes Pending, then Firing 5 minutes later.
- **A deploy and a rollback:** a change in `apps/api`, merged: a new version in about 9 minutes, no error. Then a pull
  request with `git revert` of the bot's commit: the old version back in 3 minutes 22 seconds, no image build.

### 8. Passwords

Each build makes new ones; none is in git or in your files:

| For          | Where                                                                                                  |
| ------------ | ------------------------------------------------------------------------------------------------------ |
| the app      | printed once by `first-admin.sh`; lost: `aws cognito-idp admin-set-user-password ... --permanent`      |
| Grafana      | `terraform -chdir=terraform/platform output -raw grafana_admin_password`                               |
| Argo CD      | `kubectl -n argocd get secret argocd-initial-admin-secret -o jsonpath='{.data.password}' \| base64 -d` |
| the database | nobody needs it: Terraform generated it write-only                                                     |

### 9. Destroy everything

```bash
./scripts/teardown.sh                 # 21m27s in the live test
./scripts/cost-guardian.sh destroy
./scripts/leftovers.sh                # every kind of resource asked directly: none everywhere
```

The teardown switches the GitHub CI off, deletes Argo CD's applications first (otherwise they would recreate what is
deleted next), then the app root (RDS, CloudFront and its VPC origin, Cognito, the secrets), Karpenter's nodes, the
Gateway, the platform, the infra and the state bucket, and checks what could still cost money. "The tagging API still
lists N resources" right after it is normal: that list forgets late. `leftovers.sh` asks every
service about its own resources: it says what is really left.

## When something goes wrong

| Symptom                                                        | Cause, fix                                                                                                                                                                        |
| -------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| an ExternalSecret `SecretSyncedError`, the sync keeps retrying | its secret got a value late and External Secrets backs off: step 4's force-sync                                                                                                   |
| a merged tag, but the old pods still run                       | Argo CD polls git every 3 minutes (no webhook: the cluster is closed): wait, or `kubectl -n argocd annotate application timeledger argocd.argoproj.io/refresh=normal --overwrite` |
| `invalid_grant` with a refresh token copied a minute ago       | rotation: the app in the browser used it first. A token for a script needs its own sign-in                                                                                        |
| the sign-in works, but the app says you are not a member       | the Cognito account and the member differ in e-mail, or `email_verified` is not `true`: `first-admin.sh` sets both                                                                |
| pods in `Error` while they stop                                | exit code 143 is a clean SIGTERM (Kubernetes calls any non-zero exit `Error`); only 137 would be a problem                                                                        |
| the Grafana login refused                                      | Grafana has its own password (step 8)                                                                                                                                             |
| the bot's pull request waits for ever                          | the App is not installed on the repository, or auto-merge is off (`github-setup.sh`)                                                                                              |

## What this project added to the earlier ones

The third project on the template, after [helpdesk-cloud-native](https://github.com/SziNo/helpdesk-cloud-native) and
[feedback-insights-cloud-native](https://github.com/SziNo/feedback-insights-cloud-native):

- **Sign-in by a managed identity provider** (Cognito), with the tenant in the access token, rotating refresh tokens
  and two Cognito origins in the CSP; the earlier apps had their own login.
- **Tenants kept apart by the database** (row-level security), and database roles made on RDS without a superuser by
  a Sync hook.
- **No ECR at all:** the template's infra with an empty `ecr_repositories`.
- **The platform tested further than before:** Karpenter past two nodes and its consolidation, the HPA under real
  load, an alert caused on purpose, a rollback by `git revert`, and a read-only check of every kind of resource after
  the teardown. What it found goes back into the template (the notes, "Phase H, what goes back into the template").

## The application

The app's own README files: [apps/api](apps/api/README.md) (commands, settings, sign-in, tests) and
[apps/frontend](apps/frontend/README.md). Its history: [docs/app-history.md](docs/app-history.md).

## The platform underneath

The cluster, Karpenter, the Gateway, observability, Argo CD, the CI and the scripts come from
[eks-platform-template](https://github.com/SziNo/eks-platform-template), where they are explained in one place.

## How it was built

The app: by **Claude Code** from a brief, in its own repository
([the record](https://github.com/SziNo/timeledger/blob/main/docs/claude-code-log.md)). The platform part: step by step
with Claude in a chat, every Terraform file typed by hand, every phase a pull request with its notes and check
questions ([docs/](docs/README.md)).

## License

[MIT](LICENSE)
