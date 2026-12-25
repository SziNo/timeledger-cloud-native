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
