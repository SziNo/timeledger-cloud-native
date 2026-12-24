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
