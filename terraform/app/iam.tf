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
