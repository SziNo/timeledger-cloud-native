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
