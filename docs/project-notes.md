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

---

## Phase C1: the database and its secrets

### What was done

- **`terraform/app`**, the project's own root, next to the template's four. In C1: RDS PostgreSQL (`database.tf`),
  four secrets with fixed names (`secrets.tf`), the External Secrets operator and its `ClusterSecretStore`
  (`external-secrets.tf`, the `charts/cluster-secret-store` chart), the operator's Pod Identity role (`iam.tf`). C2
  adds Cognito, S3 and CloudFront to the same root.
- **`apps/api/db/bootstrap.sql` became safe to run again** and runs without superuser rights (below: the trap).
- **CI:** `terraform-pr.yml` validates the `app` root too.

Copied from Feedback Insights with the names changed: `providers.tf`, `cluster.tf`, `external-secrets.tf`, the chart,
`backend.hcl.example`, `backend_override.tf.example`. New: the files below.

### Why: the decisions

| Decision                 | Chosen                                                                       | Rejected, and why                                                                                                                                                  |
| ------------------------ | ---------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| PostgreSQL version       | **18** (major only, RDS keeps the minor current)                             | 19: RDS does not offer it yet (`describe-db-engine-versions` on 2026-12-25: 18.1 to 18.7). `18.7` pinned: a minor upgrade by AWS would show as drift in every plan |
| who runs `bootstrap.sql` | **a Job in the cluster before every sync** (phase E), as the master user     | Terraform: the database is private, a laptop cannot reach it. A Job made by Terraform: runs once, not GitOps. By hand from a temporary pod: not repeatable         |
| the master password      | **generated by Terraform, write-only**, in `timeledger/db-admin`             | `manage_master_user_password`: RDS would name the secret `rds!db-<uuid>`, and the ExternalSecret in git needs a fixed name (the Feedback Insights reason)          |
| how many secrets         | **one per identity** (admin, owner, app) + one for the settings              | one secret for all: the API would get the owner's and the master's password too, against the app's own rule (each process gets only its own)                       |
| the passwords' rotation  | raise `db_password_version`, apply; the next sync's bootstrap sets the roles | rebuilding the database: the roles live inside it, the secrets outside; the bootstrap Job keeps the two in step                                                    |
| the size                 | **`db.t4g.micro`**, `db_pool_size = 5`                                       | `db.t4g.small`: twice the price for connections not needed. 6 pods (the HPA's ceiling) x 5 + migrate + an administrator = 32, under micro's about 80               |
| TLS                      | `rds.force_ssl = 1` in our own parameter group; the app uses `verify-full`   | relying on the default (already on since PostgreSQL 15): a default can change; written down, it shows in the code                                                  |

### The trap: the bootstrap that worked everywhere but on RDS

The app repository's tests and its local compose run `bootstrap.sql` as the container's **superuser**. On RDS the
master user is **not** a superuser: it has `CREATEROLE` (and `rds_superuser`), nothing more. Tested here on a local
PostgreSQL 16 with a role like that (`CREATE ROLE master LOGIN CREATEROLE CREATEDB`), before any AWS run:

```text
psql:bootstrap.sql:54: ERROR:  must be able to SET ROLE "timeledger_owner"
```

Since PostgreSQL 16, a `CREATEROLE` user gets `ADMIN` on the roles it creates, but not `SET`, and
`CREATE SCHEMA ... AUTHORIZATION <role>` needs `SET`. The first fix showed a second rule:

```text
ERROR:  permission denied to alter role
DETAIL:  Only roles with the SUPERUSER attribute may change the SUPERUSER attribute.
```

A non-superuser may not even NAME `NOSUPERUSER`, `NOBYPASSRLS` or `NOREPLICATION` in `ALTER ROLE` (in `CREATE ROLE`
it may). The final script:

- creates a role only when it is missing (`\gexec` on a generated statement), with every attribute;
- sets the password (and the attributes a non-superuser may set) on every run: a rotated secret takes effect;
- takes `SET` on the owner role for the `CREATE SCHEMA` only, and gives it up right after (a superuser skips this);
- everything else was already safe to repeat (`REVOKE`, `GRANT`, `ALTER ROLE ... SET search_path`).

**Checked:** as the non-superuser and as a superuser, twice each, exit code 0; after the second run the old owner
password is refused and the new one works (`scram-sha-256`); the schema belongs to the owner, and the master is not
left with `SET` on it. **Not checked yet:** on RDS itself (phase E's Job, then the live test).

### Checked before the pull request

- every `.tf` file parses; `terraform fmt` and `terraform validate` run on your machine (below) and in CI;
- the bootstrap as above; the app's own tests (`app-backend`, `app-image`, the compose check) run it as a superuser
  in CI: the path that must keep working.

### The code, with its comments

The changed part of `apps/api/db/bootstrap.sql` (the checks of the environment variables above it are unchanged):

```sql
BEGIN;

-- The owner: owns the schema and the tables, runs Flyway. Row-level security is forced on its
-- tables, so it sees no tenant's rows without app.tenant_id either.
-- The app: no ownership, only the rights the migrations grant it table by table.
-- Created when missing (\gexec runs the generated statement; no row = nothing to run).
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION',
              :'owner_role')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'owner_role') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION',
              :'app_role')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'app_role') \gexec

-- Every run: the password from the environment (a rotation takes effect) and the attributes a
-- non-superuser may set. SUPERUSER, BYPASSRLS and REPLICATION are left out on purpose: only a
-- superuser may even name them in ALTER ROLE, and a non-superuser cannot grant them either.
ALTER ROLE :"owner_role" WITH LOGIN PASSWORD :'owner_password' NOCREATEROLE NOCREATEDB NOINHERIT;
ALTER ROLE :"app_role" WITH LOGIN PASSWORD :'app_password' NOCREATEROLE NOCREATEDB NOINHERIT;

-- Nobody but these two connects; nobody makes temporary tables.
REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO :"owner_role", :"app_role";

-- The public schema is closed: no one can create or use anything there.
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- The schema, owned by the owner role. Without superuser rights the administrator may create it
-- only if it may SET ROLE to the owner (PostgreSQL 16+). A CREATEROLE user gets ADMIN on the roles
-- it creates, but not SET: it takes SET for the CREATE SCHEMA and gives it up right after.
-- A superuser may always SET ROLE: nothing happens for it.
SELECT NOT pg_has_role(current_user, :'owner_role', 'SET') AS need_set \gset
\if :need_set
  SELECT format('GRANT %I TO CURRENT_USER WITH SET TRUE', :'owner_role') \gexec
  CREATE SCHEMA IF NOT EXISTS timeledger AUTHORIZATION :"owner_role";
  SELECT format('REVOKE SET OPTION FOR %I FROM CURRENT_USER', :'owner_role') \gexec
\else
  CREATE SCHEMA IF NOT EXISTS timeledger AUTHORIZATION :"owner_role";
\endif
GRANT USAGE ON SCHEMA timeledger TO :"app_role";

-- Unqualified names mean timeledger's tables, for both roles.
ALTER ROLE :"owner_role" SET search_path = timeledger;
ALTER ROLE :"app_role" SET search_path = timeledger;

COMMIT;
```

`terraform/app/database.tf`

```hcl
# ==========================================================================================
# The database: RDS PostgreSQL in the private subnets, reachable only from the cluster's pods, TLS only.
# The schema and the two app roles are not made here: apps/api/db/bootstrap.sql does that, run by a Job
# in the cluster (phase E) with the master user, because only the cluster can reach a private database.
# ==========================================================================================

# The subnets RDS may put the database in: the cluster's private subnets. RDS wants at least two
# zones even for a single-zone database, so that Multi-AZ can be switched on later.
resource "aws_db_subnet_group" "this" {
  name       = "${var.project_name}-db" # the subnet group's name in RDS
  subnet_ids = local.private_subnet_ids # cluster.tf: the private subnets of the cluster
}

# The database's firewall. No rules inside this block: each rule is a resource of its own below
# (the AWS provider's recommended way). Without an egress block Terraform also removes the
# default "allow all out" rule: a database only answers, it never opens a connection
# (security groups are stateful: the answer to an allowed connection is always let out).
resource "aws_security_group" "db" {
  name        = "${var.project_name}-db"                        # the security group's name
  description = "PostgreSQL, reachable only from the EKS nodes" # shown in the console
  vpc_id      = local.vpc_id                                    # cluster.tf: the cluster's VPC
}

# In: port 5432, only from the nodes' security group, so only from the pods (cluster.tf).
resource "aws_vpc_security_group_ingress_rule" "db_from_nodes" {
  security_group_id            = aws_security_group.db.id               # the rule belongs to the database's group
  description                  = "PostgreSQL from the EKS nodes (pods)" # shown in the console
  referenced_security_group_id = local.cluster_security_group_id        # the source: every node of the cluster
  ip_protocol                  = "tcp"                                  # PostgreSQL speaks TCP
  from_port                    = 5432                                   # PostgreSQL's port
  to_port                      = 5432                                   # one port, not a range
}

# The server's settings. Our own group, because the default group of RDS cannot be changed.
# rds.force_ssl is already ON in the PostgreSQL 15+ defaults: written down here so that TLS does not
# depend on a default that AWS could change.
resource "aws_db_parameter_group" "this" {
  name        = "${var.project_name}-postgres${var.db_engine_version}" # the parameter group's name
  family      = "postgres${var.db_engine_version}"                     # e.g. postgres18: must match the engine
  description = "PostgreSQL for the app: TLS required"                 # shown in the console

  # Every connection must use TLS: a password never crosses the network in plain text. The app connects
  # with TIMELEDGER_DB_SSLMODE=verify-full: it checks the certificate and the host name too (the RDS CA bundle).
  parameter {
    name  = "rds.force_ssl" # the RDS setting
    value = "1"             # 1 = ON: connections without TLS are refused
  }

  # A new family (an engine upgrade) needs a new group: the new one first, then the database moves to it.
  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_db_instance" "this" {
  identifier = "${var.project_name}-db" # the instance's name in RDS (and in its DNS name)

  engine                     = "postgres"                       # PostgreSQL Community on RDS
  engine_version             = var.db_engine_version            # the major version, e.g. 18: RDS picks the newest minor
  auto_minor_version_upgrade = true                             # and keeps the minor up to date (the maintenance window)
  instance_class             = var.db_instance_class            # e.g. db.t4g.micro
  parameter_group_name       = aws_db_parameter_group.this.name # TLS required (above)

  allocated_storage = var.db_allocated_storage_gb # the disk in GB
  storage_type      = "gp3"                       # general-purpose SSD: the cheapest that is not magnetic
  storage_encrypted = true                        # with the AWS-managed key (aws/rds): free, nothing to manage

  db_name  = "timeledger"       # the database the app uses (TIMELEDGER_DB_NAME)
  username = "timeledger_admin" # the master user: only the bootstrap Job uses it, never the app
  # The password: generated by Terraform (secrets.tf) as an ephemeral value and sent write-only, so it is
  # in no plan and no state. The same value goes into the secret timeledger/db-admin in the same apply.
  # Not manage_master_user_password: RDS would keep it in a secret with a random name (rds!db-<uuid>),
  # and the ExternalSecret in git (Argo CD) needs a fixed name without an account id in it (as in Feedback Insights).
  password_wo         = ephemeral.random_password.db_admin.result # write-only: sent to AWS, never stored
  password_wo_version = var.db_password_version                   # written only when this number changes

  db_subnet_group_name   = aws_db_subnet_group.this.name # the private subnets (above)
  vpc_security_group_ids = [aws_security_group.db.id]    # only the pods may connect (above)
  publicly_accessible    = false                         # no public IP: reachable only inside the VPC
  multi_az               = false                         # one zone (a lab). Production: true, a standby in another zone at twice the price

  backup_retention_period = 1 # automated backups for 1 day: free up to the size of the database

  # A lab, destroyed after every session: no final snapshot and no deletion protection.
  # Production: skip_final_snapshot = false, deletion_protection = true.
  skip_final_snapshot      = true  # no snapshot when it is destroyed
  deletion_protection      = false # terraform destroy may delete it
  delete_automated_backups = true  # its backups go with it

  apply_immediately = true # changes now, not in the next maintenance window
}
```

`terraform/app/secrets.tf`

```hcl
# ==========================================================================================
# The app's secrets in AWS Secrets Manager, under FIXED names: the ExternalSecrets in git (Argo CD)
# refer to them by name, so git holds no ARN and no account id. Terraform generates the passwords but
# NEVER keeps them: an ephemeral value goes through a write-only argument, so it is in no plan and no state.
#
# One secret per identity, so each process gets only its own (the app's rule, apps/api/README.md):
#
#   timeledger/db-admin   PGUSER, PGPASSWORD                                  only the bootstrap Job (the RDS master user)
#   timeledger/db-owner   TIMELEDGER_DB_OWNER_USER, TIMELEDGER_DB_OWNER_PASSWORD   only the migrate Job (runs Flyway)
#   timeledger/db-app     TIMELEDGER_DB_USER, TIMELEDGER_DB_PASSWORD          the API (migrate reads the user name only)
#   timeledger/config     TIMELEDGER_DB_HOST, _PORT, _NAME, _SSLMODE, _SSLROOTCERT, _POOLSIZE   not secret: everyone
# ==========================================================================================

locals {
  # The two roles bootstrap.sql creates. Fixed names: the migrations grant table rights to the app role by
  # this name (migrate's TIMELEDGER_DB_USER), and they are no secret.
  db_owner_role = "timeledger_owner"
  db_app_role   = "timeledger_app"

  # Where the pods find the RDS CA bundle (phase E mounts it there from a ConfigMap): the API and the Jobs
  # check the database's certificate against it (verify-full).
  rds_ca_path = "/etc/timeledger/rds-ca/global-bundle.pem"
}

# The three passwords: generated in the apply, forgotten right after it ("ephemeral").
# Letters and digits only: nothing to escape anywhere (a JDBC URL, a shell, the RDS rules on / @ " and spaces).
ephemeral "random_password" "db_admin" {
  length  = 40    # about 238 bits: far beyond guessing
  special = false # letters and digits only
}

ephemeral "random_password" "db_owner" {
  length  = 40
  special = false
}

ephemeral "random_password" "db_app" {
  length  = 40
  special = false
}

# ---------- timeledger/db-admin: the master user, for the bootstrap Job only ----------
resource "aws_secretsmanager_secret" "db_admin" {
  name        = "${var.project_name}/db-admin"                                # the fixed name the ExternalSecret uses
  description = "The RDS master user: only the bootstrap Job (roles, schema)" # shown in the console

  # A lab: deleted at once on destroy. The default 30-day recovery window would keep the name taken,
  # and the next build would fail ("a secret with this name is already scheduled for deletion").
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db_admin" {
  secret_id = aws_secretsmanager_secret.db_admin.id

  # psql's own variable names: the Job runs psql with them, nothing to map.
  secret_string_wo = jsonencode({
    PGUSER     = aws_db_instance.this.username             # timeledger_admin
    PGPASSWORD = ephemeral.random_password.db_admin.result # the SAME value as password_wo in database.tf
  })
  secret_string_wo_version = var.db_password_version # written only when this number changes (or on create)

  lifecycle {
    # Terraform cannot see a write-only value drift. If the database is rebuilt, it gets the password of
    # THAT apply: this version is rebuilt with it in the same apply, so the two can never differ.
    replace_triggered_by = [aws_db_instance.this.id]
  }
}

# ---------- timeledger/db-owner: the owner role, for the migrate Job only ----------
# No replace_triggered_by here: the role lives inside the database, and the bootstrap Job sets its password
# from this secret on every sync. A rebuilt database gets the role back with the same password.
resource "aws_secretsmanager_secret" "db_owner" {
  name                    = "${var.project_name}/db-owner"
  description             = "The owner role: only the migrate Job (Flyway)"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db_owner" {
  secret_id = aws_secretsmanager_secret.db_owner.id

  secret_string_wo = jsonencode({
    TIMELEDGER_DB_OWNER_USER     = local.db_owner_role
    TIMELEDGER_DB_OWNER_PASSWORD = ephemeral.random_password.db_owner.result
  })
  secret_string_wo_version = var.db_password_version # a rotation: raise it, apply, and the next sync's bootstrap sets it
}

# ---------- timeledger/db-app: the app role, for the API ----------
resource "aws_secretsmanager_secret" "db_app" {
  name                    = "${var.project_name}/db-app"
  description             = "The app role: the API (row-level security applies to it)"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db_app" {
  secret_id = aws_secretsmanager_secret.db_app.id

  secret_string_wo = jsonencode({
    TIMELEDGER_DB_USER     = local.db_app_role
    TIMELEDGER_DB_PASSWORD = ephemeral.random_password.db_app.result
  })
  secret_string_wo_version = var.db_password_version
}

# ---------- timeledger/config: the settings from Terraform ----------
# Not secret, but made here and specific to this build (the database's host name). External Secrets brings
# them into the pods like the secrets. C2 adds the identity provider's settings (TIMELEDGER_AUTH_*).
resource "aws_secretsmanager_secret" "config" {
  name                    = "${var.project_name}/config"
  description             = "The app's settings from Terraform (the database's address, TLS)"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "config" {
  secret_id = aws_secretsmanager_secret.config.id

  # A normal (not write-only) value: nothing secret, so it may be in the state, and Terraform updates it
  # whenever one of the values changes.
  secret_string = jsonencode({
    TIMELEDGER_DB_HOST        = aws_db_instance.this.address        # the database's private DNS name
    TIMELEDGER_DB_PORT        = tostring(aws_db_instance.this.port) # 5432, as text: environment variables are text
    TIMELEDGER_DB_NAME        = aws_db_instance.this.db_name        # timeledger
    TIMELEDGER_DB_SSLMODE     = "verify-full"                       # TLS, the certificate AND the host name checked
    TIMELEDGER_DB_SSLROOTCERT = local.rds_ca_path                   # the RDS CA bundle, mounted in phase E
    TIMELEDGER_DB_POOLSIZE    = tostring(var.db_pool_size)          # connections per API pod
  })
}
```

`terraform/app/iam.tf`

```hcl
# ==========================================================================================
# Who may do what for the app (C1): External Secrets (Pod Identity) reads the app's four secrets, nothing else.
# C2 adds the GitHub Actions role of the frontend deploy. No backend deploy role, as in Feedback Insights:
# with GitOps, Argo CD inside the cluster pulls the manifests from git, so nobody outside needs rights on it.
# ==========================================================================================

locals {
  # The app's namespace: the ApplicationSet makes it from the folder k8s/apps/<project> (phase E).
  app_namespace = var.project_name

  # Where External Secrets runs: external-secrets.tf installs it with exactly these names.
  # The association below gives the role to this ServiceAccount in this namespace.
  external_secrets_namespace       = "external-secrets"
  external_secrets_service_account = "external-secrets"
}

data "aws_iam_policy_document" "external_secrets" {
  # Read the app's four secrets (secrets.tf). Nothing else: not another project's, not the platform's.
  statement {
    sid     = "ReadTheAppSecrets"
    actions = ["secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"] # read only
    resources = [
      aws_secretsmanager_secret.db_admin.arn, # timeledger/db-admin
      aws_secretsmanager_secret.db_owner.arn, # timeledger/db-owner
      aws_secretsmanager_secret.db_app.arn,   # timeledger/db-app
      aws_secretsmanager_secret.config.arn,   # timeledger/config
    ]
  }
}

# The template's shared module: the Pod Identity trust, the role, the policy and the association.
module "external_secrets_role" {
  source = "../modules/pod-identity-role"

  name = "${var.project_name}-external-secrets" # the IAM role's name

  permissions = {
    policies = {
      read-secrets = data.aws_iam_policy_document.external_secrets.json # the policy above
    }
  }

  association = {
    cluster_name    = var.cluster_name
    namespace       = local.external_secrets_namespace
    service_account = local.external_secrets_service_account
  }
}
```

`terraform/app/variables.tf`

```hcl
# No defaults on purpose: every value comes from terraform.tfvars (like the other roots).

variable "project_name" {
  description = "Short project name (the same as in terraform/infra/)."
  type        = string

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{1,18}[a-z0-9]$", var.project_name)) # the same rule as in infra
    error_message = "project_name must be 3-20 chars: lowercase letters, digits and hyphens, starting with a letter."
  }
}

variable "owner" {
  description = "A short handle (not an e-mail): the Owner tag on every resource."
  type        = string

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{1,31}$", var.owner)) # no @: an e-mail address cannot slip in
    error_message = "owner must be 2-32 chars: lowercase letters, digits and hyphens, starting with a letter."
  }
}

variable "region" {
  description = "AWS region (the same as in terraform/infra/)."
  type        = string

  validation {
    condition     = can(regex("^[a-z]{2}(-[a-z]+)+-[0-9]$", var.region)) # e.g. eu-west-1
    error_message = "region must look like an AWS region, e.g. eu-west-1."
  }
}

variable "cluster_name" {
  description = "Name of the EKS cluster created by terraform/infra/ (infra: terraform output -raw cluster_name)."
  type        = string
}

# ---------- The database (RDS PostgreSQL) ----------
variable "db_instance_class" {
  description = "RDS instance class, e.g. db.t4g.micro (2 vCPU burstable, 1 GiB: enough for a lab)."
  type        = string
}

variable "db_engine_version" {
  description = "PostgreSQL MAJOR version, e.g. \"18\": RDS picks the newest minor and keeps it up to date."
  type        = string

  validation {
    condition     = can(regex("^[0-9]+$", var.db_engine_version)) # 18, not 18.7: the minor is updated automatically
    error_message = "db_engine_version must be a major version only, e.g. \"18\" (the minor is updated automatically)."
  }
}

variable "db_allocated_storage_gb" {
  description = "The database's disk in GB (gp3). 20 is the minimum of RDS gp3."
  type        = number

  validation {
    condition     = var.db_allocated_storage_gb >= 20 && var.db_allocated_storage_gb <= 100 # a lab: more only costs money
    error_message = "db_allocated_storage_gb must be 20-100 (a lab: more only costs money)."
  }
}

variable "db_pool_size" {
  description = "Database connections per API pod (TIMELEDGER_DB_POOLSIZE). At most 6 pods: 6 x this + the migrate Job + an administrator must stay under the instance's max_connections."
  type        = number

  validation {
    condition     = var.db_pool_size >= 1 && var.db_pool_size <= 20 # the app allows 1-100; db.t4g.micro has room for about 80
    error_message = "db_pool_size must be 1-20."
  }
}

# ---------- The secrets (secrets.tf) ----------
variable "db_password_version" {
  description = "Version of the three database passwords (master, owner, app): raise it by one to generate new ones."
  type        = number

  validation {
    condition     = var.db_password_version >= 1 && floor(var.db_password_version) == var.db_password_version # a whole number
    error_message = "db_password_version must be a whole number, 1 or more."
  }
}

# ---------- External Secrets ----------
variable "external_secrets_chart_version" {
  description = "Version of the external-secrets Helm chart (charts.external-secrets.io), e.g. 1.2.0."
  type        = string

  validation {
    condition     = can(regex("^[0-9]+\\.[0-9]+\\.[0-9]+$", var.external_secrets_chart_version)) # an exact version
    error_message = "external_secrets_chart_version must be an exact version like 1.2.0 (no range, no v)."
  }
}
```

`terraform/app/outputs.tf`

```hcl
# What the root made: the first check after an apply (terraform -chdir=terraform/app output).
# No secret here: the secrets' NAMES only, the values stay in Secrets Manager.

# ---------- The database ----------
output "db_host" {
  description = "The database's DNS name (it is also in the secret timeledger/config). Private: resolves only inside the VPC."
  value       = aws_db_instance.this.address
}

output "db_engine_version" {
  description = "The PostgreSQL version RDS runs (major.minor): compare with the pin in apps/compose.yaml."
  value       = aws_db_instance.this.engine_version_actual
}

# ---------- The secrets: their names (the ExternalSecrets in phase E use them) ----------
output "secret_names" {
  description = "The four secrets: aws secretsmanager get-secret-value --secret-id <name> shows a value (only for checking)."
  value = {
    db_admin = aws_secretsmanager_secret.db_admin.name
    db_owner = aws_secretsmanager_secret.db_owner.name
    db_app   = aws_secretsmanager_secret.db_app.name
    config   = aws_secretsmanager_secret.config.name
  }
}

# ---------- The roles ----------
output "external_secrets_role_arn" {
  description = "External Secrets' Pod Identity role (reads the four secrets)."
  value       = module.external_secrets_role.role_arn
}
```

---

## Phase C2: sign-in (Cognito), the frontend (S3 + CloudFront), the deploy role

### What was done

All in `terraform/app`, next to C1:

- **`identity.tf`:** a Cognito user pool (Essentials), the managed login pages on a Cognito domain, the frontend's app
  client (code flow + PKCE, no secret, rotating refresh tokens), and the **Pre Token Generation trigger** (a small
  Python Lambda, `lambda/pre_token_generation.py`) that puts the tenant, `email` and `email_verified` into the access
  token.
- **`frontend.tf`:** the private bucket, CloudFront with two origins (S3, and the Gateway's internal NLB through a VPC
  origin, `api.tf`), the SPA routing function, the **response headers policy made from the app's own
  `apps/frontend/security-headers.json`**, and **`config.json` written by Terraform**.
- **`iam.tf`:** the GitHub Actions role of the frontend deploy (phase F), which may not touch `config.json`.
- **`docs/architecture.md`** (new): what connects to what and where it runs, as diagrams: the big picture, the
  sign-in, the secrets. Updated with every later phase.
- **`secrets.tf`:** `timeledger/config` gets the `TIMELEDGER_AUTH_*` settings and `TIMELEDGER_TRUSTED_PROXIES`.
- **The app's docs** (`apps/frontend/README.md`, the `$comment` in `security-headers.json`, a comment in
  `scripts/security-headers.mjs`): CloudFront's policy is made by the platform from the same file.

Copied from Feedback Insights with the comments changed: `api.tf`, `functions/spa-routing.js`, most of
`frontend.tf`, the deploy role.

### Why: the decisions

| Decision                       | Chosen                                                                             | Rejected, and why                                                                                                                                                                             |
| ------------------------------ | ---------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| the tenant in the access token | **a Pre Token Generation trigger, event version 2**, on the **Essentials** tier    | version 1: changes only the ID token, and the API refuses ID tokens. Lite tier: has no version 2. Looking the tenant up by `sub` in the database: a hole in row-level security (the app's A3) |
| `custom:tenant_id`             | **immutable**: set when the user is created, never after                           | mutable, with the app client unable to write it: an administrator's API call could still move a user to another company's data. Someone in two companies gets two accounts                    |
| who makes accounts             | **administrators only** (`admin-create-user`, with the tenant)                     | self sign-up: an account without a tenant, which the API can only refuse                                                                                                                      |
| the sign-in pages              | **Cognito's managed login** (version 2), Cognito's own look                        | the classic hosted UI: the older pages. A sign-in page of our own: passwords would pass through our code                                                                                      |
| the security headers           | **Terraform reads `security-headers.json`** and fills `{identity-provider}` itself | `headers.json` from the generator, applied by CI: a second writer of the same CloudFront policy. Copied by hand, as in Feedback Insights: two places that drift apart                         |
| `{identity-provider}`          | **both Cognito origins**: the issuer and the sign-in domain                        | the issuer only (what the generator does): the token endpoint is on the second origin, so the browser's token request would be blocked by `connect-src`                                       |
| `config.json`                  | **written by Terraform** into the bucket, the deploy role may not change it        | written by the deploy workflow from Terraform's outputs: the workflow would need the state. Built into the app: one build per environment, against the app's rule (one build everywhere)      |
| token lifetimes                | **the same as Keycloak locally**: access 5 minutes, refresh 10 hours, rotated      | Cognito's defaults (access 60 minutes, refresh 30 days): a stolen token is good for much longer, and local tests would not show how the app behaves on AWS                                    |
| `TIMELEDGER_TRUSTED_PROXIES`   | **the VPC's range**                                                                | the app's default (every private range): wider than needed. Checked live in H: the client IP in the API's request log must be the browser's                                                   |
| the trigger's language         | **Python**, like the template's Lambdas                                            | Node.js: works as well, but a second language for one 20-line function                                                                                                                        |

### How it fits together (no cycle)

The app client needs CloudFront's address (its callback URL); CloudFront needs the headers policy; the policy needs
the Cognito domain (for `connect-src`); the domain needs the user pool. None of these needs the app client, so
Terraform builds them in this order: user pool → domain → headers policy → distribution → app client → `config.json`
and the managed login branding.

### The cost (my numbers, to check on the AWS pricing pages before the live test)

| Part                       | Price                                                                                         |
| -------------------------- | --------------------------------------------------------------------------------------------- |
| Cognito Essentials         | free up to 10,000 monthly active users (as far as I know: check), then about 0.015 USD a user |
| the Lambda trigger         | the free tier (a few calls per sign-in)                                                       |
| CloudFront, the VPC origin | the free tier; the VPC origin has no charge of its own                                        |
| S3                         | cents                                                                                         |

A lab with two or three test users stays at zero. The VPC origin takes 10–15 minutes to create and as long to delete:
the build and the teardown get that much longer.

### To check live (phase H)

- the access token has `tenant_id`, `email` and a boolean `email_verified` (decode one after signing in);
- **refresh token rotation:** the second use of an old refresh token fails, and the frontend keeps working across
  several renewals (5-minute access tokens);
- the browser's console shows no CSP violation during sign-in, renewal and sign-out;
- `curl -sI https://<distribution>/` and `/api/me` carry the headers; `/config.json` is Terraform's, not the local one;
- the API's request log has the browser's IP, not the Gateway's.

### The code, with its comments

`terraform/app/identity.tf`

```hcl
# ==========================================================================================
# Identity: a Cognito user pool, the frontend's app client, the sign-in pages, and the trigger that puts
# the tenant into the access token. Locally Keycloak does the same job (apps/api/dev/keycloak).
#
# The API checks (apps/api/README.md, "Sign-in"): the issuer, RS256, the client in `client_id` (Cognito's access
# tokens have no `azp`), a tenant claim that is a UUID, and for linking a member: `email` + `email_verified`.
# ==========================================================================================

locals {
  # The claim the trigger writes and the API reads (TIMELEDGER_AUTH_TENANT_CLAIM): one name, set here only.
  tenant_claim = "tenant_id"

  # The issuer: every token's `iss`, and the base of the discovery document and the keys (JWKS).
  # `endpoint` is the issuer without the scheme: cognito-idp.<region>.amazonaws.com/<pool id>.
  cognito_issuer = "https://${aws_cognito_user_pool.this.endpoint}"

  # The sign-in pages and the token endpoint (/oauth2/token): a second origin, on Cognito's own domain.
  cognito_domain_url = "https://${aws_cognito_user_pool_domain.this.domain}.auth.${var.region}.amazoncognito.com"

  # The browser calls both (discovery and keys at the issuer, tokens at the domain): the CSP's connect-src
  # gets both (frontend.tf). Origins only: no path in a CSP source.
  identity_origins = [
    "https://cognito-idp.${var.region}.amazonaws.com",
    local.cognito_domain_url,
  ]
}

# ---------- The user pool ----------
resource "aws_cognito_user_pool" "this" {
  name = var.project_name # shown in the console

  # Essentials: needed for the Pre Token Generation trigger's event version 2 (claims in the ACCESS token) and for
  # refresh token rotation. Lite has neither. Billed per monthly active user above the free tier (notes, C2).
  user_pool_tier = "ESSENTIALS"

  # A lab: destroy may delete it. Production: ACTIVE, so a wrong apply cannot delete every user.
  deletion_protection = "INACTIVE"

  # People sign in with their e-mail address, case ignored (Ada@Example.com = ada@example.com).
  username_attributes      = ["email"]
  auto_verified_attributes = ["email"] # Cognito sends a code to verify it
  username_configuration {
    case_sensitive = false
  }

  # No sign-up page: every user belongs to a tenant, so an administrator creates them, with the tenant set
  # (admin-create-user). Someone who found the sign-in page cannot make an account.
  admin_create_user_config {
    allow_admin_create_user_only = true
  }

  password_policy {
    minimum_length                   = 12 # length beats character rules; the rules below are Cognito's defaults
    require_lowercase                = true
    require_uppercase                = true
    require_numbers                  = true
    require_symbols                  = true
    temporary_password_validity_days = 3 # the first password from the administrator: changed at the first sign-in
  }

  # A second factor with an authenticator app, for whoever turns it on (no SMS: costs money and is weaker).
  mfa_configuration = "OPTIONAL"
  software_token_mfa_configuration {
    enabled = true
  }

  # A forgotten password: a code to the verified e-mail address.
  account_recovery_setting {
    recovery_mechanism {
      name     = "verified_email"
      priority = 1
    }
  }

  # A changed e-mail address counts only after its code is entered: until then the old one stays, verified.
  # Without this, a user could set someone else's address and look "verified" for it.
  user_attribute_update_settings {
    attributes_require_verification_before_update = ["email"]
  }

  # The tenant: custom:tenant_id. IMMUTABLE: set once, when the administrator creates the user, never changed after,
  # not even by an administrator (someone in two companies gets two accounts). A schema attribute can never be
  # changed or removed after the pool exists: a change here means a NEW pool (every user gone).
  schema {
    name                     = local.tenant_claim # Cognito adds the custom: prefix
    attribute_data_type      = "String"
    mutable                  = false
    developer_only_attribute = false
    required                 = false # custom attributes cannot be required

    string_attribute_constraints {
      min_length = 36 # a UUID with dashes, exactly (the API checks the format too)
      max_length = 36
    }
  }

  # The trigger, event version 2: it may change the ACCESS token (version 1: only the ID token).
  lambda_config {
    pre_token_generation_config {
      lambda_arn     = aws_lambda_function.pre_token.arn
      lambda_version = "V2_0"
    }
  }
}

# ---------- The sign-in pages: Cognito's managed login, on Cognito's own domain ----------
# The prefix must be unique in the region across every AWS account: a random suffix, kept in the state.
resource "random_id" "cognito_domain" {
  byte_length = 4 # 8 hexadecimal characters
}

resource "aws_cognito_user_pool_domain" "this" {
  domain       = "${var.project_name}-${random_id.cognito_domain.hex}" # https://<this>.auth.<region>.amazoncognito.com
  user_pool_id = aws_cognito_user_pool.this.id

  # 2: the newer "managed login" pages (version 1: the classic hosted UI). Version 2 shows nothing until a
  # branding exists for the client (below).
  managed_login_version = 2
}

# Cognito's default look: no colours or logo of our own to keep in the code.
resource "aws_cognito_managed_login_branding" "web" {
  user_pool_id                = aws_cognito_user_pool.this.id
  client_id                   = aws_cognito_user_pool_client.web.id
  use_cognito_provided_values = true
}

# ---------- The frontend's app client ----------
resource "aws_cognito_user_pool_client" "web" {
  name         = "${var.project_name}-web" # Keycloak's timeledger-web
  user_pool_id = aws_cognito_user_pool.this.id

  # A public client: the code runs in the browser, where a secret cannot be kept. PKCE protects the code instead
  # (the frontend always sends it: angular-auth-oidc-client, responseType 'code').
  generate_secret = false

  # The authorization code flow only (no implicit flow: tokens in the URL), on the managed login pages.
  allowed_oauth_flows_user_pool_client = true
  allowed_oauth_flows                  = ["code"]
  allowed_oauth_scopes                 = ["openid", "profile", "email"] # what the frontend asks for (auth.config.ts)
  supported_identity_providers         = ["COGNITO"]                    # the pool's own users, no Google or SAML

  # Where Cognito may send the browser back: the app's origin, exactly (redirectUrl = window.location.origin).
  # CloudFront's own address, so the client depends on the distribution, not the other way round.
  callback_urls = [local.frontend_url]
  logout_urls   = [local.frontend_url]

  # The app never sends passwords to Cognito's API itself (only the managed login pages do): only refreshing.
  explicit_auth_flows = ["ALLOW_REFRESH_TOKEN_AUTH"]

  # The same lifetimes as Keycloak locally: a 5-minute access token, renewed in the background.
  access_token_validity  = 5
  id_token_validity      = 5
  refresh_token_validity = 600 # 10 hours: a working day, then a new sign-in (Keycloak's default session)
  token_validity_units {
    access_token  = "minutes"
    id_token      = "minutes"
    refresh_token = "minutes"
  }

  # Rotation, as Keycloak does locally (revokeRefreshToken): every refresh returns a NEW refresh token and the old
  # one stops working. A stolen refresh token is good for one use, and that use shows (the owner's next refresh fails).
  refresh_token_rotation {
    feature                    = "ENABLED"
    retry_grace_period_seconds = 0 # the old token works not a second longer (Keycloak: refreshTokenMaxReuse 0)
  }

  enable_token_revocation       = true      # sign-out revokes the refresh token (/oauth2/revoke)
  prevent_user_existence_errors = "ENABLED" # a wrong e-mail and a wrong password get the same answer
}

# ---------- The trigger: Lambda ----------
data "archive_file" "pre_token" {
  type        = "zip"
  source_file = "${path.module}/lambda/pre_token_generation.py"  # one file, no dependencies
  output_path = "${path.module}/.build/pre_token_generation.zip" # git-ignored, made again by every plan
}

locals {
  pre_token_function_name = "${var.project_name}-pre-token-generation"
}

# Created by us, so it has a retention and goes away with destroy (Lambda would create one that stays forever).
resource "aws_cloudwatch_log_group" "pre_token" {
  name              = "/aws/lambda/${local.pre_token_function_name}"
  retention_in_days = 7
}

data "aws_iam_policy_document" "lambda_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "pre_token" {
  name               = local.pre_token_function_name
  assume_role_policy = data.aws_iam_policy_document.lambda_trust.json
}

# Only writing its own logs: the function calls no AWS service (not AWSLambdaBasicExecutionRole, which may create
# log groups anywhere).
data "aws_iam_policy_document" "pre_token_logs" {
  statement {
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.pre_token.arn}:*"]
  }
}

resource "aws_iam_role_policy" "pre_token_logs" {
  name   = "logs"
  role   = aws_iam_role.pre_token.id
  policy = data.aws_iam_policy_document.pre_token_logs.json
}

resource "aws_lambda_function" "pre_token" {
  function_name    = local.pre_token_function_name
  description      = "Cognito: the tenant, email and email_verified into the access token"
  role             = aws_iam_role.pre_token.arn
  runtime          = "python3.13"
  architectures    = ["arm64"] # Graviton: cheaper per second for the same small job
  handler          = "pre_token_generation.handler"
  filename         = data.archive_file.pre_token.output_path
  source_code_hash = data.archive_file.pre_token.output_base64sha256 # a code change means a new version
  memory_size      = 128
  timeout          = 3 # Cognito waits 5 seconds at most; the function needs milliseconds

  environment {
    variables = {
      TENANT_CLAIM = local.tenant_claim # the same name the API reads
    }
  }

  depends_on = [aws_cloudwatch_log_group.pre_token, aws_iam_role_policy.pre_token_logs]
}

# Cognito may call the function: only THIS user pool (without source_arn, any pool of any account could).
resource "aws_lambda_permission" "cognito" {
  statement_id  = "AllowCognito"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.pre_token.function_name
  principal     = "cognito-idp.amazonaws.com"
  source_arn    = aws_cognito_user_pool.this.arn
}
```

`terraform/app/lambda/pre_token_generation.py`

```python
"""Cognito Pre Token Generation trigger, event version 2 (V2_0): puts the tenant and the e-mail into the ACCESS token.

The API reads only access tokens (it refuses ID tokens), and Cognito puts custom attributes and email_verified only
into the ID token. This trigger copies three user attributes into the access token, at sign-in AND at every refresh:

  custom:tenant_id -> TENANT_CLAIM (tenant_id): the API's TIMELEDGER_AUTH_TENANT_CLAIM, the same name from Terraform
  email            -> email
  email_verified   -> email_verified, as a JSON boolean (Cognito keeps attributes as text: "true")

A user without a tenant gets no tenant claim: the API refuses such a token (401), so nothing is decided here.
No AWS calls, no dependencies: it only reads the event Cognito sends and answers within Cognito's 5 seconds.
"""

import os

TENANT_CLAIM = os.environ["TENANT_CLAIM"]  # set by Terraform (identity.tf): a missing value stops at the first call


def handler(event, context):
    attributes = event["request"]["userAttributes"]  # every attribute of the user, as text
    claims = {}

    tenant = attributes.get("custom:tenant_id")  # set once, by an administrator, when the user is created
    if tenant:
        claims[TENANT_CLAIM] = tenant

    if "email" in attributes:
        claims["email"] = attributes["email"]
    if "email_verified" in attributes:
        claims["email_verified"] = attributes["email_verified"] == "true"  # "true"/"false" -> true/false

    # Only the access token changes; the ID token stays as Cognito makes it.
    event["response"]["claimsAndScopeOverrideDetails"] = {
        "accessTokenGeneration": {"claimsToAddOrOverride": claims},
    }
    return event
```

`terraform/app/frontend.tf`

```hcl
# ==========================================================================================
# The frontend: the built Angular app (static files) in a private S3 bucket, served by CloudFront.
# Nobody reaches the bucket directly: only this CloudFront distribution may read it (OAC).
# The address is CloudFront's own: https://<id>.cloudfront.net (no domain of our own, no certificate to manage).
# ==========================================================================================

data "aws_caller_identity" "current" {} # this account's id: only for the bucket's unique name

locals {
  # The app's address: CloudFront's own domain. Cognito's app client sends the browser back here (identity.tf).
  frontend_url = "https://${aws_cloudfront_distribution.frontend.domain_name}"
}

# ---------- The bucket ----------
# Bucket names are global across all AWS accounts: the account ID and the region make it unique
# (the same pattern as the state bucket).
resource "aws_s3_bucket" "frontend" {
  bucket = "${var.project_name}-frontend-${data.aws_caller_identity.current.account_id}-${var.region}"

  # A lab: the files are only a build output (CI uploads them again), so destroy may empty the bucket.
  force_destroy = true
}

# All four switches on: no public ACL, no public bucket policy, whatever is written later.
resource "aws_s3_bucket_public_access_block" "frontend" {
  bucket = aws_s3_bucket.frontend.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# ACLs off: only the bucket policy decides who may read (the default for new buckets, written out).
resource "aws_s3_bucket_ownership_controls" "frontend" {
  bucket = aws_s3_bucket.frontend.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

# Encrypted with S3's own key (SSE-S3): free, and CloudFront can read it through OAC without a KMS key policy.
resource "aws_s3_bucket_server_side_encryption_configuration" "frontend" {
  bucket = aws_s3_bucket.frontend.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# ---------- Who may read it: only our distribution ----------
# Origin Access Control: CloudFront signs every request to S3 (SigV4), S3 checks the signature.
resource "aws_cloudfront_origin_access_control" "frontend" {
  name                              = "${var.project_name}-frontend"
  description                       = "CloudFront reads the frontend bucket"
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

data "aws_iam_policy_document" "frontend_bucket" {
  statement {
    sid       = "CloudFrontReadsTheFiles"
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.frontend.arn}/*"]

    principals {
      type        = "Service"
      identifiers = ["cloudfront.amazonaws.com"]
    }

    # Not any CloudFront distribution of any account: only this one.
    condition {
      test     = "StringEquals"
      variable = "AWS:SourceArn"
      values   = [aws_cloudfront_distribution.frontend.arn]
    }
  }
}

resource "aws_s3_bucket_policy" "frontend" {
  bucket = aws_s3_bucket.frontend.id
  policy = data.aws_iam_policy_document.frontend_bucket.json

  # The public access block first: with it, a policy that made the bucket public would be refused.
  depends_on = [aws_s3_bucket_public_access_block.frontend]
}

# ---------- The SPA routes ----------
resource "aws_cloudfront_function" "spa_routing" {
  name    = "${var.project_name}-spa-routing"
  runtime = "cloudfront-js-2.0"
  comment = "Angular routes without a file (/week) get index.html"
  publish = true
  code    = file("${path.module}/functions/spa-routing.js")
}

# ---------- The distribution ----------
# AWS's managed policies, looked up by name: caching for static files.
data "aws_cloudfront_cache_policy" "caching_optimized" {
  name = "Managed-CachingOptimized"
}

# ---------- The security headers: from the app's own file, apps/frontend/security-headers.json ----------
# One source for the local edge (nginx, made by apps/frontend/scripts/security-headers.mjs) and for CloudFront
# (made here). {identity-provider} becomes BOTH Cognito origins (identity.tf): the issuer and the sign-in domain.
locals {
  security_headers = jsondecode(file("${path.module}/../../apps/frontend/security-headers.json"))

  # "directive source source": a placeholder becomes its list of origins. Terraform walks a map in key order,
  # so the directives come sorted, not in the file's order: the order of CSP directives does not matter.
  csp_directives = [
    for directive, sources in local.security_headers.contentSecurityPolicy : join(" ", concat(
      [directive],
      flatten([for source in sources : source == "{identity-provider}" ? local.identity_origins : [source]]),
    ))
  ]
  content_security_policy = join("; ", local.csp_directives)

  # The other headers. CloudFront has a field of its own for each security header (a custom header may not
  # carry one), so the values are taken apart here, and the checks below stop on anything not understood.
  other_headers = local.security_headers.headers
  hsts          = local.other_headers["Strict-Transport-Security"] # max-age=<seconds>; includeSubDomains
  known_headers = ["Permissions-Policy", "Referrer-Policy", "Strict-Transport-Security", "X-Content-Type-Options"]
}

resource "aws_cloudfront_response_headers_policy" "security" {
  name    = "${var.project_name}-security-headers"                               # the policy's name in CloudFront
  comment = "From apps/frontend/security-headers.json: CSP, HSTS, nosniff, more" # shown in the console

  security_headers_config {
    # What the browser may load and from where. The most important XSS defence.
    content_security_policy {
      content_security_policy = local.content_security_policy
      override                = true # replaces the header if the origin (the API) sent one
    }

    # HTTPS only (HSTS), as long as the file says. No preload: decided when the app has its own domain.
    strict_transport_security {
      access_control_max_age_sec = tonumber(regex("max-age=([0-9]+)", local.hsts)[0])
      include_subdomains         = strcontains(local.hsts, "includeSubDomains")
      preload                    = strcontains(local.hsts, "preload")
      override                   = true
    }

    # The browser must not guess a file's type: a text file is never run as a script.
    content_type_options {
      override = true # X-Content-Type-Options: nosniff (the only value; checked below)
    }

    # What other sites learn in the Referer header.
    referrer_policy {
      referrer_policy = local.other_headers["Referrer-Policy"] # no-referrer: nothing at all
      override        = true
    }
  }

  # Not a security header to CloudFront: a custom header.
  custom_headers_config {
    items {
      header   = "Permissions-Policy" # the browser features the app never uses: camera, microphone, ...
      value    = local.other_headers["Permissions-Policy"]
      override = true
    }
  }

  lifecycle {
    # The generator's rule: stop on anything not understood rather than serve a weaker policy.
    precondition {
      condition     = toset(keys(local.other_headers)) == toset(local.known_headers)
      error_message = "security-headers.json has a header this policy does not map (or misses one): change frontend.tf with it."
    }
    precondition {
      condition     = !strcontains(local.content_security_policy, "{")
      error_message = "The CSP still has a {placeholder} after filling in {identity-provider}: frontend.tf does not know it."
    }
    precondition {
      condition     = can(regex("^max-age=[0-9]+(; includeSubDomains)?(; preload)?$", local.hsts))
      error_message = "Strict-Transport-Security in security-headers.json has a form frontend.tf does not understand."
    }
    precondition {
      condition     = local.other_headers["X-Content-Type-Options"] == "nosniff"
      error_message = "X-Content-Type-Options can only be nosniff in CloudFront."
    }
  }
}

# ---------- config.json: the environment's settings for the one build ----------
# The build reads /config.json at start (apps/frontend/src/app/auth/auth.config.ts): the issuer and the client id.
# Terraform knows both, so Terraform writes it. The deploy workflow (phase F) uploads the build WITHOUT its own
# config.json (that one points to the local Keycloak) and may not touch this one (iam.tf).
resource "aws_s3_object" "config" {
  bucket       = aws_s3_bucket.frontend.id
  key          = "config.json"
  content_type = "application/json"

  # Read again on every start: a new client id must not wait for a cache to expire.
  cache_control = "no-cache"

  content = jsonencode({
    authority = local.cognito_issuer                # the issuer: discovery at <authority>/.well-known/openid-configuration
    clientId  = aws_cognito_user_pool_client.web.id # the app client (identity.tf)
  })
}

resource "aws_cloudfront_distribution" "frontend" {
  enabled = true
  # The name shown in the console's list of distributions.
  comment = "${var.project_name}: frontend (S3) and API (Gateway)"
  # What https://<id>.cloudfront.net/ (no path) returns.
  default_root_object = "index.html"
  # Edge locations in Europe and North America only: the cheapest price class.
  price_class = "PriceClass_100"
  # HTTP/2 and HTTP/3 (QUIC) to the browsers: fewer round trips. And answers on IPv6 too, at no extra cost.
  http_version    = "http2and3"
  is_ipv6_enabled = true

  # ---------- Where the files come from: an "origin" (the second one below: the Gateway) ----------
  origin {
    # Our own label: the behaviors below refer to the origin by it.
    origin_id = "frontend-s3"
    # The bucket's address in its region.
    domain_name = aws_s3_bucket.frontend.bucket_regional_domain_name
    # Sign every request to the bucket (the OAC above): this is what the bucket policy lets in.
    origin_access_control_id = aws_cloudfront_origin_access_control.frontend.id
  }

  # The second origin: the platform's Gateway through the VPC origin (api.tf).
  origin {
    # Our own label: the /api/* behavior below refers to the origin by it.
    origin_id = "gateway-nlb"
    # The NLB's DNS name. It is private, but CloudFront resolves it inside the VPC.
    domain_name = data.aws_lb.gateway.dns_name

    vpc_origin_config {
      vpc_origin_id = aws_cloudfront_vpc_origin.gateway.id
    }
  }

  # ---------- What to do with a request: a "behavior" (this one: every path; /api/* is below) ----------
  default_cache_behavior {
    # Send the request to the origin above.
    target_origin_id = "frontend-s3"
    # http:// gets a 301 redirect to https://.
    viewer_protocol_policy = "redirect-to-https"
    # Read only: static files take no POST or DELETE. Both methods are cached at the edge.
    # The hashed files (main-<hash>.js) may stay long; index.html and config.json say no-cache (config.json: above; index.html: the deploy, phase F).
    allowed_methods = ["GET", "HEAD"]
    cached_methods  = ["GET", "HEAD"]
    # gzip / brotli for the browsers that accept it: smaller JS and CSS.
    compress = true

    # How long an edge location keeps a file, and what the cache key is (AWS-managed: the path only).
    cache_policy_id = data.aws_cloudfront_cache_policy.caching_optimized.id
    # Headers added to every answer: CSP, HSTS, X-Content-Type-Options, X-Frame-Options, Referrer-Policy...
    response_headers_policy_id = aws_cloudfront_response_headers_policy.security.id

    # Runs before the cache is even checked: /week becomes /index.html (functions/spa-routing.js).
    function_association {
      event_type   = "viewer-request"
      function_arn = aws_cloudfront_function.spa_routing.arn
    }
  }

  # ---------- /api/*: to the backend (the API serves only /api/* on 8080; 8081 with /healthz, /readyz, /metrics stays inside the cluster) ----------
  # An ordered behavior is checked before the default one: /api/* goes here, everything else to S3.
  ordered_cache_behavior {
    path_pattern     = "/api/*"
    target_origin_id = "gateway-nlb"
    # https-only, not redirect-to-https: a 301 for a POST would make the browser send it again as a GET.
    viewer_protocol_policy = "https-only"
    # Every method: the API writes (POST, PATCH, DELETE). Only GET and HEAD could be cached at all.
    allowed_methods = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
    cached_methods  = ["GET", "HEAD"]
    compress        = true

    # Nothing cached: the answers belong to the logged-in user (api.tf).
    cache_policy_id = data.aws_cloudfront_cache_policy.caching_disabled.id
    # The whole request passed on: Host, Authorization, cookies, query strings (api.tf).
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer.id
    # The same security headers as the frontend's answers.
    response_headers_policy_id = aws_cloudfront_response_headers_policy.security.id
  }

  # A required block: no country is blocked.
  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  # CloudFront's own certificate for *.cloudfront.net: no domain, no ACM certificate.
  viewer_certificate {
    cloudfront_default_certificate = true
  }
}
```

`terraform/app/iam.tf`

```hcl
# ==========================================================================================
# Who may do what for the app:
#   - GitHub Actions, frontend: upload the built files to the bucket and refresh CloudFront's cache (C2).
#   - External Secrets (Pod Identity): read the app's four secrets, nothing else (C1).
# The Cognito trigger's own role is next to it (identity.tf). No backend deploy role, as in Feedback Insights:
# with GitOps, Argo CD inside the cluster pulls the manifests from git, so nobody outside needs rights on it.
# ==========================================================================================

# ---------- GitHub Actions: who may assume the deploy roles ----------
# The GitHub OIDC provider: one per AWS account, created earlier (infra: create_github_oidc_provider). Only looked up.
data "aws_iam_openid_connect_provider" "github" {
  url = "https://token.actions.githubusercontent.com"
}

# The trust policy of the deploy role: a GitHub token, for THIS repository, from a job that runs in the
# production environment. That environment only allows main and needs my approval (github-setup.sh).
data "aws_iam_policy_document" "github_deploy_trust" {
  statement {
    # An outside identity (GitHub) with a token, not an AWS user or service.
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"                                       # an identity provider, not an AWS account
      identifiers = [data.aws_iam_openid_connect_provider.github.arn] # GitHub's
    }

    # The token is meant for AWS STS.
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }

    # Which repository and which situation. With a GitHub environment, `sub` ends in :environment:<name>.
    # Without this condition, ANY repository on GitHub could assume the role.
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["${var.github_oidc_subject_prefix}:environment:${var.github_environment}"]
    }
  }
}

# ---------- GitHub Actions: the frontend upload ----------
resource "aws_iam_role" "github_frontend" {
  name               = "${var.project_name}-gha-frontend"                    # the role's name
  assume_role_policy = data.aws_iam_policy_document.github_deploy_trust.json # only this repo's production jobs
}

data "aws_iam_policy_document" "github_frontend" {
  # aws s3 sync lists the bucket to see what is already there (and what to delete with --delete).
  statement {
    sid       = "ListTheBucket"
    actions   = ["s3:ListBucket"]
    resources = [aws_s3_bucket.frontend.arn] # the bucket itself: listing is a bucket action
  }

  # Upload and delete files: only in this bucket.
  statement {
    sid       = "WriteTheFiles"
    actions   = ["s3:PutObject", "s3:DeleteObject"]
    resources = ["${aws_s3_bucket.frontend.arn}/*"] # the objects in it: /* after the bucket's ARN
  }

  # config.json is Terraform's (frontend.tf): the deploy may neither overwrite nor delete it, even by mistake
  # (an `aws s3 sync --delete` without the --exclude). An explicit Deny wins over the Allow above.
  statement {
    sid       = "NotTheConfig"
    effect    = "Deny"
    actions   = ["s3:PutObject", "s3:DeleteObject"]
    resources = ["${aws_s3_bucket.frontend.arn}/config.json"]
  }

  # After an upload: tell CloudFront to drop its cached index.html (and wait until it did).
  statement {
    sid       = "RefreshTheCache"
    actions   = ["cloudfront:CreateInvalidation", "cloudfront:GetInvalidation"]
    resources = [aws_cloudfront_distribution.frontend.arn] # this distribution only
  }
}

# An inline policy: it belongs to this one role and is deleted with it (like the template's ecr-push).
resource "aws_iam_role_policy" "github_frontend" {
  name   = "frontend-deploy"
  role   = aws_iam_role.github_frontend.id
  policy = data.aws_iam_policy_document.github_frontend.json
}

# ---------- External Secrets: read the app's secrets (Pod Identity) ----------
locals {
  # The app's namespace: the ApplicationSet makes it from the folder k8s/apps/<project> (phase E).
  app_namespace = var.project_name

  # Where External Secrets runs: external-secrets.tf installs it with exactly these names.
  # The association below gives the role to this ServiceAccount in this namespace.
  external_secrets_namespace       = "external-secrets"
  external_secrets_service_account = "external-secrets"
}

data "aws_iam_policy_document" "external_secrets" {
  # Read the app's four secrets (secrets.tf). Nothing else: not another project's, not the platform's.
  statement {
    sid     = "ReadTheAppSecrets"
    actions = ["secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"] # read only
    resources = [
      aws_secretsmanager_secret.db_admin.arn, # timeledger/db-admin
      aws_secretsmanager_secret.db_owner.arn, # timeledger/db-owner
      aws_secretsmanager_secret.db_app.arn,   # timeledger/db-app
      aws_secretsmanager_secret.config.arn,   # timeledger/config
    ]
  }
}

# The template's shared module: the Pod Identity trust, the role, the policy and the association.
module "external_secrets_role" {
  source = "../modules/pod-identity-role"

  name = "${var.project_name}-external-secrets" # the IAM role's name

  permissions = {
    policies = {
      read-secrets = data.aws_iam_policy_document.external_secrets.json # the policy above
    }
  }

  association = {
    cluster_name    = var.cluster_name
    namespace       = local.external_secrets_namespace
    service_account = local.external_secrets_service_account
  }
}
```

`terraform/app/secrets.tf`

```hcl
# ==========================================================================================
# The app's secrets in AWS Secrets Manager, under FIXED names: the ExternalSecrets in git (Argo CD)
# refer to them by name, so git holds no ARN and no account id. Terraform generates the passwords but
# NEVER keeps them: an ephemeral value goes through a write-only argument, so it is in no plan and no state.
#
# One secret per identity, so each process gets only its own (the app's rule, apps/api/README.md):
#
#   timeledger/db-admin   PGUSER, PGPASSWORD                                  only the bootstrap Job (the RDS master user)
#   timeledger/db-owner   TIMELEDGER_DB_OWNER_USER, TIMELEDGER_DB_OWNER_PASSWORD   only the migrate Job (runs Flyway)
#   timeledger/db-app     TIMELEDGER_DB_USER, TIMELEDGER_DB_PASSWORD          the API (migrate reads the user name only)
#   timeledger/config     TIMELEDGER_DB_* (address, TLS, pool), TIMELEDGER_AUTH_*, TIMELEDGER_TRUSTED_PROXIES   not secret
# ==========================================================================================

locals {
  # The two roles bootstrap.sql creates. Fixed names: the migrations grant table rights to the app role by
  # this name (migrate's TIMELEDGER_DB_USER), and they are no secret.
  db_owner_role = "timeledger_owner"
  db_app_role   = "timeledger_app"

  # Where the pods find the RDS CA bundle (phase E mounts it there from a ConfigMap): the API and the Jobs
  # check the database's certificate against it (verify-full).
  rds_ca_path = "/etc/timeledger/rds-ca/global-bundle.pem"
}

# The three passwords: generated in the apply, forgotten right after it ("ephemeral").
# Letters and digits only: nothing to escape anywhere (a JDBC URL, a shell, the RDS rules on / @ " and spaces).
ephemeral "random_password" "db_admin" {
  length  = 40    # about 238 bits: far beyond guessing
  special = false # letters and digits only
}

ephemeral "random_password" "db_owner" {
  length  = 40
  special = false
}

ephemeral "random_password" "db_app" {
  length  = 40
  special = false
}

# ---------- timeledger/db-admin: the master user, for the bootstrap Job only ----------
resource "aws_secretsmanager_secret" "db_admin" {
  name        = "${var.project_name}/db-admin"                                # the fixed name the ExternalSecret uses
  description = "The RDS master user: only the bootstrap Job (roles, schema)" # shown in the console

  # A lab: deleted at once on destroy. The default 30-day recovery window would keep the name taken,
  # and the next build would fail ("a secret with this name is already scheduled for deletion").
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db_admin" {
  secret_id = aws_secretsmanager_secret.db_admin.id

  # psql's own variable names: the Job runs psql with them, nothing to map.
  secret_string_wo = jsonencode({
    PGUSER     = aws_db_instance.this.username             # timeledger_admin
    PGPASSWORD = ephemeral.random_password.db_admin.result # the SAME value as password_wo in database.tf
  })
  secret_string_wo_version = var.db_password_version # written only when this number changes (or on create)

  lifecycle {
    # Terraform cannot see a write-only value drift. If the database is rebuilt, it gets the password of
    # THAT apply: this version is rebuilt with it in the same apply, so the two can never differ.
    replace_triggered_by = [aws_db_instance.this.id]
  }
}

# ---------- timeledger/db-owner: the owner role, for the migrate Job only ----------
# No replace_triggered_by here: the role lives inside the database, and the bootstrap Job sets its password
# from this secret on every sync. A rebuilt database gets the role back with the same password.
resource "aws_secretsmanager_secret" "db_owner" {
  name                    = "${var.project_name}/db-owner"
  description             = "The owner role: only the migrate Job (Flyway)"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db_owner" {
  secret_id = aws_secretsmanager_secret.db_owner.id

  secret_string_wo = jsonencode({
    TIMELEDGER_DB_OWNER_USER     = local.db_owner_role
    TIMELEDGER_DB_OWNER_PASSWORD = ephemeral.random_password.db_owner.result
  })
  secret_string_wo_version = var.db_password_version # a rotation: raise it, apply, and the next sync's bootstrap sets it
}

# ---------- timeledger/db-app: the app role, for the API ----------
resource "aws_secretsmanager_secret" "db_app" {
  name                    = "${var.project_name}/db-app"
  description             = "The app role: the API (row-level security applies to it)"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db_app" {
  secret_id = aws_secretsmanager_secret.db_app.id

  secret_string_wo = jsonencode({
    TIMELEDGER_DB_USER     = local.db_app_role
    TIMELEDGER_DB_PASSWORD = ephemeral.random_password.db_app.result
  })
  secret_string_wo_version = var.db_password_version
}

# ---------- timeledger/config: the settings from Terraform ----------
# Not secret, but made here and specific to this build (the database's host name, the user pool's id). External
# Secrets brings them into the pods like the secrets. Each ExternalSecret takes only the keys its process needs
# (phase E): the TIMELEDGER_AUTH_* settings only the API.
resource "aws_secretsmanager_secret" "config" {
  name                    = "${var.project_name}/config"
  description             = "The app's settings from Terraform (the database's address, TLS)"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "config" {
  secret_id = aws_secretsmanager_secret.config.id

  # A normal (not write-only) value: nothing secret, so it may be in the state, and Terraform updates it
  # whenever one of the values changes.
  secret_string = jsonencode({
    TIMELEDGER_DB_HOST        = aws_db_instance.this.address        # the database's private DNS name
    TIMELEDGER_DB_PORT        = tostring(aws_db_instance.this.port) # 5432, as text: environment variables are text
    TIMELEDGER_DB_NAME        = aws_db_instance.this.db_name        # timeledger
    TIMELEDGER_DB_SSLMODE     = "verify-full"                       # TLS, the certificate AND the host name checked
    TIMELEDGER_DB_SSLROOTCERT = local.rds_ca_path                   # the RDS CA bundle, mounted in phase E
    TIMELEDGER_DB_POOLSIZE    = tostring(var.db_pool_size)          # connections per API pod

    # The identity provider (identity.tf): the API checks every token against these.
    TIMELEDGER_AUTH_ISSUER       = local.cognito_issuer                            # the exact `iss`
    TIMELEDGER_AUTH_JWKS_URI     = "${local.cognito_issuer}/.well-known/jwks.json" # the public keys
    TIMELEDGER_AUTH_CLIENT_ID    = aws_cognito_user_pool_client.web.id             # tokens of other clients are refused
    TIMELEDGER_AUTH_CLIENT_CLAIM = "client_id"                                     # Cognito's access tokens have no azp
    TIMELEDGER_AUTH_TENANT_CLAIM = local.tenant_claim                              # the claim the trigger writes

    # Whose X-Forwarded-For the API believes: the VPC (the Gateway's Envoy pods and CloudFront's VPC origin are in
    # it). Narrower than the app's default (every private range). Checked live in phase H.
    TIMELEDGER_TRUSTED_PROXIES = data.aws_vpc.this.cidr_block
  })
}
```

---

## Phase D: the scripts know the app root

### What was done

The template's scripts handle `bootstrap`, `infra` and `platform`. Feedback Insights taught them a fourth root,
`terraform/app`; those versions are copied here and changed where this project differs (Cognito instead of SQS, no
first admin password, four secrets):

- **`apply-all.sh`:** builds `terraform/app` after the platform, **only if `terraform/app/terraform.tfvars` exists**
  (without it the platform alone, as in the template). Before the first apply it checks that the app's settings agree
  with the other roots: the same GitHub subject as infra, an internal Gateway, GitOps on. The cost estimate counts one
  more Karpenter node for the app's pods (`--app-nodes 1`). At the end it offers `github-ci-secrets.sh` again, for the
  frontend deploy's values.
- **`teardown.sh`:** destroys `terraform/app` as step 2b: after Argo CD's Applications, before the Gateways. The
  leftover report also looks for the app's RDS instance, CloudFront distribution, Cognito user pool, Lambda function
  and secrets. The `external-secrets` namespace is the app root's, so the namespace check leaves it to that destroy.
- **`cost-estimate.sh`:** the database line (RDS PostgreSQL `db.t4g.micro`, its disk, four secrets) and a line for
  Cognito, CloudFront, Lambda and S3 at 0 (their free tiers).
- **`github-ci-secrets.sh`:** once `terraform/app` has outputs, it copies the frontend deploy's role, bucket and
  distribution to the `production` environment (used in phase F).
- **`lib/common.sh`:** `gateway_scheme`, so the summary says whether the Gateway is internal.
- **`terraform/app/terraform.tfvars`:** made locally from the example, with the values taken from
  `terraform/infra/terraform.tfvars` (git-ignored, never committed).

### Why: the decisions

| Decision                         | Chosen                                                         | Rejected, and why                                                                                                                                                                    |
| -------------------------------- | -------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| how the app root joins the build | **the existing scripts**, switched on by its tfvars            | a separate `apply-app.sh`: two scripts to remember, and the teardown would still need to know the order. Always required: the template's own test builds (platform only) would break |
| when the app root is built       | **after the platform**                                         | before: it reads the cluster and the Gateway's NLB (data sources), which exist only after the platform                                                                               |
| when it is destroyed             | **step 2b: after Argo CD's Applications, before the Gateways** | last: its data sources would no longer find the cluster and the NLB, so the destroy could not even plan, and RDS and the VPC origin's network interfaces would block the VPC delete  |
| the consistency checks           | **before the first apply**                                     | letting Terraform find it: a wrong GitHub subject or a public Gateway shows only after a 20-minute infra apply, or at the first deploy                                               |
| copied from Feedback Insights    | **yes, changed where Timeledger differs**                      | writing them again: the same order and checks, already tested live there (its phase H)                                                                                               |

### The cost, with the app

`./scripts/cost-estimate.sh --app-nodes 1` with this project's tfvars (one NAT gateway, observability and GitOps on):
**0.412 USD an hour, 9.89 USD if left running for a day** (the script's output): the platform 0.351, the database
0.024 (with the four secrets), one spot node for the app 0.037. This replaces phase B's 0.425 USD/h: that came from
the template's version of the script, which did not know an internal Gateway or the app. A build with the app takes
20–30 minutes longer
(RDS, CloudFront's VPC origin), the teardown as much.

### Checked

- `bash -n` and `shellcheck -x` on every script;
- `cost-estimate.sh` with the example tfvars, with and without `terraform/app/terraform.tfvars`: the database and
  free-tier lines appear only with it;
- not run against AWS yet: `apply-all.sh` and `teardown.sh` in the live test (phase H).

### The code, with its comments

`scripts/apply-all.sh`: the checks before the first apply

```bash
# The app root's settings that must agree with the other roots. Checked now, not after a 20-minute infra apply.
if [ "$with_app" = true ]; then
  # The frontend deploy role trusts the same GitHub subject as the CI roles of infra
  [ "$(tfvar "$APP/terraform.tfvars" github_oidc_subject_prefix)" = "$oidc_prefix" ] \
    || fail "github_oidc_subject_prefix differs in terraform/app and terraform/infra: the deploy role would refuse GitHub's tokens"
  # CloudFront reaches the API through a VPC origin: that needs an INTERNAL load balancer
  grep -Eq '^[[:space:]]*scheme[[:space:]]*=[[:space:]]*"internal"' "$PLATFORM/terraform.tfvars" \
    || fail "the app needs the platform's Gateway internal: set gateway.scheme = \"internal\" in terraform/platform/terraform.tfvars"
  # The app's Kubernetes side (Deployments, ExternalSecrets, Jobs) is deployed by Argo CD from git: without
  # GitOps nothing would run it (this project has no push deploy, unlike the helpdesk project)
  [ "$(tfvar_raw "$PLATFORM/terraform.tfvars" enable_gitops)" = "true" ] \
    || fail "the app is deployed by Argo CD: set enable_gitops = true in terraform/platform/terraform.tfvars"
fi

# Elastic IPs: one per NAT gateway, and the quota (5 per region by default) is shared by the whole AWS account.
# Ours (tag Project) do not count: on a re-run they already exist.
nat_count=$(tfvar_raw "$INFRA/terraform.tfvars" az_count)
[ "$(tfvar_raw "$INFRA/terraform.tfvars" single_nat_gateway)" = "true" ] && nat_count=1
eip_used=$(aws ec2 describe-addresses --region "$region" --query 'length(Addresses)' --output text)
eip_ours=$(aws ec2 describe-addresses --region "$region" --filters "Name=tag:Project,Values=$project" \
  --query 'length(Addresses)' --output text)
eip_quota=$(aws service-quotas get-service-quota --region "$region" --service-code ec2 --quota-code L-0263D0A3 \
  --query 'Quota.Value' --output text 2> /dev/null || echo 5)
eip_free=$(( ${eip_quota%.*} - eip_used + eip_ours ))
[ "$eip_free" -ge "$nat_count" ] \
  || fail "only $eip_free Elastic IP(s) free in $region (quota ${eip_quota%.*}, used $eip_used), the NAT gateways need $nat_count"
info "Elastic IPs: $nat_count needed, $eip_free free in $region"

# Spot nodes need the account-wide service-linked role AWSServiceRoleForEC2Spot before the first spot launch.
# Karpenter's policy may not create it (by design): without it every node silently falls back to on-demand
# (live test 2). One-time and free; teardown.sh does not delete it.
if [ "$(tfvar_raw "$PLATFORM/terraform.tfvars" enable_karpenter)" = "true" ] \
  && grep -E '^[[:space:]]*capacity_types[[:space:]]*=' "$PLATFORM/terraform.tfvars" | grep -q '"spot"'; then
  if aws iam get-role --role-name AWSServiceRoleForEC2Spot > /dev/null 2>&1; then
    info "EC2 Spot service-linked role: exists"
  elif confirm "The EC2 Spot service-linked role is missing: Karpenter could launch on-demand nodes only. Create it now (one-time, account-wide, free)?"; then
    aws iam create-service-linked-role --aws-service-name spot.amazonaws.com > /dev/null
    info "EC2 Spot service-linked role: created"
  else
    warn "no EC2 Spot service-linked role: Karpenter launches on-demand nodes only (more expensive)"
  fi
fi

# CI plans with an uploaded COPY of the infra tfvars: warn if the local file changed since then
check_ci_tfvars_copy

log "Cost (scripts/cost-estimate.sh: from the switches in the tfvars, prices of live test 2)"
# With the app: one more Karpenter node for its pods (2 API pods x 500m CPU / 768Mi, the Jobs for a moment)
if [ "$with_app" = true ]; then
  "$SCRIPT_DIR/cost-estimate.sh" --app-nodes 1
else
  "$SCRIPT_DIR/cost-estimate.sh"
fi
if cost_guardian_installed; then
  info "cost guardian: installed (it mails you if the environment is left running)"
else
  warn "the cost guardian is not installed: nothing warns you if you forget the teardown (./scripts/cost-guardian.sh apply)"
fi
warn "this creates billed AWS resources. When you are done: ./scripts/teardown.sh"
confirm "Build the whole environment now?" || exit 0
```

`scripts/apply-all.sh`: step 5, the app root

```bash
# ---------- 5. app: the project's own AWS parts (only with terraform/app/terraform.tfvars) ----------
# After the platform, because it READS what the platform made: the cluster (data "aws_eks_cluster") and the
# Gateway's NLB (data "aws_lb", by the LB controller's tags). The NLB exists once the Gateway is Programmed.
# Argo CD is already running by now: the app's manifests in git that need this root (the ExternalSecrets need
# the External Secrets CRDs and the ClusterSecretStore) fail their first sync and succeed on a later one.
if [ "$with_app" = true ]; then
  app_cluster=$(tfvar "$APP/terraform.tfvars" cluster_name)
  [ "$app_cluster" = "$cluster" ] \
    || fail "cluster_name in terraform/app/terraform.tfvars ($app_cluster) differs from the infra output ($cluster)"
  info "the app root takes 20-30 minutes: RDS ~10, the CloudFront distribution and its VPC origin 10-15, Cognito ~1"
  tf_apply app
  info "elapsed: $(elapsed)"

  # The frontend deploy needs this root's outputs (its role, the bucket, the distribution):
  # github-ci-secrets.sh copies them to the production environment. Step 3 ran before this root existed.
  if command -v gh > /dev/null && confirm "Connect the frontend deploy to GitHub now (scripts/github-ci-secrets.sh again)?"; then
    "$SCRIPT_DIR/github-ci-secrets.sh"
  else
    info "later: ./scripts/github-ci-secrets.sh (once terraform/app is applied it also sets the deploy's values)"
  fi
fi
```

`scripts/teardown.sh`: step 2b

```bash
  # ---------- 2b. app: the project's own AWS parts, before anything they read is deleted ----------
  # The app root READS the cluster, the Gateway's NLB and the VPC (data sources), and builds on them: RDS in the
  # private subnets, a CloudFront VPC origin on the NLB, an ingress rule on the cluster security group, Pod
  # Identity associations, the External Secrets operator. So it goes before the Gateways (step 4):
  #   - its data sources must still find the cluster and the NLB, or its destroy cannot even plan;
  #   - RDS and the CloudFront VPC origin's network interfaces would block the VPC delete (step 7);
  #   - a VPC origin pointing at a deleted NLB is a CloudFront error we never want to debug.
  app_has_state=false
  if [ -f "$TF_DIR/app/backend.hcl" ] && [ "$bucket_exists" = true ]; then
    tf app init -input=false -reconfigure -backend-config=backend.hcl > /dev/null
    [ -n "$(tf app state list 2> /dev/null)" ] && app_has_state=true
  fi
  if [ "$app_has_state" = true ]; then
    log "2b. terraform destroy: app (RDS, CloudFront and its VPC origin, Cognito, secrets, roles, External Secrets)"
    tf app destroy -input=false -auto-approve
  else
    log "2b. app: no state (or no app root), skipped"
  fi
```

`scripts/teardown.sh`: the leftover report's app lines

```bash
# The app root's parts, by their names (terraform/app: <project>-db, the user pool <project>, the trigger
# <project>-pre-token-generation, the distribution's "<project>: ..." comment, the secrets <project>/...)
report "RDS instances" "$(aws rds describe-db-instances --region "$region" \
  --query "DBInstances[?starts_with(DBInstanceIdentifier, '$project-')].DBInstanceIdentifier" --output text)"
report "CloudFront distributions" "$(aws cloudfront list-distributions \
  --query "DistributionList.Items[?starts_with(Comment, '$project:')].Id" --output text)"
report "Cognito user pools" "$(aws cognito-idp list-user-pools --region "$region" --max-results 60 \
  --query "UserPools[?Name=='$project'].Id" --output text)"
report "Lambda functions" "$(aws lambda list-functions --region "$region" \
  --query "Functions[?starts_with(FunctionName, '$project-')].FunctionName" --output text)"
```

`scripts/cost-estimate.sh`: the app's prices

```bash
PRICE_DB_MICRO_HOUR=0.018   # list price: RDS PostgreSQL db.t4g.micro, Single-AZ
PRICE_DB_GP3_GB_MONTH=0.127 # list price: RDS gp3 storage (backups up to the database's size are free)
PRICE_SECRET_MONTH=0.40     # list price: one Secrets Manager secret (4: db-admin, db-owner, db-app, config)
SECRETS=4
```

---

## Phase E: the manifests (what Argo CD deploys)

### What was done

`k8s/apps/timeledger/`, one Kustomize folder: the platform's ApplicationSet makes an Argo CD Application and the
namespace `timeledger` from it.

| File                           | What                                                                                               | Wave |
| ------------------------------ | -------------------------------------------------------------------------------------------------- | ---- |
| `serviceaccounts.yaml`         | `api` and `jobs`: no AWS role, no Kubernetes token                                                 | -3   |
| `externalsecrets.yaml`         | three Secrets, **one per process**, each with only its own keys: `bootstrap`, `migrate`, `api`     | -3   |
| `kustomization.yaml`           | ConfigMaps from files: the RDS CA bundle (`rds-ca/`) and `bootstrap.sql` (`bootstrap/`); the image | -3   |
| `bootstrap-job.yaml`           | Sync hook: `psql -f bootstrap.sql` as the RDS master user (the official PostgreSQL image)          | -2   |
| `migrate-job.yaml`             | Sync hook: the app's `migrate` command (Flyway) as the owner role                                  | -1   |
| `api-deployment.yaml`          | the API: the app's measured resources and probes, spread over two nodes (`minDomains: 2`)          | 0    |
| `api-service.yaml`             | port 80 → 8080 only; the management port 8081 has no Service                                       | 0    |
| `api-httproute.yaml`           | `/api` on the platform's internal Gateway                                                          | 0    |
| `api-hpa.yaml`, `api-pdb.yaml` | 2–6 pods on CPU, a 10-minute scale-down window; one pod always stays during a drain                | 0    |

Also:

- **`.gitignore`:** the exception `!k8s/apps/*/rds-ca/*.pem` (public certificates, Argo CD reads them from git).
- **`app-ci.yml`, `app-lint`:** a new step fails if `k8s/apps/timeledger/bootstrap/bootstrap.sql` differs from
  `apps/api/db/bootstrap.sql`, or the PostgreSQL image of the bootstrap Job differs from `apps/compose.yaml`'s.
- **`terraform/app/secrets.tf`:** `TIMELEDGER_DB_SSLROOTCERT` points to `eu-west-1-bundle.pem` (C1 named a global
  bundle; the regional one, the same file as in Feedback Insights, is what the folder holds).
- **`docs/architecture.md`:** the status says phase E.

### Why: the decisions

| Decision                        | Chosen                                                             | Rejected, and why                                                                                                                                                                                     |
| ------------------------------- | ------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| who runs `bootstrap.sql`        | **its own Job** with the official PostgreSQL image (psql), wave -2 | an init container of the migrate Job: the master password would sit in the migrate pod. psql in the app's image: a bigger image, and the app would carry a platform step                              |
| which secrets a pod gets        | **one ExternalSecret per process**, key by key (`data`)            | `dataFrom.extract` of whole secrets (Feedback Insights): every process would get every key of `config`, and the API the owner's password if it were in the same secret. The app's rule: only its own  |
| PreSync or Sync hooks           | **Sync hooks in waves** -2 and -1                                  | PreSync: it runs before every normal resource, so on the first sync the Secrets (wave -3) would not exist yet and the Jobs would wait for ever (the Feedback Insights lesson)                         |
| `bootstrap.sql` in the folder   | **a copy, checked by CI**                                          | a path to `apps/` in `kustomization.yaml`: Kustomize refuses files outside the folder, and turning that off is an Argo CD setting for the whole platform. Without a check: the copy drifts in silence |
| the RDS CA ConfigMap's name     | **fixed** (`rds-ca`)                                               | with a content hash: the one-off commands of phase H (create-tenant, add-member) mount it and cannot know the hash. `bootstrap-sql` keeps its hash: only the bootstrap Job uses it                    |
| `terminationGracePeriodSeconds` | **35**                                                             | 30 (the app's list): the 5-second preStop comes first, then the app's 25 seconds, so 30 would SIGKILL right at the end                                                                                |
| the HPA's scale-down window     | **10 minutes**                                                     | 5 minutes (Feedback Insights): a JVM's cold start makes removing a warm pod and starting a cold one later expensive; the app's notes ask for a window on purpose                                      |
| two API pods on two nodes       | **`minDomains: 2`** on the node spread                             | without it: with one apps node both pods stack on it, and one spot interruption takes the API down. The template's open point, checked live in H                                                      |
| the image tag before phase F    | **`not-built-yet`**                                                | a made-up SHA: looks real. The deploy workflow writes the real one (phase F); until then the Jobs and pods wait in ImagePullBackOff, which is honest                                                  |

### Not in this phase, on purpose

- **The per-tenant rate limit at the Gateway** (the app's frontend README says "the gateway limits each tenant").
  The tenant is inside the token, so Envoy would have to read the token: a JWT policy whose issuer contains the user
  pool's id, which changes with every build and cannot be written in git. Decided in phase G (with the metrics and
  the alerts), with the options measured; until then the API has no limit in front of it.
- **The PodMonitor and the alerts** (port 8081, `/metrics`): phase G.
- **NetworkPolicies:** not in the template's other projects either; the "production-grade" round later.

### Checked

- `kustomize build` (v5.7.1) renders 14 objects; `kubeconform -strict` against Kubernetes 1.37.0 and the pinned CRD
  catalog (the same command as `terraform-pr.yml`): 14 valid, 0 invalid;
- the CI copy and pin checks, run locally: both pass;
- not yet: a real sync (phase H). Watch there: the bootstrap Job's log (no error, exit code 0), the migrate Job, two API pods on two different nodes, `/readyz` green.

### The code, with its comments

`k8s/apps/timeledger/kustomization.yaml`

```yaml
# Timeledger on the platform: everything of the app that runs in the cluster. Argo CD deploys this folder
# (the platform's ApplicationSet: k8s/apps/<folder> -> Application and namespace "timeledger").
# NOT here, on purpose: the namespace (Argo CD creates it), anything cluster-wide (the External Secrets operator and
# the ClusterSecretStore: terraform/app), and any value that changes per build or holds the account id (the
# database's address, the user pool: they come from Secrets Manager).
#
# The order of a sync (argocd.argoproj.io/sync-wave, lowest first; Argo CD waits until a wave is healthy):
#   -3  the ServiceAccounts, the ExternalSecrets (-> one Secret per process), the ConfigMaps (RDS CA, bootstrap.sql)
#   -2  the bootstrap Job (a Sync hook): the two roles and the schema, as the RDS master user
#   -1  the migrate Job (a Sync hook): Flyway, as the owner role
#    0  everything else: the API (Deployment, Service, HTTPRoute, HPA, PodDisruptionBudget)
apiVersion: kustomize.config.k8s.io/v1beta1
kind: Kustomization
# On every object, for kubectl get -l. Not on the selectors: a Deployment's selector cannot be changed later.
labels:
  - pairs:
      app.kubernetes.io/part-of: timeledger
    includeSelectors: false
resources:
  - serviceaccounts.yaml
  - externalsecrets.yaml
  - bootstrap-job.yaml
  - migrate-job.yaml
  - api-deployment.yaml
  - api-service.yaml
  - api-httproute.yaml
  - api-hpa.yaml
  - api-pdb.yaml
configMapGenerator:
  # The RDS certificate authorities of eu-west-1 (public certificates, no secret): every process checks the
  # database's certificate against them (TIMELEDGER_DB_SSLROOTCERT, PGSSLROOTCERT: verify-full).
  # Not in the image: the app's image knows nothing about AWS.
  # Source: https://truststore.pki.rds.amazonaws.com/eu-west-1/eu-west-1-bundle.pem (the same file as in Feedback Insights)
  # A fixed name (no content hash): the one-off commands (create-tenant, add-member: k8s/jobs, phase H) mount it
  # too, and they cannot know a hash. A new bundle (rare) then needs a restart: kubectl -n timeledger rollout restart deploy/api.
  - name: rds-ca
    files:
      - rds-ca/eu-west-1-bundle.pem
    options:
      disableNameSuffixHash: true
      annotations:
        argocd.argoproj.io/sync-wave: "-3"
  # bootstrap.sql, for the bootstrap Job. A COPY of apps/api/db/bootstrap.sql: Kustomize reads files only inside
  # this folder (Argo CD keeps its default load restrictor). CI fails if the two differ (app-ci.yml, app-lint).
  - name: bootstrap-sql
    files:
      - bootstrap/bootstrap.sql
    options:
      annotations:
        argocd.argoproj.io/sync-wave: "-3"
# bootstrap-sql keeps the content hash in its name (the default): a changed script is a new ConfigMap, never an
# old one that a running Job still reads.
#
# The one image of the app: the API and the migration, each with its own command.
# GHCR, not ECR: an ECR address starts with the account id, and this repository is public.
# newTag: the commit SHA the image was built from; the deploy workflow writes it here (phase F). Until the first
# build there is no image: the migrate Job and the pods wait in ImagePullBackOff.
images:
  - name: api
    newName: ghcr.io/szino/timeledger-cloud-native/api
    newTag: not-built-yet
```

`k8s/apps/timeledger/bootstrap-job.yaml`

```yaml
# The two database roles and the schema (apps/api/db/bootstrap.sql), as the RDS master user, on EVERY sync:
# an Argo CD Sync hook in wave -2, before the migration (-1). The script is safe to run again: a role that exists
# only gets its password from the secret again, so a rotation (db_password_version in terraform/app) takes effect
# here. It needs no superuser: RDS's master user only has CREATEROLE (notes, phase C1: the trap).
# Not a PreSync hook: PreSync runs before every resource of the sync, so on the first sync the Secret "bootstrap"
# (made by an ExternalSecret in wave -3) would not exist yet. In the Sync phase the waves are kept.
#
# psql from the official PostgreSQL image, the same pin as apps/compose.yaml (CI checks they agree). Dependabot
# does not read Kubernetes manifests: when the compose pin moves, this one moves with it.
apiVersion: batch/v1
kind: Job
metadata:
  name: bootstrap
  annotations:
    argocd.argoproj.io/hook: Sync
    argocd.argoproj.io/sync-wave: "-2"
    # The previous run's Job is deleted when the next sync creates a new one: its logs stay until then.
    argocd.argoproj.io/hook-delete-policy: BeforeHookCreation
spec:
  backoffLimit: 2 # three tries: a database that is still starting gets a second chance
  activeDeadlineSeconds: 300 # the script takes a second; 5 minutes means something is wrong (network, password)
  template:
    metadata:
      labels:
        app.kubernetes.io/name: bootstrap
    spec:
      serviceAccountName: jobs
      automountServiceAccountToken: false
      restartPolicy: Never # a failed try is a new pod (its logs stay): backoffLimit counts them
      nodeSelector:
        node-role: apps
      securityContext:
        runAsNonRoot: true # (restricted)
        runAsUser: 999 # the image's own "postgres" user: psql needs no root
        runAsGroup: 999
        seccompProfile:
          type: RuntimeDefault # (restricted)
      containers:
        - name: bootstrap
          image: postgres:18.7@sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579
          # Not the image's entrypoint (that starts a server): psql only. ON_ERROR_STOP: the first error fails the Job.
          command:
            ["psql", "-v", "ON_ERROR_STOP=1", "-f", "/bootstrap/bootstrap.sql"]
          # PGHOST, PGPORT, PGDATABASE, PGSSLROOTCERT, PGUSER, PGPASSWORD (psql reads them) and the two roles'
          # names and passwords (bootstrap.sql reads them with \getenv): externalsecrets.yaml, "bootstrap".
          envFrom:
            - secretRef:
                name: bootstrap
          env:
            - name: PGSSLMODE # TLS, the certificate AND the host name checked against the RDS CA bundle
              value: verify-full
            - name: PGAPPNAME # shown in pg_stat_activity: who is connected
              value: timeledger-bootstrap
            - name: HOME # psql looks for ~/.psqlrc; the root filesystem is read-only, /tmp is writable
              value: /tmp
          resources:
            requests:
              cpu: 50m
              memory: 64Mi
            limits:
              memory: 128Mi
          securityContext:
            allowPrivilegeEscalation: false # (restricted)
            capabilities:
              drop: ["ALL"] # (restricted)
            readOnlyRootFilesystem: true
          volumeMounts:
            - name: tmp
              mountPath: /tmp
            - name: bootstrap-sql
              mountPath: /bootstrap
              readOnly: true
            - name: rds-ca
              mountPath: /etc/timeledger/rds-ca # the path in TIMELEDGER_DB_SSLROOTCERT (terraform/app/secrets.tf)
              readOnly: true
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 16Mi
        - name: bootstrap-sql
          configMap:
            name: bootstrap-sql # kustomization.yaml adds the content hash to this name
        - name: rds-ca
          configMap:
            name: rds-ca
```

`k8s/apps/timeledger/migrate-job.yaml`

```yaml
# The schema (Flyway, inside the app's image: the "migrate" command), as the owner role, on EVERY sync, before the
# new code runs: an Argo CD Sync hook in wave -1, after the bootstrap (-2), before the API (0).
# Safe to run every time and beside the old pods: Flyway takes a lock, a schema at the newest version is left alone,
# and the migrations stay backward compatible (expand/contract: the app's rule).
apiVersion: batch/v1
kind: Job
metadata:
  name: migrate
  annotations:
    argocd.argoproj.io/hook: Sync
    argocd.argoproj.io/sync-wave: "-1"
    argocd.argoproj.io/hook-delete-policy: BeforeHookCreation
spec:
  backoffLimit: 2
  activeDeadlineSeconds: 600 # a stuck lock or a wrong password gives up after 10 minutes
  template:
    metadata:
      labels:
        app.kubernetes.io/name: migrate
    spec:
      serviceAccountName: jobs
      automountServiceAccountToken: false
      restartPolicy: Never
      nodeSelector:
        node-role: apps
      securityContext:
        runAsNonRoot: true # (restricted) the image's user is 10001
        runAsUser: 10001
        runAsGroup: 10001
        seccompProfile:
          type: RuntimeDefault # (restricted)
      containers:
        - name: migrate
          image: api # a name only: kustomization.yaml (images) puts the GHCR address and the tag here
          args: ["migrate"] # the image's entrypoint is the app; the command picks the part
          # The database's address, the owner role, the app role's NAME (the migrations grant it rights):
          # externalsecrets.yaml, "migrate". Never the app role's password.
          envFrom:
            - secretRef:
                name: migrate
          resources:
            requests:
              cpu: 250m # a JVM start; it exits when done
              memory: 512Mi
            limits:
              memory: 768Mi # the API's limit: the same JVM settings
          securityContext:
            allowPrivilegeEscalation: false # (restricted)
            capabilities:
              drop: ["ALL"] # (restricted)
            readOnlyRootFilesystem: true # the image is built for it: writable /tmp only
          volumeMounts:
            - name: tmp
              mountPath: /tmp
            - name: rds-ca
              mountPath: /etc/timeledger/rds-ca
              readOnly: true
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 64Mi
        - name: rds-ca
          configMap:
            name: rds-ca
```

`k8s/apps/timeledger/api-deployment.yaml`

```yaml
# The API (Spring Boot: the app on :8080, health and metrics on :8081). The namespace enforces the "restricted" pod
# security standard (the platform's ApplicationSet labels it): every field it asks for is marked (restricted).
# The numbers come from the app's own measurements (its docs/before-the-platform.md, A1b and A9).
apiVersion: apps/v1
kind: Deployment
metadata:
  name: api
  labels:
    app.kubernetes.io/name: api
spec:
  # No replicas: the HPA (api-hpa.yaml) owns the number. With a value here, Argo CD and the HPA would overwrite
  # each other on every sync (the template's rule, k8s/apps/README.md).
  revisionHistoryLimit: 5
  selector:
    matchLabels:
      app.kubernetes.io/name: api
  strategy:
    type: RollingUpdate
    rollingUpdate:
      # A new pod first, then an old one goes: an old, warm pod serves until the new one is ready (a new JVM is
      # slow for its first minute: the cold start, A8/A9).
      maxUnavailable: 0
      maxSurge: 1
  template:
    metadata:
      labels:
        app.kubernetes.io/name: api
    spec:
      serviceAccountName: api # no AWS role
      automountServiceAccountToken: false # the app never talks to the Kubernetes API
      # The Karpenter nodes: the two system nodes are full (the platform's rule).
      nodeSelector:
        node-role: apps
      topologySpreadConstraints:
        # Over the nodes: two nodes may differ by at most one API pod, so a spot interruption takes at most about
        # half of them, never all.
        # minDomains: 2: the scheduler counts only the nodes that EXIST; with one apps node both pods would stack on
        # it. With fewer than 2 nodes the second pod waits and Karpenter starts a second node. The template's open
        # point: checked live in phase H (two API pods on two different nodes from the first sync).
        - maxSkew: 1
          minDomains: 2
          topologyKey: kubernetes.io/hostname
          whenUnsatisfiable: DoNotSchedule
          labelSelector:
            matchLabels:
              app.kubernetes.io/name: api
          matchLabelKeys:
            - pod-template-hash # during a rollout, only the pods of the same version count
        # Over the zones when possible: a preference, not a rule.
        - maxSkew: 1
          topologyKey: topology.kubernetes.io/zone
          whenUnsatisfiable: ScheduleAnyway
          labelSelector:
            matchLabels:
              app.kubernetes.io/name: api
          matchLabelKeys:
            - pod-template-hash
      # preStop 5 s, then SIGTERM: the app finishes the requests in flight within 25 s (the platform contract).
      # 5 + 25 = 30, so 35: a margin before the SIGKILL. (The app's list says 30: that was without the preStop.)
      terminationGracePeriodSeconds: 35
      securityContext:
        runAsNonRoot: true # (restricted) the image's user is 10001
        runAsUser: 10001
        runAsGroup: 10001
        seccompProfile:
          type: RuntimeDefault # (restricted) the container runtime's default system call filter
      containers:
        - name: api
          image: api # a name only: kustomization.yaml (images) puts the GHCR address and the tag here
          args: ["api"]
          ports:
            - name: http
              containerPort: 8080 # the API: behind the Service, Envoy and CloudFront
            - name: management
              containerPort: 8081 # /healthz, /readyz, /metrics: only the kubelet and Prometheus, never the Service
          # The database, the app role, the identity provider, the trusted proxies: externalsecrets.yaml, "api".
          envFrom:
            - secretRef:
                name: api
          resources:
            requests: # what the scheduler reserves, and the base of the HPA's percentage
              cpu: 500m
              memory: 768Mi
            limits: # a memory limit (288 MiB was the highest under load: 38 %), NO CPU limit: a starting JVM uses
              memory: 768Mi # the node's spare CPU for its JIT compilers, and a limit would only slow the cold start
          # Started = the process answers /healthz. 2 s x 20 = 40 s: twice the worst start at half a CPU (18.0 s).
          # Until it succeeds, the other two probes wait: a slow start is not a restart.
          startupProbe:
            httpGet:
              path: /healthz
              port: management
            periodSeconds: 2
            failureThreshold: 20
          # Alive = the process answers. /healthz never touches the database: a database outage does not restart
          # every pod at once.
          livenessProbe:
            httpGet:
              path: /healthz
              port: management
            periodSeconds: 10
            failureThreshold: 3
          # Ready = can answer correctly: /readyz checks the database (not the identity provider: its outage gives
          # 401s, not a pod out of service). Not ready -> no traffic from Envoy, no restart.
          readinessProbe:
            httpGet:
              path: /readyz
              port: management
            periodSeconds: 5
            failureThreshold: 3
          lifecycle:
            # A few seconds for Envoy to remove the pod from its endpoints before the app stops accepting.
            preStop:
              sleep:
                seconds: 5
          securityContext:
            allowPrivilegeEscalation: false # (restricted)
            capabilities:
              drop: ["ALL"] # (restricted) no Linux capabilities at all
            readOnlyRootFilesystem: true # the image is built for it: writable /tmp only (A1b)
          volumeMounts:
            - name: tmp
              mountPath: /tmp
            - name: rds-ca
              mountPath: /etc/timeledger/rds-ca # the path in TIMELEDGER_DB_SSLROOTCERT
              readOnly: true
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 64Mi
        - name: rds-ca
          configMap:
            name: rds-ca
```

`k8s/apps/timeledger/api-hpa.yaml`

```yaml
# The API's number of pods: from 2 to 6, on CPU.
# 2, not 1: a new pod always joins a warm one and never carries the traffic alone (the cold start, A8/A9), and one
# pod may go away while the other answers. 6: the app's contract, and 6 x 5 connections fit db.t4g.micro.
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: api
spec:
  scaleTargetRef:
    apiVersion: apps/v1
    kind: Deployment
    name: api
  minReplicas: 2
  maxReplicas: 6 # db_pool_size 5 x 6 + migrate + an administrator stays under the database's max_connections
  metrics:
    - type: Resource
      resource:
        name: cpu
        target:
          type: Utilization
          averageUtilization: 70 # of the request (500m): above 350m on average, one more pod
  # A starting JVM uses much CPU for its JIT compilers: that is not load. Kubernetes already ignores a new pod's CPU
  # for its first 5 minutes (the controller's CPU initialization period, kept at its default); the window below keeps
  # warm pods after a short dip, so the HPA does not remove them and start cold ones again.
  behavior:
    scaleDown:
      stabilizationWindowSeconds: 600 # 10 minutes of low load before a pod goes
```

`k8s/apps/timeledger/externalsecrets.yaml`: the header and the first of the three (the other two follow the same
shape with their own keys)

```yaml
# The app's secrets, from AWS Secrets Manager into one Kubernetes Secret PER PROCESS, with only the keys that
# process needs (apps/api/README.md: "give each process only its own"). The API never gets the owner's or the
# master's password; the migration never gets the app role's password.
# The store (ClusterSecretStore aws-secrets-manager) and its AWS rights are Terraform's (terraform/app): here only
# WHICH secret and key, by their fixed names. No ARN, no account id: this file is in a public repository.
# data: one entry per key (secretKey: the name in the Kubernetes Secret, and with envFrom the environment variable).
# refreshInterval: a changed value reaches the Kubernetes Secret within an hour. Pods read their environment only at
# start: after a rotation, restart the API (kubectl -n timeledger rollout restart deploy/api); the Jobs read it at
# the next sync.
apiVersion: external-secrets.io/v1
kind: ExternalSecret
metadata:
  name: bootstrap
  annotations:
    argocd.argoproj.io/sync-wave: "-3"
spec:
  refreshInterval: 1h
  secretStoreRef:
    kind: ClusterSecretStore
    name: aws-secrets-manager
  target:
    name: bootstrap # psql's own PG* names + the two roles' names and passwords: only the bootstrap Job
    creationPolicy: Owner # the Secret belongs to this ExternalSecret: deleted with it
  data:
    - secretKey: PGHOST
      remoteRef:
        key: timeledger/config
        property: TIMELEDGER_DB_HOST
    - secretKey: PGPORT
      remoteRef:
        key: timeledger/config
        property: TIMELEDGER_DB_PORT
    - secretKey: PGDATABASE
      remoteRef:
        key: timeledger/config
        property: TIMELEDGER_DB_NAME
    - secretKey: PGSSLROOTCERT
      remoteRef:
        key: timeledger/config
        property: TIMELEDGER_DB_SSLROOTCERT
    - secretKey: PGUSER
      remoteRef:
        key: timeledger/db-admin
        property: PGUSER
    - secretKey: PGPASSWORD
      remoteRef:
        key: timeledger/db-admin
        property: PGPASSWORD
    - secretKey: TIMELEDGER_DB_OWNER_USER
      remoteRef:
        key: timeledger/db-owner
        property: TIMELEDGER_DB_OWNER_USER
    - secretKey: TIMELEDGER_DB_OWNER_PASSWORD
      remoteRef:
        key: timeledger/db-owner
        property: TIMELEDGER_DB_OWNER_PASSWORD
    - secretKey: TIMELEDGER_DB_USER
      remoteRef:
        key: timeledger/db-app
        property: TIMELEDGER_DB_USER
    - secretKey: TIMELEDGER_DB_PASSWORD
      remoteRef:
        key: timeledger/db-app
        property: TIMELEDGER_DB_PASSWORD
```

---

## Phase F: the deploy

### What was done

- **A GitHub App, `szino-tl-deploy-bot`** (made by Szino in the browser, steps below): the identity that writes a new
  image tag into git. Two rights only (Contents and Pull requests: write), installed on this repository only, no
  webhook. Its client id is the repository variable `DEPLOY_BOT_CLIENT_ID` (not secret), its private key the secret
  `DEPLOY_BOT_PRIVATE_KEY`, set from the downloaded file with `gh secret set ... <` (never shown), the file deleted at
  once.
- **`deploy-api.yml`:** on a merge that changes `apps/api`: the image built like `app-ci`'s `app-image` (the Maven
  caches as build contexts), **the app's smoke test on this very image**, the push to GHCR, then the bot's pull
  request with the new tag in `k8s/apps/timeledger/kustomization.yaml`, merged by auto-merge when the checks are green.
  Argo CD does the rest.
- **`deploy-frontend.yml`:** on a merge that changes `apps/frontend`, in the `production` environment: the Angular
  build, the security headers' check (no inline script), the upload to S3 **without `config.json`**, the CloudFront
  invalidation.
- **`scripts/github-setup.sh`:** sets the merge settings itself (squash only, auto-merge, branches deleted after the
  merge). They were set by hand after phase A; now a new run of the script keeps them.
- **Dependabot:** the `terraform/app` root too.
- **`docs/architecture.md`:** the status says phase F.

Copied from Feedback Insights' phase F and changed: one kustomization (no one-off Job folder yet), the image built
the app's way, the smoke test before the push, the frontend's hashed file names (Angular's `main-<hash>.js`, not
Vite's `assets/`), `config.json` left out of every upload.

### How a backend change reaches the cluster

```text
a pull request changing apps/api, merged
  └─ deploy-api / image   build, smoke test, push ghcr.io/szino/timeledger-cloud-native/api:<sha>   (GITHUB_TOKEN)
  └─ deploy-api / bump    the bot: branch deploy/api-<sha>, newTag = <sha>, a pull request, auto-merge  (the App's token)
       └─ the 9 required checks run on it -> green -> the ruleset merges it
            └─ Argo CD sees the commit: wave -3 (secrets), -2 bootstrap, -1 migrate, 0 the API rolls over
```

Nobody and nothing outside the cluster holds a right on the cluster. Rolling back is the same path backwards: a
`git revert` of the bot's commit (a pull request), and Argo CD deploys the previous tag. A migration is not rolled
back: that is why migrations only expand (the app's rule).

### Why: the decisions

| Decision                    | Chosen                                                                       | Rejected, and why                                                                                                                                                                                                   |
| --------------------------- | ---------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| who writes the tag into git | **a GitHub App** (the bot), through a pull request with auto-merge           | `GITHUB_TOKEN`: its pull request starts no workflow, the required checks never run. A personal token: long-lived, Szino's name on every deploy. A ruleset bypass for the bot: a token that pushes to main unchecked |
| one bot per repository      | **a new App** for this repository                                            | Feedback Insights' bot installed here too: one leaked key would then reach both repositories                                                                                                                        |
| the token                   | `create-github-app-token`, narrowed to this repository and the two rights    | the private key used directly: a key is forever, a token lasts an hour and is revoked at the end of the job                                                                                                         |
| test before the push        | **the app's smoke test on the built image**                                  | trusting the pull request's `app-image` job: it tested the same code, not this build (a new base image may have come in between)                                                                                    |
| the frontend's caching      | hashed files a year (`immutable`), the rest `no-cache`, then an invalidation | one rule for all: either stale pages or every file fetched again                                                                                                                                                    |
| `config.json`               | **excluded from every upload**                                               | uploading the build's own: it points to the local Keycloak, and nobody could sign in. The role's explicit Deny (C2) is the second guard                                                                             |
| the frontend's approval     | the `production` environment: Szino approves                                 | none: the role can change what every visitor loads                                                                                                                                                                  |

**The first deploy happens at the merge of this phase.** `deploy-api.yml` runs on a change of itself too, so the merge
builds the first image and opens the first deploy pull request, before any AWS exists. So the bot must exist before
the merge. Argo CD is not running yet, which is fine: git is ready for phase H. `deploy-frontend.yml` is skipped
until `CI_AWS_ENABLED` is `true` (set by `github-ci-secrets.sh` once the lab is built).

**The package's visibility.** The cluster pulls the image without credentials, so the GHCR package must be public:
checked after the first build, and changed once in the browser if needed (the package's settings, "Change
visibility").

### The bot, step by step (done once, in the browser)

1. The pre-filled form (GitHub reads the settings from the URL):
   <https://github.com/settings/apps/new?name=szino-tl-deploy-bot&description=Writes+the+new+image+tag+into+timeledger-cloud-native+(deploy-api.yml)&url=https%3A%2F%2Fgithub.com%2FSziNo%2Ftimeledger-cloud-native&public=false&webhook_active=false&contents=write&pull_requests=write&metadata=read>.
   It sets the name, the homepage, **Webhook: Active off**, and the two rights below; check them before creating.
2. Repository permissions: **Contents: Read and write**, **Pull requests: Read and write** (Metadata: read-only comes
   with them). Nothing else. "Only on this account".
3. Create; on the App's page: **Generate a private key** (a `.pem` file is downloaded), note the **Client ID**.
4. **Install App** → only select repositories → `timeledger-cloud-native`.
5. In the terminal: the client id into a variable, the key file into a secret, the file deleted (commands in the
   chat; the key is never shown or pasted).

### Checked

- `actionlint` 1.7.12 and `zizmor` 1.33.1 (offline) on both workflows: no findings;
- `bash -n` and `shellcheck` on `github-setup.sh`;
- not yet: a real run (after this merge: the image and the bot's pull request; the frontend in phase H).

### A CI fix on the way: the schema downloads

The pull request of this phase failed `helm-charts` twice, both times without a change in what it checks: kubeconform
could not download the Kubernetes and CRD schemas from `raw.githubusercontent.com` ("giving up after 3 attempts"),
each time other files. GitHub limits the downloads of its runners on busy days, and the job downloaded every schema
on every run.

- **`.github/scripts/kubeconform-dir.sh`** (new): renders one folder and runs kubeconform with `-cache`, so a schema
  is downloaded once. A run that fails **only on downloads** waits (30 s, then 60 s) and tries again, up to three
  times; what came down stays in the cache, so each try needs fewer files. A manifest that does not fit its schema
  ("is invalid") fails at once, without waiting.
- **`terraform-pr.yml`:** an `actions/cache` step keeps the schema folder between runs, keyed by the Kubernetes version
  and the CRD catalog's commit: a later run downloads nothing. Both kubeconform steps call the script.

Rejected: re-running until it passes (it failed twice in a row, and a required check that depends on luck teaches
nobody anything); committing the schemas into the repository (hundreds of files to update with every Kubernetes
version). Checked locally: the app folder and the example valid (14 and 3 objects), a broken Service fails at once;
`actionlint`, `zizmor`, `shellcheck` clean. **For the template:** the same change belongs there (next template round).

### The code, with its comments

`.github/workflows/deploy-api.yml`

```yaml
# The backend's deploy, the GitOps way: this workflow never touches the cluster.
#
#   a merge into main that changes apps/api
#     -> image: build it (as app-ci's app-image does), smoke-test it, push it to GHCR as
#               ghcr.io/<owner>/<repo>/api:<commit SHA>
#     -> bump:  the deploy bot (a GitHub App) opens a pull request that writes the SHA into
#               k8s/apps/timeledger/kustomization.yaml and turns on auto-merge
#     -> the required checks run on it, the ruleset merges it, Argo CD sees the new tag in git and syncs:
#        the bootstrap and the migration (Sync hooks), then the API rolls over to the new image.
#
# Why a GitHub App and not the workflow's own GITHUB_TOKEN: main takes only pull requests with green checks, and a
# pull request opened with GITHUB_TOKEN starts no workflow (GitHub's guard against loops), so the checks would never
# run and it would wait for ever. The App's token is a different identity: its pull request runs the checks.
# The bot's pull request changes only k8s/, so it starts no new image build: no loop.
name: deploy-api

on:
  push:
    branches: [main]
    paths:
      - apps/api/**
      - .github/workflows/deploy-api.yml # a change of this workflow is tried at once
  workflow_dispatch: # by hand: the first deploy of a fresh lab (gh workflow run deploy-api.yml)

# No permissions by default; each job asks only for what it needs.
permissions: {}

# One deploy at a time, the newest wins: an older run still in progress is cancelled. Its image may be pushed, but
# only the newest SHA gets a pull request (and the bump job closes older open ones).
concurrency:
  group: deploy-api
  cancel-in-progress: true

jobs:
  image:
    name: image
    runs-on: ubuntu-24.04
    timeout-minutes: 25
    permissions:
      contents: read
      packages: write # push to GHCR with GITHUB_TOKEN: no AWS role, no other secret
    outputs:
      image: ${{ steps.name.outputs.image }}
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1
        with:
          persist-credentials: false

      # Tag = the commit SHA: a fixed tag, never latest, so git always says which image runs.
      - name: Image name, and whether it exists
        id: name
        env:
          GH_TOKEN: ${{ github.token }}
          ACTOR: ${{ github.actor }}
          REPOSITORY: ${{ github.repository }}
          SHA: ${{ github.sha }}
        run: |
          # GHCR names must be lowercase (SziNo -> szino)
          image="ghcr.io/${REPOSITORY,,}/api:$SHA"
          echo "image=$image" >> "$GITHUB_OUTPUT"
          printf '%s' "$GH_TOKEN" | docker login ghcr.io --username "$ACTOR" --password-stdin
          # A re-run of the same commit: the image is already there, nothing to build
          if docker manifest inspect "$image" > /dev/null 2>&1; then
            echo "Image $image already exists: nothing to build"
            echo "exists=true" >> "$GITHUB_OUTPUT"
          fi

      # The same build as app-ci's app-image job (the Maven caches as build contexts: Maven Central answers 429 to
      # runners that download everything, the A9 lesson).
      - uses: actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0
        if: steps.name.outputs.exists != 'true'
        with:
          path: ~/.m2/wrapper
          key: maven-wrapper-${{ hashFiles('apps/api/.mvn/wrapper/maven-wrapper.properties') }}
      - name: Download the Maven Wrapper's Maven
        if: steps.name.outputs.exists != 'true'
        working-directory: apps/api
        run: ./mvnw --batch-mode --version
      - uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0
        if: steps.name.outputs.exists != 'true'
        with:
          path: ~/.m2/repository
          key: maven-repo-${{ hashFiles('apps/api/pom.xml') }}
          restore-keys: maven-repo-
      - name: The Maven repository folder exists
        if: steps.name.outputs.exists != 'true'
        run: mkdir -p ~/.m2/repository

      - name: Build
        if: steps.name.outputs.exists != 'true'
        env:
          IMAGE: ${{ steps.name.outputs.image }}
          REPOSITORY: ${{ github.repository }}
          SHA: ${{ github.sha }}
        run: >-
          docker buildx build --platform linux/amd64 --load
          --build-context "mvnw-dists=$HOME/.m2/wrapper/dists"
          --build-context "maven-repo=$HOME/.m2/repository"
          --build-arg "GIT_COMMIT=${SHA::7}"
          --label "org.opencontainers.image.source=https://github.com/$REPOSITORY"
          --label "org.opencontainers.image.revision=$SHA"
          --tag "$IMAGE" apps/api

      # Only an image that passed the app's own smoke test is pushed (it starts, answers, stops in time, runs as
      # 10001 on a read-only root filesystem). The pull request's app-image job tested the same code; this tests
      # THIS build.
      - name: Smoke test
        if: steps.name.outputs.exists != 'true'
        env:
          IMAGE: ${{ steps.name.outputs.image }}
          SHA: ${{ github.sha }}
        run: apps/api/scripts/smoke-test.sh "$IMAGE" "${SHA::7}"

      - name: Push
        if: steps.name.outputs.exists != 'true'
        env:
          IMAGE: ${{ steps.name.outputs.image }}
        run: |
          docker push "$IMAGE"
          echo "### Pushed \`$IMAGE\`" >> "$GITHUB_STEP_SUMMARY"

  bump:
    name: bump
    needs: image
    runs-on: ubuntu-24.04
    timeout-minutes: 10
    permissions: {} # everything below is done with the deploy bot's own token, not GITHUB_TOKEN
    steps:
      # A token of the deploy bot: valid for an hour, for THIS repository only, and narrowed to the two rights the
      # bump needs (the App itself has no more either). It is revoked at the end of the job.
      - name: Deploy bot token
        id: bot
        uses: actions/create-github-app-token@acaece7d8da19e4b5d04e168913c70a76932682e # v3.5.0
        with:
          client-id: ${{ vars.DEPLOY_BOT_CLIENT_ID }}
          private-key: ${{ secrets.DEPLOY_BOT_PRIVATE_KEY }}
          repositories: ${{ github.event.repository.name }}
          permission-contents: write # a branch and a commit
          permission-pull-requests: write # the pull request and its auto-merge

      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1
        with:
          ref: main # the newest main, not the commit that started the run: the bump goes on top of it
          token: ${{ steps.bot.outputs.token }}
          persist-credentials: false # the token is given to git push below, not left in .git/config

      - name: Write the new tag
        env:
          SHA: ${{ github.sha }}
        run: |
          # yq (on the runner) edits the YAML in place and keeps the comments
          file=k8s/apps/timeledger/kustomization.yaml
          yq -i '(.images[] | select(.name == "api")).newTag = strenv(SHA)' "$file"
          grep -n "newTag:" "$file"
          if git diff --quiet; then
            echo "The tag is already $SHA: nothing to deploy"
            echo "unchanged=true" >> "$GITHUB_ENV"
          fi

      - name: Open the pull request, auto-merge
        if: env.unchanged != 'true'
        env:
          GH_TOKEN: ${{ steps.bot.outputs.token }}
          BOT_SLUG: ${{ steps.bot.outputs.app-slug }}
          IMAGE: ${{ needs.image.outputs.image }}
          REPOSITORY: ${{ github.repository }}
          SHA: ${{ github.sha }}
        run: |
          short=${SHA:0:7}
          branch="deploy/api-$short"

          # Older deploy pull requests still open (a previous run not merged yet): closed, this one replaces them.
          # Otherwise they would conflict on the same line once this one is merged.
          gh pr list --repo "$REPOSITORY" --state open --json number,headRefName \
            --jq '.[] | select(.headRefName | startswith("deploy/api-")) | .number' \
            | while read -r number; do
                gh pr close "$number" --repo "$REPOSITORY" --delete-branch --comment "Replaced by the deploy of $short."
              done

          # The commit's author: the bot's own account (<id>+<slug>[bot]), so git log shows who changed the tag
          bot_id=$(gh api "users/${BOT_SLUG}%5Bbot%5D" --jq .id)
          git config user.name "${BOT_SLUG}[bot]"
          git config user.email "${bot_id}+${BOT_SLUG}[bot]@users.noreply.github.com"

          git switch -c "$branch"
          git commit -am "deploy: api $short"
          # The token only for this push, through a header (as actions/checkout does), never in .git/config
          auth=$(printf 'x-access-token:%s' "$GH_TOKEN" | base64 -w0)
          echo "::add-mask::$auth"
          git -c "http.https://github.com/.extraheader=AUTHORIZATION: basic $auth" push origin "$branch"

          url=$(gh pr create --repo "$REPOSITORY" --base main --head "$branch" \
            --title "deploy: api $short" \
            --body "Image \`$IMAGE\` (built from $SHA). Merged by auto-merge once the required checks are green; Argo CD then deploys it.")
          gh pr merge "$url" --auto --squash --delete-branch
          echo "### Deploy pull request: $url" >> "$GITHUB_STEP_SUMMARY"
```

`.github/workflows/deploy-frontend.yml`

```yaml
# The frontend's deploy: build the Angular app, upload it to the S3 bucket, tell CloudFront to fetch the new index.html.
# Not GitOps: static files in a bucket are not a Kubernetes object, so Argo CD has nothing to do with them.
# In the `production` environment: Szino approves every run, only main may run it, and only its jobs read the
# frontend role, the bucket and the distribution (set by scripts/github-ci-secrets.sh after terraform/app's apply).
#
# config.json is NOT uploaded: the build's own one points to the local Keycloak. Terraform writes the bucket's
# (terraform/app/frontend.tf: the Cognito issuer and client id), and the role may not change it (an explicit Deny).
name: deploy-frontend

on:
  push:
    branches: [main]
    paths:
      - apps/frontend/**
      - .github/workflows/deploy-frontend.yml
  workflow_dispatch: # by hand: the first deploy of a fresh lab (gh workflow run deploy-frontend.yml)

permissions: {}

concurrency:
  group: deploy-frontend
  cancel-in-progress: false # an upload is never cut in half: the next one waits

jobs:
  frontend:
    name: frontend
    # Off until the lab is built and its values are in GitHub (scripts/github-ci-secrets.sh sets CI_AWS_ENABLED)
    if: vars.CI_AWS_ENABLED == 'true'
    runs-on: ubuntu-24.04
    timeout-minutes: 15
    environment: production # the approval; and the OIDC sub ends with :environment:production (the role's trust)
    permissions:
      contents: read
      id-token: write # the OIDC token for AWS
    defaults:
      run:
        working-directory: apps/frontend
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1
        with:
          persist-credentials: false

      - uses: actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce # v7.2.0
        with:
          node-version-file: apps/frontend/.nvmrc # the same Node as app-ci

      # The same build as app-ci's app-frontend job (the checks passed there), plus the security headers' check:
      # the build must have no inline script (script-src 'self'), or CloudFront's CSP would block it.
      - name: Build
        run: |
          npm ci
          npx ng build
          mkdir -p /tmp/edge
          node scripts/security-headers.mjs dist/timeledger/browser /tmp/edge

      - uses: aws-actions/configure-aws-credentials@789683517d297d8e6dae7a179e3ab5483a61a739 # v6.3.3
        with:
          role-to-assume: ${{ secrets.AWS_ROLE_FRONTEND_ARN }}
          aws-region: ${{ vars.AWS_REGION }}
          role-session-name: gha-frontend-${{ github.run_id }} # shows up in CloudTrail
          mask-aws-account-id: true

      # Two cache rules, three uploads:
      #   hashed  main-<hash>.js, chunk-<hash>.js, styles-<hash>.css, media/: a new build has new names, so a
      #           browser may keep them a year
      #   the rest  index.html, favicon.ico: always asked again, so a new build is seen at once
      # 1. the new hashed files first (nothing deleted), 2. the rest (an older build's other files deleted),
      # 3. the hashed files again with --delete: the new index.html never points at a file already gone.
      # config.json is excluded everywhere: --delete never deletes an excluded file.
      - name: Upload to S3
        env:
          BUCKET: ${{ secrets.FRONTEND_BUCKET }}
        run: |
          dist=dist/timeledger/browser
          hashed=(--exclude "*" --include "*-????????.js" --include "*-????????.css" --include "media/*")
          aws s3 sync "$dist" "s3://$BUCKET" "${hashed[@]}" \
            --cache-control "public, max-age=31536000, immutable"
          aws s3 sync "$dist" "s3://$BUCKET" --delete \
            --exclude "config.json" --exclude "*-????????.js" --exclude "*-????????.css" --exclude "media/*" \
            --cache-control "no-cache"
          aws s3 sync "$dist" "s3://$BUCKET" "${hashed[@]}" --delete \
            --cache-control "public, max-age=31536000, immutable"

      # The edge locations may hold the old index.html for a while: drop it, and wait until they did.
      - name: Refresh CloudFront
        env:
          DISTRIBUTION: ${{ vars.CLOUDFRONT_DISTRIBUTION_ID }}
        run: |
          id=$(aws cloudfront create-invalidation --distribution-id "$DISTRIBUTION" --paths "/index.html" "/" \
            --query Invalidation.Id --output text)
          aws cloudfront wait invalidation-completed --distribution-id "$DISTRIBUTION" --id "$id"
          echo "### Frontend deployed (invalidation $id)" >> "$GITHUB_STEP_SUMMARY"
```

---

## Phase G: observability, the one-off Jobs, the live test's checklist

### What was done

- **`k8s/apps/timeledger/podmonitor.yaml`:** Prometheus scrapes `/metrics` on the management port (8081), which has
  no Service on purpose.
- **`k8s/apps/timeledger/prometheusrule.yaml`:** eight alerts: the API down (critical), below its minimum of two pods,
  5xx answers, mostly 401s (the identity provider's keys or settings), slow answers, requests waiting for a database
  connection, restarts, a failed Sync hook (bootstrap or migrate).
- **`k8s/apps/timeledger/dashboards/timeledger.json`:** a Grafana dashboard, shipped as a ConfigMap labelled
  `grafana_dashboard=1` (the platform's sidecar reads every namespace): traffic and answer times per route, 401/403,
  the HPA's desired and ready pods, CPU and memory per pod against the request and the limit, the JVM heap and GC,
  the database connections, restarts, **requests per tenant from the request log** (Loki), warnings and errors.
- **`k8s/jobs/create-tenant`, `k8s/jobs/add-member`:** one-off Jobs for the first tenant and its admin, applied by
  hand in phase H. Their values (a company name, an e-mail address) are not in git: they come from a ConfigMap made by
  hand just before (`$(VAR)` in the Job's arguments). `create-tenant` gets the owner's settings (the Secret `migrate`),
  `add-member` the app role's (the Secret `api`), as the app's README asks.
- **`deploy-api.yml`:** the bot writes the new tag into the Jobs' kustomizations too.
- **`apps/frontend/README.md`:** the 429 paragraph no longer says the gateway limits each tenant (below).
- **The live test's checklist** (below), platform and project.

### Why: the decisions

| Decision                  | Chosen                                                                               | Rejected, and why                                                                                                                                                               |
| ------------------------- | ------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| latency alert and panels  | **the mean (`_sum / _count`) and the max per route**                                 | percentiles: the app records no histogram, and turning one on is a change in the app (`apps/`) for a lab; the mean and the max show a slow route well enough                    |
| the 401 alert             | **more than half 401, and at least 0.1 requests per second**                         | any 401: one browser with an expired token would fire it. Without the rate floor, two bad requests at night would be "100 %"                                                    |
| per-tenant numbers        | **from the request log** (Loki), not a metric label                                  | a `tenant` label on the metrics: one time series per tenant and route, growing with every customer (a cardinality problem); the log already has the tenant's id                 |
| the one-off Jobs' values  | **a ConfigMap made by hand** (`kubectl create configmap`), `$(VAR)` in the arguments | values in git: an e-mail address is personal data in a public repository. A shell in the container: the app's image has none to rely on, and Kubernetes expands `$(VAR)` itself |
| which Secret the Jobs get | `create-tenant`: `migrate` (owner); `add-member`: `api` (app role)                   | one Secret with both: the app's own rule (each process only its own)                                                                                                            |

### The per-tenant rate limit: decided, not now

The app's frontend handles a `429`, and its README said "the gateway limits each tenant". The options, with what
each needs:

| Option                                 | What it needs                                                                                                                                                                        |
| -------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Envoy Gateway, per tenant              | the tenant from the token: a JWT `SecurityPolicy` (its issuer holds the user pool's id, new with every build) plus **global** rate limiting, which needs a Redis run by the platform |
| Envoy Gateway, local limit             | no Redis, but a local limit cannot count per header value: one budget for everybody, per Envoy replica (an overload guard, not fairness)                                             |
| AWS WAF on CloudFront, rate-based rule | per client IP, not per tenant (a company behind one NAT is one IP); a monthly fee per web ACL and rule                                                                               |
| in the app (a token bucket per tenant) | a change in `apps/`, the very thing the app left to the platform                                                                                                                     |

**Decision: none of them in this project.** The real one (per tenant) is a platform feature: a Redis, Envoy
Gateway's global rate limit, and the tenant from the token. It belongs to the template, not to one app, and it is on
the list for the "production-grade" round. Until then the dashboard shows requests per tenant (from the logs), so a
noisy tenant is visible, and the app's README says plainly that no limit is in place.

### Checked

- `kustomize build` + `kubeconform` (the CI's script, `.github/scripts/kubeconform-dir.sh`): `k8s/apps/timeledger`
  17 objects, `k8s/jobs/create-tenant` and `add-member` one each, all valid (the PodMonitor and PrometheusRule against
  the pinned CRD catalog);
- `promtool check rules` (Prometheus 3.5.0): 8 rules; `promtool test rules` with made-up series: the 401 alert fires
  at 91 % with the right text, the Sync hook alert names the Job, the "API down" alert stays quiet with one pod;
- `actionlint` on `deploy-api.yml`;
- not yet: the alerts and the dashboard on a real cluster (phase H, below).

### The live test (phase H): the checklist

The last big test of the platform for a while: the AIOps template comes next, and it is built from this template
(upstream). So phase H checks the project AND everything of the platform the earlier projects could not or did not.
What it finds goes back into the template.

**Before:** the AWS profile works (`aws sts get-caller-identity`), no leftovers from earlier runs, the cost estimate
(`./scripts/cost-estimate.sh --app-nodes 1`: about 0.41 USD an hour).

| #   | What                                                            | How                                                                                                                                                      | Level    |
| --- | --------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- | -------- |
| 1   | the build, with an empty `ecr_repositories`                     | `./scripts/apply-all.sh` (about 60–80 minutes); infra without ECR                                                                                        | platform |
| 2   | Argo CD's first sync and the ApplicationSet's retry             | `kubectl -n argocd get applications`; the first sync may fail before terraform/app, then succeeds by itself                                              | platform |
| 3   | restricted PSA on the app's namespace                           | `kubectl get ns timeledger --show-labels`; every pod admitted                                                                                            | platform |
| 4   | the bootstrap on RDS without superuser, the migration           | `kubectl -n timeledger logs job/bootstrap`, `job/migrate`: exit 0                                                                                        | project  |
| 5   | two API pods on two nodes from the first sync (`minDomains: 2`) | `kubectl -n timeledger get pods -o wide`: two different nodes, even if only one apps node existed                                                        | platform |
| 6   | the start on a real node (the 40 s startupProbe)                | `kubectl -n timeledger describe pod`: no startup probe failures; the time to ready                                                                       | project  |
| 7   | the frontend deploy, `config.json` stays Terraform's            | `github-ci-secrets.sh` (apply-all offers it), `gh workflow run deploy-frontend.yml`, approve; `curl https://<distribution>/config.json`: the Cognito one | project  |
| 8   | the first tenant and admin                                      | `k8s/jobs/create-tenant`, Cognito `admin-create-user` (with `custom:tenant_id`), `k8s/jobs/add-member`                                                   | project  |
| 9   | sign-in, the access token's claims                              | the browser; `tenant_id`, `email`, `email_verified` (a boolean) in the access token, decoded locally                                                     | project  |
| 10  | no CSP violation (two Cognito origins)                          | the browser's console during sign-in, renewal, sign-out                                                                                                  | project  |
| 11  | refresh token rotation                                          | the app keeps working past several 5-minute renewals; an old refresh token used again is refused (`invalid_grant`)                                       | project  |
| 12  | the headers on CloudFront                                       | `curl -sI` on `/` and `/api/me`                                                                                                                          | project  |
| 13  | the client's IP in the request log                              | the API's request log: `ip` is the browser's address, not the Gateway's                                                                                  | project  |
| 14  | **Karpenter with more than two nodes**, then consolidation      | `minReplicas: 6` in a pull request (6 x 500m): new nodes come; revert it: the nodes go, the PDB keeps one pod during the drain                           | platform |
| 15  | the HPA on real load (optional)                                 | a load pod in the cluster with a fresh token; desired pods climb, Karpenter follows                                                                      | platform |
| 16  | an alert really fires                                           | about a request a second with a wrong token through CloudFront for 6 minutes: `TimeledgerApiMostlyUnauthorized` in Grafana / Prometheus                  | platform |
| 17  | the app's dashboard appears (sidecar, every namespace)          | Grafana: "Timeledger", panels with data, requests per tenant                                                                                             | platform |
| 18  | `external-secrets` is denied to Argo CD                         | the AppProject's destinations list it (`kubectl -n argocd get appproject project -o yaml`)                                                               | platform |
| 19  | a second deploy and a rollback                                  | a small change in `apps/api`: the bot's pull request, a rolling update without errors; `git revert` of the bot's commit: the previous tag comes back     | project  |
| 20  | the cost guardian's AI summary (Amazon Nova)                    | `./scripts/cost-guardian.sh test`: the e-mail has the summary                                                                                            | platform |
| 21  | the internal NLB and CloudFront's VPC origin                    | the API answers only through CloudFront; the NLB has no public address                                                                                   | platform |
| 22  | the teardown, nothing left                                      | `./scripts/teardown.sh`: step 2b, the leftover report empty (RDS, CloudFront, Cognito, Lambda, secrets); then the cost guardian destroyed too            | platform |
| 23  | the bill                                                        | Cost Explorer the next day: Cognito Essentials, RDS, the total against the estimate                                                                      | both     |

The exact commands come in phase H, step by step.

### The code, with its comments

`k8s/apps/timeledger/prometheusrule.yaml`

```yaml
# The app's alerts, evaluated by the platform's Prometheus (ruleSelectorNilUsesHelmValues: false: every
# PrometheusRule of every namespace). There is no Alertmanager receiver in this lab: a firing alert shows in Grafana
# (Alerting -> Alert rules) and in Prometheus (/alerts). A receiver (e-mail, Slack) is one setting of the platform;
# the rules would not change.
#
# The metrics: Spring Boot's http_server_requests_seconds_* (uri = the route template, never the raw path: the app's
# own test), HikariCP's connection pool, and kube-state-metrics for the pods and the Jobs. Only /api routes count:
# the management port's own requests are left out (uri=~"/api.*").
apiVersion: monitoring.coreos.com/v1
kind: PrometheusRule
metadata:
  name: timeledger
spec:
  groups:
    - name: timeledger
      rules:
        # No API pod ready: every request through CloudFront gets an error.
        - alert: TimeledgerApiDown
          expr: sum(kube_deployment_status_replicas_available{namespace="timeledger", deployment="api"}) < 1
          for: 5m
          labels:
            severity: critical
          annotations:
            summary: "No API pod has been ready for 5 minutes"
            description: >-
              kubectl -n timeledger get pods,events. Not ready: /readyz checks the database (RDS, the app role's
              password after a rotation). Pending: Karpenter could not start a node. ImagePullBackOff: the image tag
              in kustomization.yaml (phase F) or the GHCR package's visibility.

        # Fewer pods than the HPA's minimum for a while: one more failure and the API is down.
        - alert: TimeledgerApiBelowMinimum
          expr: sum(kube_deployment_status_replicas_available{namespace="timeledger", deployment="api"}) < 2
          for: 15m
          labels:
            severity: warning
          annotations:
            summary: "Fewer than 2 API pods ready for 15 minutes"
            description: >-
              The second pod waits for a second node (topology spread with minDomains: 2): kubectl -n timeledger
              describe pod -l app.kubernetes.io/name=api, and Karpenter's logs (kubectl -n kube-system logs -l
              app.kubernetes.io/name=karpenter).

        # Server errors: the app answers 5xx.
        - alert: TimeledgerApiServerErrors
          expr: |
            sum(rate(http_server_requests_seconds_count{namespace="timeledger", uri=~"/api.*", status=~"5.."}[5m]))
              / clamp_min(sum(rate(http_server_requests_seconds_count{namespace="timeledger", uri=~"/api.*"}[5m])), 1e-9)
              > 0.05
          for: 10m
          labels:
            severity: warning
          annotations:
            summary: "{{ $value | humanizePercentage }} of the API's answers are 5xx"
            description: The "Warnings and errors" panel of the Timeledger dashboard shows the stack traces.

        # Most requests refused with 401: the identity provider's keys cannot be read (the API then answers 401 but
        # stays ready, the app's rule), or the client id / issuer in timeledger/config does not match the tokens.
        - alert: TimeledgerApiMostlyUnauthorized
          expr: |
            sum(rate(http_server_requests_seconds_count{namespace="timeledger", uri=~"/api.*", status="401"}[5m]))
              / clamp_min(sum(rate(http_server_requests_seconds_count{namespace="timeledger", uri=~"/api.*"}[5m])), 1e-9)
              > 0.5
            and sum(rate(http_server_requests_seconds_count{namespace="timeledger", uri=~"/api.*"}[5m])) > 0.1
          for: 5m
          labels:
            severity: warning
          annotations:
            summary: "{{ $value | humanizePercentage }} of the API's requests are refused with 401"
            description: >-
              Cognito's keys (TIMELEDGER_AUTH_JWKS_URI) unreachable from the pods, or TIMELEDGER_AUTH_ISSUER /
              _CLIENT_ID not matching the tokens (a rebuilt user pool and pods that did not restart). A lone client
              with an old token does not fire it: at least 0.1 requests per second are needed.

        # Slow answers on average (the app has no latency histogram: the mean from _sum / _count).
        - alert: TimeledgerApiSlow
          expr: |
            sum(rate(http_server_requests_seconds_sum{namespace="timeledger", uri=~"/api.*"}[5m]))
              / clamp_min(sum(rate(http_server_requests_seconds_count{namespace="timeledger", uri=~"/api.*"}[5m])), 1e-9)
              > 1
          for: 10m
          labels:
            severity: warning
          annotations:
            summary: "The API's answers take {{ $value | humanizeDuration }} on average"
            description: >-
              The "Database connections" panel: waiting for a connection (pending) means the pool or the database. High
              CPU and the HPA at 6: more load than the ceiling.

        # Requests wait for a database connection: the pool (TIMELEDGER_DB_POOLSIZE) or the database is the limit.
        - alert: TimeledgerDbConnectionsWaiting
          expr: max(hikaricp_connections_pending{namespace="timeledger"}) > 0
          for: 5m
          labels:
            severity: warning
          annotations:
            summary: "Requests have been waiting for a database connection for 5 minutes"
            description: >-
              db_pool_size in terraform/app (5 per pod) x the pods must stay under the instance's max_connections; slow
              queries hold connections longer.

        # The API restarts: the memory limit (768Mi) or a failing liveness probe.
        - alert: TimeledgerApiRestarting
          expr: sum(increase(kube_pod_container_status_restarts_total{namespace="timeledger", container="api"}[30m])) > 2
          labels:
            severity: warning
          annotations:
            summary: "The API restarted {{ $value | humanize }} times in 30 minutes"
            description: >-
              kubectl -n timeledger describe pod: "OOMKilled" means the memory limit, "Liveness probe failed" a hung
              process. The previous container's log: kubectl -n timeledger logs <pod> --previous.

        # A Sync hook failed: the bootstrap (roles, schema) or the migration. Argo CD stops the sync there, so the new
        # version is not deployed (the old pods keep running).
        - alert: TimeledgerSyncHookFailed
          expr: max by (job_name) (kube_job_status_failed{namespace="timeledger", job_name=~"bootstrap|migrate"}) > 0
          labels:
            severity: warning
          annotations:
            summary: "The {{ $labels.job_name }} Job failed: Argo CD stopped the sync"
            description: >-
              kubectl -n timeledger logs job/{{ $labels.job_name }}. bootstrap: the master password, TLS (the RDS CA
              bundle). migrate: a migration error; fix it in a new commit, Argo CD retries the sync.
```

`k8s/apps/timeledger/podmonitor.yaml`

```yaml
# Prometheus scrapes the API's /metrics on the management port (8081, named "management" in api-deployment.yaml).
# A PodMonitor, not a ServiceMonitor: the management port has no Service on purpose (api-service.yaml), so nothing
# but the kubelet and Prometheus reaches it. The platform's Prometheus selects every PodMonitor of every namespace
# (podMonitorSelectorNilUsesHelmValues: false), so no special label is needed.
apiVersion: monitoring.coreos.com/v1
kind: PodMonitor
metadata:
  name: api
spec:
  selector:
    matchLabels:
      app.kubernetes.io/name: api
  podMetricsEndpoints:
    - port: management
      path: /metrics
      interval: 30s
```

`k8s/jobs/add-member/job.yaml`

```yaml
# Adds a person to a tenant by e-mail, as the APP role (the app's README: add-member never needs the owner's
# settings). The person's sign-in account is made in Cognito (admin-create-user, with custom:tenant_id); at the first
# sign-in the app links the two by the verified e-mail. The values are not in git (an e-mail address is personal
# data): they come from the ConfigMap first-admin, made by hand just before:
#   kubectl -n timeledger create configmap first-admin --from-literal=TENANT_ID=<the id create-tenant logged> \
#     --from-literal=MEMBER_EMAIL=<e-mail> --from-literal=MEMBER_NAME="<name>"
apiVersion: batch/v1
kind: Job
metadata:
  name: add-member
  labels:
    app.kubernetes.io/part-of: timeledger
spec:
  backoffLimit: 0 # no retry: "already a member" would only fail again
  ttlSecondsAfterFinished: 600 # gone after 10 minutes: its log can be read until then
  activeDeadlineSeconds: 300
  template:
    metadata:
      labels:
        app.kubernetes.io/name: add-member
    spec:
      serviceAccountName: jobs
      automountServiceAccountToken: false
      restartPolicy: Never
      nodeSelector:
        node-role: apps
      securityContext:
        runAsNonRoot: true # (restricted)
        runAsUser: 10001
        runAsGroup: 10001
        seccompProfile:
          type: RuntimeDefault # (restricted)
      containers:
        - name: add-member
          image: api # kustomization.yaml: the same image and tag as the app
          args:
            [
              "add-member",
              "--tenant=$(TENANT_ID)",
              "--email=$(MEMBER_EMAIL)",
              "--name=$(MEMBER_NAME)",
              "--role=admin",
            ]
          # The database's address and the app role: the Secret "api" (its TIMELEDGER_AUTH_* keys are not secret and
          # not read by add-member).
          envFrom:
            - secretRef:
                name: api
            - configMapRef:
                name: first-admin
          resources:
            requests:
              cpu: 250m
              memory: 512Mi
            limits:
              memory: 768Mi
          securityContext:
            allowPrivilegeEscalation: false # (restricted)
            capabilities:
              drop: ["ALL"] # (restricted)
            readOnlyRootFilesystem: true
          volumeMounts:
            - name: tmp
              mountPath: /tmp
            - name: rds-ca
              mountPath: /etc/timeledger/rds-ca # the path in TIMELEDGER_DB_SSLROOTCERT
              readOnly: true
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 64Mi
        - name: rds-ca
          configMap:
            name: rds-ca # made by Argo CD with the app, a fixed name for exactly these Jobs (k8s/apps/timeledger)
```

`k8s/jobs/add-member/kustomization.yaml`

```yaml
# The first admin of a tenant: a one-off Job, applied by hand once the app runs (phase H), NOT by Argo CD.
#   kubectl apply -k k8s/jobs/add-member
#   kubectl -n timeledger wait --for=condition=complete job/add-member --timeout=5m
#   kubectl -n timeledger logs job/add-member
# Not in k8s/apps on purpose: it is an operator's action, not a desired state; a Job that Argo CD re-ran would act
# again on every sync.
apiVersion: kustomize.config.k8s.io/v1beta1
kind: Kustomization
namespace: timeledger # the app's namespace (Argo CD made it)
resources:
  - job.yaml
# The same image and tag as the app (k8s/apps/timeledger/kustomization.yaml): deploy-api.yml updates all three.
images:
  - name: api
    newName: ghcr.io/szino/timeledger-cloud-native/api
    newTag: bbe1523cae96c3b170b170628aef13663bab3f0f
```

## Phase H: what the live test found

The live test (2026-12-27) ran the whole platform and the app on AWS. Three bugs showed up that no offline check
could catch; each one is fixed in the repository.

| Found                                                                                                       | Why                                                                                                                                                                          | Fix                                                                                     |
| ----------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| Cognito refused the app client: `ALLOW_REFRESH_TOKEN_AUTH` is not allowed when refresh token rotation is on | With rotation, the refresh goes through `/oauth2/token` (or `GetTokensFromRefreshToken`), not through the refresh auth flow                                                  | `explicit_auth_flows = ["ALLOW_USER_SRP_AUTH"]` in `terraform/app/identity.tf` (PR #15) |
| `terraform plan` showed a change on `rds.force_ssl` every time                                              | AWS keeps this parameter as `pending-reboot`; the provider's default is `immediate`                                                                                          | `apply_method = "pending-reboot"` in `terraform/app/database.tf` (PR #15)               |
| The alert `TimeledgerApiMostlyUnauthorized` could never fire                                                | Spring Security refuses a bad token before the request reaches a route, so the metric records it with `uri="UNKNOWN"`, not `/api/...`; the rule only counted `uri=~"/api.*"` | The 401 rule and the request-count panels count `uri=~"/api.*\|UNKNOWN"`                |

How the third one was found: about 1 request per second with a wrong token through CloudFront, then in Grafana
Explore:

```promql
sum by (uri, status) (rate(http_server_requests_seconds_count{namespace="timeledger"}[5m]))
```

The 401 answers showed up only as `{status="401", uri="UNKNOWN"}`. The latency panels and the 5xx rule keep
`uri=~"/api.*"` on purpose: a refused request takes no real work, so it would only pull the averages down.

### The checklist, point by point

Phase G's checklist (above), as it went on 2026-12-27. Every point passed; three of them found a bug first (the
table above).

| #   | What                                      | Result                                                                                                                                                                                   |
| --- | ----------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1   | the build, empty `ecr_repositories`       | infra: 43 resources in 14 minutes, `ecr_repository_urls = {}`                                                                                                                            |
| 2   | Argo CD's first sync and the retry        | passed, but only at retry 9 of 10: the config secret got its value late, and External Secrets backed off (128 s, 256 s, ...). A force-sync of the ExternalSecrets fixed it at once       |
| 3   | restricted PSA                            | the namespace has `enforce=restricted`; every pod admitted                                                                                                                               |
| 4   | bootstrap and migration on RDS            | both Jobs complete in about 10 s, without a superuser                                                                                                                                    |
| 5   | two API pods on two nodes                 | yes: Karpenter started a second node for the second pod (`minDomains: 2`)                                                                                                                |
| 6   | the start on a real node                  | one "startup probe failed: connection refused" per pod (of the 20 the probe allows), then ready                                                                                          |
| 7   | the frontend deploy                       | 53 s with the approval; `config.json` is Terraform's                                                                                                                                     |
| 8   | the first tenant and admin                | create-tenant, `admin-create-user`, add-member; the sign-in works                                                                                                                        |
| 9   | the access token's claims                 | `tenant_id`, `email`, a boolean `email_verified`, 300 s lifetime; the ID token has `custom:tenant_id`                                                                                    |
| 10  | CSP                                       | the browser's console stays empty                                                                                                                                                        |
| 11  | refresh token rotation                    | the app renews silently; an old refresh token is refused (`invalid_grant`). The frontend keeps tokens in memory only                                                                     |
| 12  | the headers on CloudFront                 | CSP with both Cognito origins, HSTS, nosniff, no-referrer, Permissions-Policy; `/api/me` without a token: 401 with the same headers                                                      |
| 13  | the client's IP                           | the request log has the browser's address: trusting the VPC's range is enough, no CloudFront ranges needed                                                                               |
| 14  | Karpenter with more than two nodes        | under load: 2 new nodes (one per zone) in about a minute; after the load: consolidation, see below                                                                                       |
| 15  | the HPA on real load                      | 2 to 6 pods (the maximum), CPU peak 139%; back to 2 exactly 10 minutes after the load (the scale-down window)                                                                            |
| 16  | an alert fires                            | only after the fix (the third bug): Pending, then Firing after the 5 minutes of `for`                                                                                                    |
| 17  | the dashboard                             | "Timeledger" in Grafana, panels with data; the load test is a clear wave                                                                                                                 |
| 18  | `external-secrets` denied to Argo CD      | the AppProject denies it, and every other platform namespace; cluster-wide only `Namespace`                                                                                              |
| 19  | a second deploy and a rollback            | about 9 minutes from the merge to the new version, no error; the rollback (`git revert` of the bot's commit) in 3 min 22 s, no image build. The old pods exit with 143 (a clean SIGTERM) |
| 20  | the cost guardian's AI summary            | both e-mails arrived; the summary reads the numbers right                                                                                                                                |
| 21  | the internal NLB, CloudFront's VPC origin | the NLB's scheme is `internal`; CloudFront reaches it through a VPC origin                                                                                                               |
| 22  | the teardown                              | 21 min 27 s; then the cost guardian destroyed; a read-only check of every kind of resource found nothing left                                                                            |
| 23  | the bill                                  | 1.33 USD (below)                                                                                                                                                                         |

### The load test (points 14 and 15)

A k6 Job in the cluster, 60 virtual users for 4 minutes, two GETs each (`/api/me`, a week), straight to the API's
Service:

- **k6:** 434,819 requests, **0% failed**, about 1,800 requests a second, p95 of one iteration (two requests) 202 ms.
- **HPA:** 2 to 6 pods; at 6 the CPU settled around 70%, so for this load `maxReplicas: 6` is the ceiling. Fine for a
  demo; a real service would raise it.
- **Spread:** 3 pods in each zone, 2-1-2-1 over the four apps nodes: `maxSkew: 1` works.
- **Scale-down:** the HPA went back to 2 exactly 10 minutes after the load (`scaleDown` window 600 s). The two pods
  left were one per zone.
- **Consolidation:** about 10 minutes after the scale-down Karpenter deleted the two NEW nodes, one at a time (its
  default disruption budget), each holding one API pod. The replacement pod was ready in 5-6 seconds, before the old
  one stopped; the PDB kept at least one pod all the time. `consolidateAfter: 1m` does not mean "one minute later":
  checking and simulating underused nodes takes longer.
- Karpenter's log said "pod(s) have a preferred TopologySpreadConstraint which can prevent consolidation": the API's
  zone rule (`ScheduleAnyway`) counts as a rule in its simulation. It did not block anything here.

**The token for the load:** a browser token lives 5 minutes, about the length of the test. So the Job got a refresh
token and exchanged it in k6's `setup()`, right before the load. One trap: the refresh token must come from its own
sign-in (a private window, closed at once). The app in the browser renews with the same token, and with rotation the
first use wins: the Job then gets `invalid_grant`.

### Timings worth keeping

| What                                                      | Time         |
| --------------------------------------------------------- | ------------ |
| infra (`apply-all.sh` step)                               | 14 min       |
| a merge into main reaching the cluster (Argo CD's poll)   | 3 min 1 s    |
| a backend change: merge to new version (image, bot, sync) | about 9 min  |
| a rollback by `git revert` of the bot's commit            | 3 min 22 s   |
| new nodes under load (Karpenter)                          | about 1 min  |
| HPA back to the minimum after the load                    | 10 min       |
| consolidation after the scale-down                        | about 10 min |
| teardown                                                  | 21 min 27 s  |

### Smaller things the live test showed

- **The pods' `Error` on the way down:** Kubernetes shows any non-zero exit as `Error`. The exit code was 143
  (128 + SIGTERM): the JVM stopped cleanly within the grace period. A SIGKILL would be 137. Nothing to fix.
- **During a rolling update both versions answer** for a short time: a check that reads the version once can see the
  new one, then the old one again. Not an outage: the API logged no 5xx.
- **RDS picks its default minor:** `db_engine_version = "18"` gave 18.3, AWS's default minor at the time, not always
  the newest one.
- **The tagging API forgets late:** after the teardown it still listed deleted instances, volumes and the user pool.
  Only a describe call per kind of resource tells what is really left.
- **Grafana's password** is a Terraform output (`terraform -chdir=terraform/platform output -raw
grafana_admin_password`); looking up the chart's Secret by label found nothing.
- **The cost guardian's summary** gave a generic tip (use Spot), though Karpenter already runs on spot, and its
  numbers are the whole region's, not this project's: its 0.18 USD Bedrock line was from 2026-12-20 and 2026-12-23
  (Cost Explorer by day), before this project's test, which used 0.00005 USD of Amazon Nova.

### The bill (point 23)

Cost Explorer on 2026-12-28, eu-west-1 and global (CloudFront), by day: the day before was 0, so the whole day is
this test. The cluster lived 2.2 hours (the EKS line), from about 09:05 to 11:30 UTC.

| Usage type                                       | USD      | What                                                                                   |
| ------------------------------------------------ | -------- | -------------------------------------------------------------------------------------- |
| NatGateway-Bytes                                 | 0.44     | 9.2 GB through the NAT: the images, pulled by every node (the load test's two as well) |
| AmazonEKS-Hours:perCluster                       | 0.22     | the control plane, 2.2 hours                                                           |
| BoxUsage:t3.medium                               | 0.19     | the two system nodes                                                                   |
| NatGateway-Hours                                 | 0.14     | 3 hours: the NAT is made before the cluster and deleted after it                       |
| SpotUsage:t8i.medium                             | 0.11     | Karpenter's nodes, the load test's included                                            |
| DataTransfer-Regional-Bytes                      | 0.09     | between the zones: mostly the load test (k6 to pods in the other zone), RDS, metrics   |
| LoadBalancerUsage                                | 0.05     | the internal NLB                                                                       |
| EBS gp3, RDS (instance and storage), public IPv4 | 0.07     | RDS: 3 cents                                                                           |
| the rest                                         | 0.01     | Secrets Manager, S3, Amazon Nova (0.00005), SNS, Lambda; CloudFront and Cognito: 0     |
| **total**                                        | **1.33** | each line rounded on its own: they add up to 1.32                                      |

Against the estimate (`cost-estimate.sh --app-nodes 1`: 0.41 USD an hour, plus 4-9 GB of images once): without the
images 0.89 USD for 2.2 hours, **0.40 an hour**. The images were 9.2 GB, the top of the range, because the load test
started two more nodes. Not in the estimate, as it says: the traffic between the zones (9 cents). Cognito Essentials
and CloudFront cost nothing at this size (their free tiers).

### What goes back into the template

| Item                                                                                                    | Why                                                         |
| ------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------- |
| the ApplicationSet's retry: no count limit, keep `maxDuration: 3m`                                      | the first sync passed at retry 9 of 10                      |
| `apply-all.sh` force-syncs the ExternalSecrets after the app root                                       | External Secrets' backoff when a secret gets its value late |
| an alert when an Argo CD application is not Synced/Healthy for 30 minutes                               | point 2 could have failed silently                          |
| no `ecr-push` role when `ecr_repositories` is empty                                                     | a role nobody uses                                          |
| VPC CNI prefix delegation, or a bigger smallest node                                                    | a medium node takes 17 pods; a platform node already had 14 |
| the consolidation's timing and the preferred-spread note in the docs                                    | point 14                                                    |
| a helper for Grafana (password + port-forward)                                                          | the label lookup failed                                     |
| the Envoy Service named `public` on an internal NLB: rename or explain                                  | misleading                                                  |
| the cost guardian: tell the model what runs (spot), say the costs are the account's, or filter by a tag | point 20                                                    |
| a reusable k6 load Job with the token exchange in `setup()`                                             | points 14-15 took the longest because of the token          |
| the read-only leftover check as a script                                                                | the tagging API forgets late                                |
| "cause every alert once" in the guide; framework rejections carry `uri="UNKNOWN"`                       | the third bug                                               |
| the live test's checklist as the platform's acceptance test                                             | the next project gets it ready-made                         |

## Phase I: the project's own README, the first admin in one command

### What was done

- **`README.md`** is now this project's, not the template's copy: what it is, the decisions, the structure, **"Run it
  on AWS, step by step"** as it went in the live test, the checks, the passwords, the teardown, the troubleshooting
  table, and what this project added to the two before it.
- **`scripts/first-admin.sh`**: the live test's hand steps for the first company and its admin (two ConfigMaps, two
  Jobs, the tenant id copied from a log, `admin-create-user`, a password set by hand) in one command.

### Why: the decisions

| Question                        | Chosen                                                                      | Instead of                                                                                 |
| ------------------------------- | --------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ |
| the password of the first admin | generated by the script, set **permanent**, printed once, saved nowhere     | Cognito's temporary password by e-mail (`FORCE_CHANGE_PASSWORD`: one more step and a mail) |
| the e-mail address              | marked verified (`email_verified=true`), Cognito sends nothing (`SUPPRESS`) | a verification mail: the app needs the flag to link the account, and a lab needs no mail   |
| the order                       | the company, the member, then the Cognito account                           | the account first: a failed Job would leave an account that belongs to no member           |
| running it twice                | refused when the Cognito user exists already, or a Job is still there       | a second run making a second company                                                       |
| the ConfigMaps (name, e-mail)   | deleted at the end by a `trap`, after a failure too                         | left for the teardown (personal data in the cluster for the whole build)                   |

### Checked

- `shellcheck -x` clean; Prettier clean on the README and the docs.
- Not run on AWS: it is the live test's hand steps, the same commands in the same order. The next build of this
  project runs it.

### The code, with its comments

`scripts/first-admin.sh`

```bash
#!/usr/bin/env bash
# ==========================================================================================
# The first company and its first administrator, on a fresh build: the hand steps of the live test (phase H) in one
# command. Run it once per build, after ./scripts/apply-all.sh, when Argo CD shows the app Synced and Healthy.
#
#   1. create-tenant   the company (the one-off Job in k8s/jobs/create-tenant); its log has the new tenant id
#   2. add-member      the person as the tenant's admin (k8s/jobs/add-member), found by e-mail at the first sign-in
#   3. Cognito         the sign-in account: the e-mail (marked verified), custom:tenant_id, a permanent password
#   4. clean-up        the two ConfigMaps with the name and the e-mail address are deleted (personal data)
#
# Usage:  ./scripts/first-admin.sh --email you@example.com --name "Your Name"
#                                  [--tenant "Example Ltd"] [--time-zone Europe/Budapest]
#
# The password is generated here and printed once: it is not saved anywhere (a new build makes a new user pool, so
# it never outlives the build). The e-mail address stays out of git: it goes only into the cluster and Cognito.
# Cognito sends no e-mail (--message-action SUPPRESS): the address is marked verified, which the app needs to link the
# account to the member (apps/api/README.md, "Sign-in").
# ==========================================================================================
source "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"

NS="timeledger"
email=""
name=""
tenant="Example Ltd"
time_zone="Europe/Budapest"

while [ $# -gt 0 ]; do
  case "$1" in
    --email) email="${2:-}"; shift 2 ;;
    --name) name="${2:-}"; shift 2 ;;
    --tenant) tenant="${2:-}"; shift 2 ;;
    --time-zone) time_zone="${2:-}"; shift 2 ;;
    *) fail "unknown argument: $1 (usage: --email <address> --name \"<name>\" [--tenant \"<company>\"] [--time-zone <zone>])" ;;
  esac
done
[ -n "$email" ] || fail "--email is required"
[ -n "$name" ] || fail "--name is required"
[[ "$email" == *@*.* ]] || fail "--email does not look like an e-mail address: $email"

require_tools terraform aws kubectl openssl git
require_aws
kubectl get namespace "$NS" > /dev/null 2>&1 || fail "no namespace $NS: is the app deployed? (kubectl -n argocd get applications)"
kubectl -n "$NS" get configmap rds-ca > /dev/null 2>&1 || fail "the app's first sync is not done yet (no ConfigMap rds-ca): wait for Synced, Healthy"
kubectl -n "$NS" get secret migrate api > /dev/null 2>&1 || fail "the Secrets migrate and api are not there yet (External Secrets): wait for the first sync"

region=$(tfvar "$TF_DIR/bootstrap/terraform.tfvars" region)
pool_id=$(tf app output -raw cognito_user_pool_id 2> /dev/null) || fail "no cognito_user_pool_id output: is terraform/app applied?"
frontend_url=$(tf app output -raw frontend_url 2> /dev/null) || fail "no frontend_url output: is terraform/app applied?"

# Once per build: a second run would make a second company. Cognito tells whether this person exists already.
if aws cognito-idp admin-get-user --region "$region" --user-pool-id "$pool_id" --username "$email" > /dev/null 2>&1; then
  fail "a Cognito user with this e-mail exists already: this build has its first admin (nothing was changed)"
fi
for job in create-tenant add-member; do
  kubectl -n "$NS" get job "$job" > /dev/null 2>&1 \
    && fail "the Job $job is still there (from an earlier run, kept 10 minutes): check its log, or delete it first"
done

# The ConfigMaps go at the end, also after a failure: they hold a name and an e-mail address.
cleanup() { kubectl -n "$NS" delete configmap first-tenant first-admin --ignore-not-found > /dev/null 2>&1 || true; }
trap cleanup EXIT

# run_job <folder> <job>: apply the one-off Job, wait for it, print its log; fail with the log if it failed
run_job() {
  kubectl apply -k "$REPO_ROOT/k8s/jobs/$1" > /dev/null
  if ! kubectl -n "$NS" wait --for=condition=complete "job/$2" --timeout=5m > /dev/null; then
    kubectl -n "$NS" logs "job/$2" --tail=30 >&2 || true
    fail "the Job $2 did not complete (its log is above)"
  fi
}

log "1. The company: $tenant ($time_zone)"
kubectl -n "$NS" create configmap first-tenant \
  --from-literal=TENANT_NAME="$tenant" --from-literal=TENANT_TIME_ZONE="$time_zone" > /dev/null
run_job create-tenant create-tenant
tenant_id=$(kubectl -n "$NS" logs job/create-tenant | grep -oE '"tenantId" *: *"[0-9a-f-]{36}"' | grep -oE '[0-9a-f-]{36}' | head -n 1)
[ -n "$tenant_id" ] || fail "no tenantId in create-tenant's log: kubectl -n $NS logs job/create-tenant"
info "tenant id: $tenant_id"

log "2. The admin in the app: $name"
kubectl -n "$NS" create configmap first-admin --from-literal=TENANT_ID="$tenant_id" \
  --from-literal=MEMBER_EMAIL="$email" --from-literal=MEMBER_NAME="$name" > /dev/null
run_job add-member add-member
info "member added (role admin); the app links the sign-in account at the first sign-in"

log "3. The sign-in account in Cognito"
# Letters, digits and symbols, 26 characters: Cognito's policy (12+, upper, lower, digit, symbol) always holds.
password="Tl-$(openssl rand -hex 10)-9X"
aws cognito-idp admin-create-user --region "$region" --user-pool-id "$pool_id" --username "$email" \
  --user-attributes Name=email,Value="$email" Name=email_verified,Value=true Name=custom:tenant_id,Value="$tenant_id" \
  --message-action SUPPRESS > /dev/null
aws cognito-idp admin-set-user-password --region "$region" --user-pool-id "$pool_id" --username "$email" \
  --password "$password" --permanent
info "account made, password permanent (no change asked at the first sign-in)"

log "Done in $(elapsed). Sign in:"
info "address:  $frontend_url"
info "e-mail:   $email"
info "password: $password"
info "(printed only here, saved nowhere; the next build makes a new user pool, so run this again then)"
```

## Frozen (2026-12-31)

The project is finished as it was tested live. The template kept improving after it (with Dishpatch, the AIOps
platform's project: outside outages, an internal Gateway's smoke test, `ui.sh urls`, the deploy bot's guide, and
more); those changes are not merged here, because a merge is only honest with a new live test after it. The README's
"Frozen" note says so and how to bring it up to date. Nothing else changed.

## Brought up to the template (2027-01-02)

The platform's files came from the template as it was at `a2b0468`. Since then the template learned from the later
projects (12 commits); this step brings those changes here, **without a live test**. The state that was tested live
(2026-12-27) is the commit `0d2bb26`; the README names both versions until the next live test.

### How, and why not `git merge`

The repository was made with GitHub's "Use this template": its first commit has the template's files, but not its
history. The two repositories share no commit, so `git merge upstream/main` refuses ("unrelated histories"; the
"Frozen" note of 2026-12-31 was wrong about that). The first commit is identical to the template's `a2b0468`, so a
three-way merge with that commit as the common ancestor works, and that is what was done here.

The next update takes only what is new in the template since `844c1a9`, as a patch:

```bash
git remote add upstream https://github.com/SziNo/eks-platform-template.git   # once
git remote set-url --push upstream DISABLED                                  # never push to the template
git fetch upstream && git switch -c template-update
git diff 844c1a9 upstream/main -- . ':!docs' ':!README.md' | git apply -3    # -3: a conflict gets the usual markers
git rev-parse --short upstream/main                                          # write it here: the next starting point
```

`docs/` and `README.md` are left out: the template's learning material stays in the template, this repository keeps
only its own documents. An ordinary squash merge is fine for the pull request: the starting point is written down
here, not kept in git's history.

### Going back to the tested version

The tested version is the commit `0d2bb26` (2026-12-27's live test; after the test only documents and `first-admin.sh` were added). Nothing is lost:
it stays in `main`'s history.

- **Only to build it:** `git switch -c tested 0d2bb26`, then the README's walkthrough from that branch. Argo CD still
  reads `k8s/apps` from `main`: that folder's manifests are the same in both versions.
- **To take the update back on `main`:** the update is one squashed commit, so one revert, in a pull request:

```bash
git switch main && git pull --ff-only && git switch -c back-to-tested
git log --oneline -5                  # find the update: "Platform brought up to eks-platform-template 844c1a9"
git revert <its hash>
```

### What changed

| Part                    | Change                                                                                                                        |
| ----------------------- | ----------------------------------------------------------------------------------------------------------------------------- |
| `apply-all.sh`          | a failed apply caused by an outside server can be tried again; every ExternalSecret reads its secret again after the app root |
| the platform root       | Karpenter, observability and Argo CD wait for the LB controller (its webhook refused Services before it was ready)            |
| `pod-identity-role`     | waits 20 seconds after a new association, so the first pod already gets its AWS credentials                                   |
| the ApplicationSet      | a failed sync is retried without a count limit (this project's first sync passed at the 9th of 10 tries)                      |
| Argo CD                 | with observability on: its metrics, and two alerts (an app not synced or not healthy for 30 minutes)                          |
| Karpenter               | `excluded_instance_sizes` can be set (optional; the default is what it was)                                                   |
| `smoke-test.sh`         | calls an internal Gateway from a pod, with a timeout                                                                          |
| `teardown.sh`           | removes the network interfaces the VPC CNI leaves and EKS's own security group, which blocked the VPC's delete                |
| `leftovers.sh`, `ui.sh` | new: what is left in AWS, asked service by service; Grafana, Argo CD and the addresses                                        |
| the CI                  | `external-charts` renders every outside chart with our values (not a required check)                                          |
| the frontend            | `minimatch` 11.0.31 (a moderate Dependabot alert; a development dependency)                                                   |

Kept as this project's own in the shared scripts: the app root's checks before the build (the same OIDC subject, an
internal Gateway, GitOps on), its outputs in the summary, its prices in `cost-estimate.sh`, its required checks in
`github-setup.sh`, and its resources in the teardown's last report (the Cognito user pool and the Lambda trigger).

### A browser test that failed by the calendar

The update's first CI run failed in `app-e2e`, with nothing to do with the update. The reports test opened the page,
which shows **this month so far**, and expected time in it. The demo data ends on this week's Wednesday, as if it were
Wednesday evening. On Saturday 2 January 2027 the week's entries were from 28 to 30 December, so January was empty.
The same happens on 16 other days of 2027, always in the first days of a month that starts after a
Wednesday or on a weekend.

The fix is in the test, not in the app: an empty report at the start of a month is right. The test now asks for the
last four weeks. The app's own repository has the same test and needs the same change; the tested version (`0d2bb26`)
still has the old test, so its CI can be red on such a day.

### What the next live test must show

1. `apply-all.sh` from an empty account, with no step by hand between the roots.
2. The app's first sync passes soon after the app root, with no `force-sync` by hand (last time: at the 9th retry).
3. `smoke-test.sh` passes with the internal Gateway ("called from a pod").
4. Prometheus shows `argocd_app_info`, and the rules `ArgoCdAppNotSynced` and `ArgoCdAppUnhealthy` are loaded.
5. The app itself: the README's walkthrough, the sign-in, a deploy through the bot.
6. `teardown.sh` runs to the end with no delete by hand, and `leftovers.sh` says none everywhere (the account's GitHub
   OIDC provider may stay).

After it: the README's table of two versions becomes one line, with the new date and hash.
