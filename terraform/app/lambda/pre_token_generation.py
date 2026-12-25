"""Cognito Pre Token Generation trigger, event version 2 (V2_0): puts the tenant and the e-mail into the ACCESS token.

The API reads only access tokens (it refuses ID tokens), and Cognito puts custom attributes and email_verified only
into the ID token. This trigger copies three user attributes into the access token, at sign-in AND at every refresh:

  custom:tenant_id -> TENANT_CLAIM (tenant_id): the API's TIMELEDGER_AUTH_TENANT_CLAIM, the same name from Terraform
  email            -> email
  email_verified   -> email_verified, as a JSON boolean (Cognito keeps attributes as text: "true")

A user without a tenant gets no tenant claim: the API refuses such a token (401), so nothing is decided here.
No AWS calls, no dependencies: it only reads the event Cognito sends and answers within Cognito's 5 seconds.
"""

import os

TENANT_CLAIM = os.environ["TENANT_CLAIM"]  # set by Terraform (identity.tf): a missing value stops at the first call


def handler(event, context):
    attributes = event["request"]["userAttributes"]  # every attribute of the user, as text
    claims = {}

    tenant = attributes.get("custom:tenant_id")  # set once, by an administrator, when the user is created
    if tenant:
        claims[TENANT_CLAIM] = tenant

    if "email" in attributes:
        claims["email"] = attributes["email"]
    if "email_verified" in attributes:
        claims["email_verified"] = attributes["email_verified"] == "true"  # "true"/"false" -> true/false

    # Only the access token changes; the ID token stays as Cognito makes it.
    event["response"]["claimsAndScopeOverrideDetails"] = {
        "accessTokenGeneration": {"claimsToAddOrOverride": claims},
    }
    return event
