# Project notes: timeledger-cloud-native

The Timeledger application on the EKS platform: every step in order, each decision with its rejected alternatives,
how it works, and what came out. Every phase ends with "### The code, with its comments": the files it added, whole.

The platform's own decisions are in the template's
[notes.md](https://github.com/SziNo/eks-platform-template/blob/main/docs/notes.md); the application's are in
[timeledger](https://github.com/SziNo/timeledger/blob/main/docs/project-notes.md). This file is about putting the two
together.

---

## Phase 0: the repository

### What was done

- The repository `SziNo/timeledger-cloud-native` was created from the template (`gh repo create --template`), public,
  and cloned into `~/codecool/FutureProjects/`.
- Commits use the GitHub noreply address, set for this repository only (`git config user.email`), so no private
  address appears in the public history.
- **The template's learning material was removed from `docs/`** in the first pull request: the guides, `notes.md`,
  `eks-jogosultsagok.md`. `docs/README.md` became an index of this project's documents, with links to the template's
  material and to the application's repository.

### Why the learning material is not copied

| Option                                                    | Chosen? | Why                                                                                                    |
| --------------------------------------------------------- | ------- | ------------------------------------------------------------------------------------------------------ |
| **link the template's `docs/`, keep only this project's** | **yes** | the platform's material keeps changing; one copy is kept up to date, two copies drift apart            |
| keep the copy that came with the template                 | no      | the helpdesk project did this first and removed it at the end (its phase H): the same work, only later |

**A trap for later:** `git merge template/main` (the template's way of bringing its updates into a project) brings the
removed files back. After such a merge, run `git rm -r docs/guides docs/notes.md docs/eks-jogosultsagok.md` again
before the commit, or bring changes in with `git cherry-pick` instead.

### What this project starts from

- **The application:** [timeledger](https://github.com/SziNo/timeledger), built by Claude Code (an experiment) from a
  brief, phases A0 to A9: a multi-tenant time tracking SaaS (Angular, Java 25 / Spring Boot, PostgreSQL 18), the
  tenants kept apart in three layers (the JWT at the Gateway, the app's own check, PostgreSQL row-level security).
  Its [before-the-platform.md](https://github.com/SziNo/timeledger/blob/main/docs/before-the-platform.md) is the list
  of questions this project answers: RDS and the two database roles, Cognito, S3 and CloudFront with the security
  headers, the probes measured on a cold start, the resources.
- **The platform:** the template as it is on the day of the copy, with the lessons of the first two projects already
  in it (the ApplicationSet's sync `retry`, `restricted` project namespaces, dashboards from git, `pipefail` in the
  CI, `gitops.extra_denied_namespaces`).
- **The rule of the split:** the application repository is only the app; everything DevOps (the cloud, the IAM, the
  secrets, the deploy, the CDN, the security headers, Dependabot) is built here, by hand, in a chat.
- **`apps/` is self-contained** in the application repository (its phase A9): the compose file, the app's test
  scripts and every pinned image live under `apps/`, and a CI step fails on a path that points outside it. So the
  copy into this repository is one `git archive` of `apps/`, and so is every later update.

### The plan: an app with GitOps, what to consider

GitOps is on (`enable_gitops = true`), as in the Feedback Insights project. What follows from it, decided before the
code, so that each later phase starts from it:

| Topic                      | How it is handled here                                                                                                                                                                                                                                                             |
| -------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| who changes the cluster    | only Argo CD. The CI never talks to the cluster; it writes a commit (a bot's pull request with the new image tag). A rollback is a `git revert`                                                                                                                                    |
| the workflows              | `app-ci.yml`: the pull request checks (backend, frontend, image with its smoke test, the browser tests with compose), no AWS. `deploy-api.yml`: image to GHCR, then the bot's tag pull request. `deploy-frontend.yml`: the build to S3 and a CloudFront invalidation, through OIDC |
| no `paths:` filter         | on `app-ci.yml`: a required check that does not run leaves a pull request waiting for ever (the Feedback Insights lesson)                                                                                                                                                          |
| the migration              | an Argo CD Sync hook (wave -1) with the **owner** role's password; the app's pods run as the **app** role; two separate secrets. `bootstrap.sql` (the roles and the schema) runs once, as the RDS master user, outside Flyway                                                      |
| the frontend is not GitOps | it goes to S3. So the order matters: the backend change first (expand), the frontend only when the API it needs is live, the clean-up last (contract). The app's expand/contract rule is what makes this safe                                                                      |
| the security headers       | one file, `apps/frontend/security-headers.json`, read by Terraform for the CloudFront response headers policy (both behaviours: S3 and `/api/*`). A change of a header is a **Terraform apply**, not a frontend deploy                                                             |
| per-environment settings   | `config.json` of the frontend (the identity provider's addresses, the client) is written at deploy time, never built in                                                                                                                                                            |
| Dependabot                 | the application repository's own `dependabot.yml` is not copied (it is in `.github/`); this repository's covers `apps/` (maven, npm, docker)                                                                                                                                       |
| updates of the application | `git archive` of `apps/` from the application repository, and `docs/app-history.md` records which commit each copy came from                                                                                                                                                       |
| where the app's tools live | `apps/compose.yaml` and `apps/scripts/` (not `k8s/`: Argo CD turns every folder of `k8s/apps/` into an Application, so only Kubernetes manifests may go there; not the root `scripts/`: that holds the platform's own scripts, from the template)                                  |

---

## Phase A: the app in `apps/`

### What was done

- **The application was copied** from [timeledger](https://github.com/SziNo/timeledger) at commit `0114cbe` (its
  last one: the repository is closed), with `git archive` of `apps/`: 234 files, the file modes kept (the scripts and
  `mvnw` stay executable). Nothing in `apps/` was changed. `docs/app-history.md` records the copy.
- **`.github/workflows/app-ci.yml`**: the app's CI, its jobs renamed `app-*`: `app-backend`, `app-image`,
  `app-frontend`, `app-e2e`, `app-lint`. The five are required checks (`scripts/github-setup.sh`, `REQUIRED_CHECKS`),
  set on GitHub in phase B.
- **`.github/scripts/check-apps-self-contained.py`**: the app repository's check that nothing under `apps/` points
  outside it, run by `app-lint`.
- **`.github/dependabot.yml`**: the app's ecosystems (maven, docker, docker-compose, npm), copied from the app's file,
  which does not come along with `apps/`.
- **`.gitignore`, `.gitattributes`, `.prettierignore`, `.editorconfig`**: the app repository's rules that the
  template did not have.

### Why: the decisions

| Decision                            | Chosen                                                                   | Rejected, and why                                                                                                                                   |
| ----------------------------------- | ------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------- |
| how the app comes over              | `git archive` of `apps/` from one commit                                 | a copy of the folder: it would take untracked files too (builds, `node_modules`); a git submodule: two repositories to keep in step on every change |
| the job names                       | `app-*`                                                                  | the app's names (`backend`, `lint`): next to the platform's jobs, `lint` would be ambiguous                                                         |
| actionlint and zizmor in `app-lint` | left out                                                                 | twice: `terraform-pr.yml`'s `workflow-lint` already runs both on every workflow                                                                     |
| Prettier in `app-lint`              | `apps` and `docs` only                                                   | the whole repository: the template's own files are kept in the template's style, and a few of them would fail; they are the template's business     |
| the browser tests' traces           | uploaded as an artifact when a test fails (14 days)                      | nothing kept: the app repository's last run had one unexplained failure, and its trace was deleted with the run's folder                            |
| `.gitattributes`                    | `eol=lf` everywhere, `*.cmd` with CRLF                                   | none (the template has none): the app's tests compare generated files byte for byte, and a CRLF checkout on Windows would break them                |
| `.gitignore` of the app             | appended under its own heading, only the rules the template's file lacks | the app's file as it is: half of it repeats the template's rules                                                                                    |

### Checked before the pull request

- every one of the app's 234 files is tracked here: the template's ignore rules (`*.key`, `build/`, ...) hide none of
  them (`git ls-files apps` against the app's `git ls-tree`);
- `check-apps-self-contained.py`: 0 references outside `apps/`;
- actionlint (every workflow), shellcheck (the app's scripts), Prettier (`apps`, `docs`, the two changed YAML files).

The jobs themselves (Maven, Testcontainers, the image, the browser tests) run on GitHub's runners in this pull
request: the same commands as in the app repository, so the first run here is the check that nothing was lost.

---

## Phase B: the settings (tfvars), the repository settings, the cost

### What was done

- **The four tfvars** (`bootstrap`, `account`, `infra`, `platform`) were copied from the Feedback Insights project and
  changed with `sed`: `feedback-insights` → `timeledger` everywhere (project, cluster name, state bucket, the GitOps
  repository URL), and the OIDC subject prefix got this repository's id. The files are git-ignored: they hold the
  account id, the IP address allowed to reach the cluster's API and an e-mail address.
- **The versions** (Kubernetes, the charts, the node image) were compared with the template's `*.tfvars.example`:
  the same, so nothing older comes up than the template expects.
- **`scripts/github-setup.sh`** ran twice: in phase A without tfvars (the ruleset with the 9 required checks, the
  security features, the `production` environment), now again for the repository variables `AWS_REGION` and
  `PROJECT_NAME`. The merge settings (squash only, the branch deleted after the merge, auto-merge) were set by hand
  with `gh repo edit`: the template's script does not set them yet (a note for the next template round).

### Why: what differs from Feedback Insights, on purpose

| Setting                                      | Here                     | Feedback Insights | Why                                                                                                                                                                  |
| -------------------------------------------- | ------------------------ | ----------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ecr_repositories`                           | `[]`                     | `["api"]`         | the images go to GHCR, so no ECR is needed. It also tests the template's change from the second project: with no repositories, the CI role gets no `ecr-push` policy |
| `gitops.extra_denied_namespaces`             | `["external-secrets"]`   | (did not exist)   | the External Secrets operator is installed by this project's Terraform: no app folder may deploy into its namespace. Tests the new field                             |
| `enable_cost_ai_summary`, `bedrock_model_id` | `true`, Amazon Nova Lite | `false`           | tests the template's tighter Bedrock policy (the model only through the inference profile) live. Nova needs no use case form; the cost is cents                      |

The rest is the same as in Feedback Insights: two zones with one shared NAT (cheaper, a lab), GitOps and
observability on, Karpenter with spot nodes, an **internal** NLB for the Gateway (CloudFront reaches it through a VPC
origin, as in Feedback Insights: no public IPv4 address on the load balancer).

### What the template's open points get from this project

The template's notes list what was changed after the second project but not yet seen live. This project's live run
shows them: `ecr_repositories = []` with a real apply, `extra_denied_namespaces` in the AppProject, the AI cost
summary's new Bedrock policy, and later (phase E, the manifests) Karpenter starting a second node for `minDomains: 2`.

### The cost, before anything is built

`./scripts/cost-estimate.sh --app-nodes 2` (two spot nodes for the API and the web edge):

| Part                                            | USD per hour |
| ----------------------------------------------- | -----------: |
| EKS control plane                               |        0.100 |
| system nodes: 2 x t3.medium + disks             |        0.097 |
| Gateway: internal NLB                           |        0.025 |
| NAT gateway: 1 (+ its public IPv4)              |        0.053 |
| Karpenter: 2 spot nodes (observability, GitOps) |        0.074 |
| observability volumes: 20 GB gp3                |        0.002 |
| the apps: 2 spot nodes                          |        0.074 |
| **total while it runs**                         |    **0.425** |

Left running for a day it would be 10.20 USD; once per build, the images through the NAT add 0.19 to 0.43 USD. The
estimate does not yet count what this project adds in phase C (RDS PostgreSQL, Cognito, CloudFront, S3, Secrets
Manager): phase C adds those lines. Nothing is built until the live test; everything is torn down after it.
