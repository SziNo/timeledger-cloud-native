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

  # Where the pods find the RDS CA bundle (k8s/apps/timeledger mounts it there from a ConfigMap): the API and the
  # Jobs check the database's certificate against it (verify-full). The eu-west-1 bundle: the region's CAs only.
  rds_ca_path = "/etc/timeledger/rds-ca/eu-west-1-bundle.pem"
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
