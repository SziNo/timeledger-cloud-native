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

  # With refresh token rotation on, Cognito refuses ALLOW_REFRESH_TOKEN_AUTH ("not a permitted ExplicitAuthFlow when
  # refresh token rotation is enabled", seen in the live test): the refresh goes through /oauth2/token (the managed
  # login, what the frontend uses) or GetTokensFromRefreshToken. SRP sends no password; the managed login does not
  # depend on this list.
  explicit_auth_flows = ["ALLOW_USER_SRP_AUTH"]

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
