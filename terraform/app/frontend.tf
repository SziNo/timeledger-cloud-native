# ==========================================================================================
# The frontend: the built Angular app (static files) in a private S3 bucket, served by CloudFront.
# Nobody reaches the bucket directly: only this CloudFront distribution may read it (OAC).
# The address is CloudFront's own: https://<id>.cloudfront.net (no domain of our own, no certificate to manage).
# ==========================================================================================

data "aws_caller_identity" "current" {} # this account's id: only for the bucket's unique name

locals {
  # The app's address: CloudFront's own domain. Cognito's app client sends the browser back here (identity.tf).
  frontend_url = "https://${aws_cloudfront_distribution.frontend.domain_name}"
}

# ---------- The bucket ----------
# Bucket names are global across all AWS accounts: the account ID and the region make it unique
# (the same pattern as the state bucket).
resource "aws_s3_bucket" "frontend" {
  bucket = "${var.project_name}-frontend-${data.aws_caller_identity.current.account_id}-${var.region}"

  # A lab: the files are only a build output (CI uploads them again), so destroy may empty the bucket.
  force_destroy = true
}

# All four switches on: no public ACL, no public bucket policy, whatever is written later.
resource "aws_s3_bucket_public_access_block" "frontend" {
  bucket = aws_s3_bucket.frontend.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# ACLs off: only the bucket policy decides who may read (the default for new buckets, written out).
resource "aws_s3_bucket_ownership_controls" "frontend" {
  bucket = aws_s3_bucket.frontend.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

# Encrypted with S3's own key (SSE-S3): free, and CloudFront can read it through OAC without a KMS key policy.
resource "aws_s3_bucket_server_side_encryption_configuration" "frontend" {
  bucket = aws_s3_bucket.frontend.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# ---------- Who may read it: only our distribution ----------
# Origin Access Control: CloudFront signs every request to S3 (SigV4), S3 checks the signature.
resource "aws_cloudfront_origin_access_control" "frontend" {
  name                              = "${var.project_name}-frontend"
  description                       = "CloudFront reads the frontend bucket"
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

data "aws_iam_policy_document" "frontend_bucket" {
  statement {
    sid       = "CloudFrontReadsTheFiles"
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.frontend.arn}/*"]

    principals {
      type        = "Service"
      identifiers = ["cloudfront.amazonaws.com"]
    }

    # Not any CloudFront distribution of any account: only this one.
    condition {
      test     = "StringEquals"
      variable = "AWS:SourceArn"
      values   = [aws_cloudfront_distribution.frontend.arn]
    }
  }
}

resource "aws_s3_bucket_policy" "frontend" {
  bucket = aws_s3_bucket.frontend.id
  policy = data.aws_iam_policy_document.frontend_bucket.json

  # The public access block first: with it, a policy that made the bucket public would be refused.
  depends_on = [aws_s3_bucket_public_access_block.frontend]
}

# ---------- The SPA routes ----------
resource "aws_cloudfront_function" "spa_routing" {
  name    = "${var.project_name}-spa-routing"
  runtime = "cloudfront-js-2.0"
  comment = "Angular routes without a file (/week) get index.html"
  publish = true
  code    = file("${path.module}/functions/spa-routing.js")
}

# ---------- The distribution ----------
# AWS's managed policies, looked up by name: caching for static files.
data "aws_cloudfront_cache_policy" "caching_optimized" {
  name = "Managed-CachingOptimized"
}

# ---------- The security headers: from the app's own file, apps/frontend/security-headers.json ----------
# One source for the local edge (nginx, made by apps/frontend/scripts/security-headers.mjs) and for CloudFront
# (made here). {identity-provider} becomes BOTH Cognito origins (identity.tf): the issuer and the sign-in domain.
locals {
  security_headers = jsondecode(file("${path.module}/../../apps/frontend/security-headers.json"))

  # "directive source source": a placeholder becomes its list of origins. Terraform walks a map in key order,
  # so the directives come sorted, not in the file's order: the order of CSP directives does not matter.
  csp_directives = [
    for directive, sources in local.security_headers.contentSecurityPolicy : join(" ", concat(
      [directive],
      flatten([for source in sources : source == "{identity-provider}" ? local.identity_origins : [source]]),
    ))
  ]
  content_security_policy = join("; ", local.csp_directives)

  # The other headers. CloudFront has a field of its own for each security header (a custom header may not
  # carry one), so the values are taken apart here, and the checks below stop on anything not understood.
  other_headers = local.security_headers.headers
  hsts          = local.other_headers["Strict-Transport-Security"] # max-age=<seconds>; includeSubDomains
  known_headers = ["Permissions-Policy", "Referrer-Policy", "Strict-Transport-Security", "X-Content-Type-Options"]
}

resource "aws_cloudfront_response_headers_policy" "security" {
  name    = "${var.project_name}-security-headers"                               # the policy's name in CloudFront
  comment = "From apps/frontend/security-headers.json: CSP, HSTS, nosniff, more" # shown in the console

  security_headers_config {
    # What the browser may load and from where. The most important XSS defence.
    content_security_policy {
      content_security_policy = local.content_security_policy
      override                = true # replaces the header if the origin (the API) sent one
    }

    # HTTPS only (HSTS), as long as the file says. No preload: decided when the app has its own domain.
    strict_transport_security {
      access_control_max_age_sec = tonumber(regex("max-age=([0-9]+)", local.hsts)[0])
      include_subdomains         = strcontains(local.hsts, "includeSubDomains")
      preload                    = strcontains(local.hsts, "preload")
      override                   = true
    }

    # The browser must not guess a file's type: a text file is never run as a script.
    content_type_options {
      override = true # X-Content-Type-Options: nosniff (the only value; checked below)
    }

    # What other sites learn in the Referer header.
    referrer_policy {
      referrer_policy = local.other_headers["Referrer-Policy"] # no-referrer: nothing at all
      override        = true
    }
  }

  # Not a security header to CloudFront: a custom header.
  custom_headers_config {
    items {
      header   = "Permissions-Policy" # the browser features the app never uses: camera, microphone, ...
      value    = local.other_headers["Permissions-Policy"]
      override = true
    }
  }

  lifecycle {
    # The generator's rule: stop on anything not understood rather than serve a weaker policy.
    precondition {
      condition     = toset(keys(local.other_headers)) == toset(local.known_headers)
      error_message = "security-headers.json has a header this policy does not map (or misses one): change frontend.tf with it."
    }
    precondition {
      condition     = !strcontains(local.content_security_policy, "{")
      error_message = "The CSP still has a {placeholder} after filling in {identity-provider}: frontend.tf does not know it."
    }
    precondition {
      condition     = can(regex("^max-age=[0-9]+(; includeSubDomains)?(; preload)?$", local.hsts))
      error_message = "Strict-Transport-Security in security-headers.json has a form frontend.tf does not understand."
    }
    precondition {
      condition     = local.other_headers["X-Content-Type-Options"] == "nosniff"
      error_message = "X-Content-Type-Options can only be nosniff in CloudFront."
    }
  }
}

# ---------- config.json: the environment's settings for the one build ----------
# The build reads /config.json at start (apps/frontend/src/app/auth/auth.config.ts): the issuer and the client id.
# Terraform knows both, so Terraform writes it. The deploy workflow (phase F) uploads the build WITHOUT its own
# config.json (that one points to the local Keycloak) and may not touch this one (iam.tf).
resource "aws_s3_object" "config" {
  bucket       = aws_s3_bucket.frontend.id
  key          = "config.json"
  content_type = "application/json"

  # Read again on every start: a new client id must not wait for a cache to expire.
  cache_control = "no-cache"

  content = jsonencode({
    authority = local.cognito_issuer                # the issuer: discovery at <authority>/.well-known/openid-configuration
    clientId  = aws_cognito_user_pool_client.web.id # the app client (identity.tf)
  })
}

resource "aws_cloudfront_distribution" "frontend" {
  enabled = true
  # The name shown in the console's list of distributions.
  comment = "${var.project_name}: frontend (S3) and API (Gateway)"
  # What https://<id>.cloudfront.net/ (no path) returns.
  default_root_object = "index.html"
  # Edge locations in Europe and North America only: the cheapest price class.
  price_class = "PriceClass_100"
  # HTTP/2 and HTTP/3 (QUIC) to the browsers: fewer round trips. And answers on IPv6 too, at no extra cost.
  http_version    = "http2and3"
  is_ipv6_enabled = true

  # ---------- Where the files come from: an "origin" (the second one below: the Gateway) ----------
  origin {
    # Our own label: the behaviors below refer to the origin by it.
    origin_id = "frontend-s3"
    # The bucket's address in its region.
    domain_name = aws_s3_bucket.frontend.bucket_regional_domain_name
    # Sign every request to the bucket (the OAC above): this is what the bucket policy lets in.
    origin_access_control_id = aws_cloudfront_origin_access_control.frontend.id
  }

  # The second origin: the platform's Gateway through the VPC origin (api.tf).
  origin {
    # Our own label: the /api/* behavior below refers to the origin by it.
    origin_id = "gateway-nlb"
    # The NLB's DNS name. It is private, but CloudFront resolves it inside the VPC.
    domain_name = data.aws_lb.gateway.dns_name

    vpc_origin_config {
      vpc_origin_id = aws_cloudfront_vpc_origin.gateway.id
    }
  }

  # ---------- What to do with a request: a "behavior" (this one: every path; /api/* is below) ----------
  default_cache_behavior {
    # Send the request to the origin above.
    target_origin_id = "frontend-s3"
    # http:// gets a 301 redirect to https://.
    viewer_protocol_policy = "redirect-to-https"
    # Read only: static files take no POST or DELETE. Both methods are cached at the edge.
    # The hashed files (main-<hash>.js) may stay long; index.html and config.json say no-cache (config.json: above; index.html: the deploy, phase F).
    allowed_methods = ["GET", "HEAD"]
    cached_methods  = ["GET", "HEAD"]
    # gzip / brotli for the browsers that accept it: smaller JS and CSS.
    compress = true

    # How long an edge location keeps a file, and what the cache key is (AWS-managed: the path only).
    cache_policy_id = data.aws_cloudfront_cache_policy.caching_optimized.id
    # Headers added to every answer: CSP, HSTS, X-Content-Type-Options, X-Frame-Options, Referrer-Policy...
    response_headers_policy_id = aws_cloudfront_response_headers_policy.security.id

    # Runs before the cache is even checked: /week becomes /index.html (functions/spa-routing.js).
    function_association {
      event_type   = "viewer-request"
      function_arn = aws_cloudfront_function.spa_routing.arn
    }
  }

  # ---------- /api/*: to the backend (the API serves only /api/* on 8080; 8081 with /healthz, /readyz, /metrics stays inside the cluster) ----------
  # An ordered behavior is checked before the default one: /api/* goes here, everything else to S3.
  ordered_cache_behavior {
    path_pattern     = "/api/*"
    target_origin_id = "gateway-nlb"
    # https-only, not redirect-to-https: a 301 for a POST would make the browser send it again as a GET.
    viewer_protocol_policy = "https-only"
    # Every method: the API writes (POST, PATCH, DELETE). Only GET and HEAD could be cached at all.
    allowed_methods = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
    cached_methods  = ["GET", "HEAD"]
    compress        = true

    # Nothing cached: the answers belong to the logged-in user (api.tf).
    cache_policy_id = data.aws_cloudfront_cache_policy.caching_disabled.id
    # The whole request passed on: Host, Authorization, cookies, query strings (api.tf).
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer.id
    # The same security headers as the frontend's answers.
    response_headers_policy_id = aws_cloudfront_response_headers_policy.security.id
  }

  # A required block: no country is blocked.
  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  # CloudFront's own certificate for *.cloudfront.net: no domain, no ACM certificate.
  viewer_certificate {
    cloudfront_default_certificate = true
  }
}
