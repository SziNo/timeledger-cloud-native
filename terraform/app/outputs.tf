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

# ---------- The frontend: what the deploy workflow needs (phase F) ----------
output "frontend_url" {
  description = "The app's address: CloudFront's own domain."
  value       = local.frontend_url
}

output "frontend_bucket_name" {
  description = "The bucket the deploy uploads the built frontend to (without config.json: Terraform writes that)."
  value       = aws_s3_bucket.frontend.bucket
}

output "cloudfront_distribution_id" {
  description = "The distribution: the deploy invalidates index.html here after an upload."
  value       = aws_cloudfront_distribution.frontend.id
}

# ---------- Identity: for creating users (admin-create-user) and for checking ----------
output "cognito_user_pool_id" {
  description = "The user pool: aws cognito-idp admin-create-user --user-pool-id <this> ... (with custom:tenant_id)."
  value       = aws_cognito_user_pool.this.id
}

output "cognito_issuer" {
  description = "The tokens' issuer (TIMELEDGER_AUTH_ISSUER, and the authority in config.json)."
  value       = local.cognito_issuer
}

output "cognito_sign_in_domain" {
  description = "The managed login pages and the token endpoint."
  value       = local.cognito_domain_url
}

output "content_security_policy" {
  description = "The CSP CloudFront sends, made from apps/frontend/security-headers.json: compare with the browser."
  value       = local.content_security_policy
}

# ---------- The roles ----------
output "github_frontend_role_arn" {
  description = "GitHub Actions assumes this role to upload the frontend (phase F)."
  value       = aws_iam_role.github_frontend.arn
}

output "external_secrets_role_arn" {
  description = "External Secrets' Pod Identity role (reads the four secrets)."
  value       = module.external_secrets_role.role_arn
}
