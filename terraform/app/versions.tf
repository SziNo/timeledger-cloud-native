terraform {
  required_version = "~> 1.16" # the same Terraform version as the other roots

  required_providers {
    aws = {
      source  = "hashicorp/aws" # RDS, Secrets Manager, IAM (C1); Cognito, S3, CloudFront (C2)
      version = "~> 6.0"        # the same major version as the other roots
    }
    random = {
      source  = "hashicorp/random" # the database passwords (secrets.tf)
      version = "~> 3.7"           # 3.7+: ephemeral random_password, never written to the state
    }
    kubernetes = {
      source  = "hashicorp/kubernetes" # the External Secrets operator's namespace
      version = "~> 3.0"               # the same major version as terraform/platform
    }
    archive = {
      source  = "hashicorp/archive" # zips the Cognito trigger's source file (identity.tf)
      version = "~> 2.0"            # the same as terraform/account
    }
    helm = {
      source  = "hashicorp/helm" # the External Secrets operator: cluster-wide, so Terraform, not Argo CD
      version = "~> 3.0"         # the same major version as terraform/platform
    }
  }

  # Partial configuration, like infra and platform: the bucket comes from backend.hcl.
  backend "s3" {
    key          = "app/terraform.tfstate" # the same bucket, its own key: destroyed and rebuilt on its own
    use_lockfile = true                    # a lock file next to the state in S3: no two applies at once
    encrypt      = true                    # the state is encrypted at rest
  }
}
