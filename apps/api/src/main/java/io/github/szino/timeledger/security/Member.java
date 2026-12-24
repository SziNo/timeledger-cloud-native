package io.github.szino.timeledger.security;

import java.util.UUID;

/** The signed-in member: who they are in this tenant and their role. The request's principal. */
public record Member(UUID id, UUID tenantId, String email, String displayName, String role) {}
