# Check questions: timeledger-cloud-native

The check questions of every phase, with their answers. Try to answer before opening one. Where the first answer was
wrong, a line "**The trap**" says what it missed. The notes of each phase are in
[project-notes.md](project-notes.md).

## Contents

1. [Phase 0: the repository](#1-phase-0-the-repository)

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
