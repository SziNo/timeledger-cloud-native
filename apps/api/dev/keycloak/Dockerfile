# The Keycloak image of the local stack, pinned in this one place: apps/compose.yaml builds the
# "keycloak" service from this file, and KeycloakIT reads the FROM line, so both always run the
# same image. Dependabot (docker, /apps/api/dev/keycloak) updates the tag and the digest together.
FROM quay.io/keycloak/keycloak:26.8.4-2@sha256:d6fa62cdbf02f731d58ecc23d26dc90d3696a7bd839d6452189ad19b454bb165
