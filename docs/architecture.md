# Architecture: what connects to what, and where it runs

The project's infrastructure on one page: the parts, the network they live in, and the path of a request. The
reasons behind each part are in [project-notes.md](project-notes.md), phase by phase; the platform underneath (the
cluster, Karpenter, the Gateway, Argo CD) is explained in the template's guides.

**Status:** written up to phase H. Everything here was built and checked on AWS in the live test (2026-12-27):
the 23 points of the checklist, the load test with Karpenter and the HPA, a deploy and a rollback, then the teardown
([project-notes.md](project-notes.md), phase H).

## The big picture

Two diagrams, so each stays readable in GitHub's page width: the path of a request at run time, then how the parts
get there (deploys, secrets, images). Each sits in the network it runs in. GitHub's diagram viewer can pan and zoom
with the buttons at its corner; the full-screen button does not always work there.

### A request at run time

```mermaid
flowchart TB
  user(["Browser"])

  subgraph edge["AWS, global: outside the VPC"]
    cf["CloudFront<br/>https://&lt;id&gt;.cloudfront.net"]
  end

  subgraph regional["AWS, eu-west-1: outside the VPC"]
    s3[("S3: the frontend build<br/>+ config.json")]
    cognito["Cognito<br/>managed login, token endpoint"]
    lambda["Lambda: Pre Token<br/>Generation V2"]
  end

  subgraph vpc["VPC, private subnets: no public address"]
    vpco["CloudFront VPC origin<br/>(its network interfaces)"]
    nlb["Internal NLB"]
    subgraph eks["EKS cluster"]
      envoy["Envoy Gateway<br/>HTTPRoute /api/*"]
      api["API pods, 2-6<br/>port 8080"]
    end
    rds[("RDS PostgreSQL 18<br/>TLS only")]
  end

  user -- "1. /, /week, /config.json" --> cf
  cf -- "OAC, signed" --> s3
  user -- "2. sign-in, tokens" --> cognito
  cognito -- "each token" --> lambda
  user -- "3. /api/* + bearer token" --> cf
  cf -- "/api/*, not cached" --> vpco
  vpco --> nlb --> envoy --> api
  api -- "5432, verify-full" --> rds
  api -. "public keys (JWKS)<br/>via the NAT gateway" .-> cognito
```

### Deploys, secrets and images

```mermaid
flowchart TB
  subgraph github["GitHub"]
    repo["Repository<br/>k8s/apps, apps/"]
    actions["GitHub Actions"]
    ghcr["GHCR: the API image"]
  end

  subgraph regional["AWS, eu-west-1: outside the VPC"]
    s3[("S3 + CloudFront<br/>the frontend")]
    sm[("Secrets Manager<br/>timeledger/*")]
  end

  subgraph vpc["VPC"]
    nat["NAT gateway<br/>public subnet"]
    subgraph eks["EKS cluster, private subnets"]
      argo["Argo CD"]
      eso["External Secrets"]
      pods["API pods, Jobs"]
    end
  end

  actions -- "OIDC role:<br/>upload, invalidate" --> s3
  actions -- "push" --> ghcr
  argo -- "pulls the manifests" --> nat
  nat --> repo
  argo -- "applies" --> pods
  eso -- "reads, Pod Identity" --> sm
  eso -- "Kubernetes Secrets" --> pods
  pods -- "image pull" --> nat
  nat --> ghcr
```

## Where each part lives, and who makes it

| Part                                  | Where it runs                                                                      | Made by                                   | Phase    |
| ------------------------------------- | ---------------------------------------------------------------------------------- | ----------------------------------------- | -------- |
| VPC, subnets, NAT gateway, EKS        | eu-west-1, the template's VPC                                                      | `terraform/infra`                         | template |
| Envoy Gateway and its internal NLB    | private subnets; the NLB is made by the LB controller                              | `terraform/platform`                      | template |
| Argo CD, Karpenter, observability     | in the cluster                                                                     | `terraform/platform`                      | template |
| RDS PostgreSQL                        | private subnets, only the nodes' security group may connect                        | `terraform/app/database.tf`               | C1       |
| the four secrets                      | Secrets Manager (regional, outside the VPC)                                        | `terraform/app/secrets.tf`                | C1, C2   |
| External Secrets                      | in the cluster, its own namespace                                                  | `terraform/app/external-secrets.tf`       | C1       |
| Cognito, its domain, the trigger      | regional services, outside the VPC                                                 | `terraform/app/identity.tf`               | C2       |
| S3 bucket, CloudFront, VPC origin     | S3 regional; CloudFront global; the VPC origin's interfaces in the private subnets | `terraform/app/frontend.tf`, `api.tf`     | C2       |
| the frontend deploy role              | IAM (global)                                                                       | `terraform/app/iam.tf`                    | C2       |
| API, Jobs, HTTPRoute, ExternalSecrets | in the cluster, namespace `timeledger`                                             | `k8s/apps/timeledger`, applied by Argo CD | E        |
| the deploy workflows, the image       | GitHub Actions, GHCR                                                               | `.github/workflows`                       | F        |

**Nothing of the app has a public address in the VPC.** The only way in from the internet is CloudFront: the NLB is
internal, RDS is private, and the pods are in private subnets. Outbound traffic (the image pull, git, Secrets
Manager, Cognito's keys) leaves through the NAT gateway.

## A page load and an API call

1. The browser asks `https://<id>.cloudfront.net/week`. CloudFront's function turns a path without a dot into
   `/index.html`; S3 answers through Origin Access Control (the bucket is private). CloudFront adds the security
   headers from `apps/frontend/security-headers.json`.
2. The app loads `/config.json` (written by Terraform: the issuer and the client id) and starts the sign-in.
3. `GET /api/week/...` with `Authorization: Bearer <access token>`: CloudFront's `/api/*` behavior sends it, uncached,
   through the VPC origin to the internal NLB, then Envoy, then an API pod.
4. The API checks the token with Cognito's public keys, finds the tenant in it, and reads the data from RDS as the app
   role; row-level security shows only that tenant's rows.

## Signing in

```mermaid
sequenceDiagram
  autonumber
  participant B as Browser (the app)
  participant CF as CloudFront
  participant C as Cognito (sign-in domain)
  participant L as Lambda trigger
  participant A as API

  B->>CF: GET /config.json
  CF-->>B: issuer + client id
  B->>C: /oauth2/authorize (code flow, PKCE)
  Note over B,C: the managed login page: e-mail + password
  C-->>B: redirect back with a code
  B->>C: POST /oauth2/token (code + PKCE verifier)
  C->>L: build the tokens
  L-->>C: + tenant_id, email, email_verified in the access token
  C-->>B: access token (5 min) + refresh token (rotating)
  B->>CF: /api/me, Authorization: Bearer
  CF->>A: through the VPC origin, NLB, Envoy
  A-->>B: the member (tenant from the token, role from the database)
  Note over B,C: every ~5 minutes: POST /oauth2/token with the refresh token, a new pair back
```

The browser talks to two Cognito origins: the issuer (`cognito-idp.<region>.amazonaws.com`: discovery, keys) and the
sign-in domain (`<prefix>.auth.<region>.amazoncognito.com`: the login page, `/oauth2/token`). That is why the CSP's
`connect-src` has both (notes, C2).

## Secrets: from Terraform to the pod

```mermaid
flowchart LR
  tf["terraform apply<br/>(ephemeral passwords)"] -- "write-only" --> sm[("Secrets Manager<br/>db-admin, db-owner,<br/>db-app, config")]
  tf -- "write-only" --> rds[("RDS master user")]
  sm -- "Pod Identity, read only" --> eso["External Secrets"]
  eso --> k8s["Kubernetes Secrets<br/>(namespace timeledger)"]
  k8s -- "db-admin" --> boot["bootstrap Job: roles, schema"]
  k8s -- "db-owner" --> mig["migrate Job: Flyway"]
  k8s -- "db-app + config" --> api["API pods"]
```

The passwords are in no Terraform plan and no state; each process gets only its own secret (notes, C1).
