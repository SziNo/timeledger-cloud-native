package io.github.szino.timeledger.security;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds the member of a token in the tenant that {@code TenantContext} is set to, and links a
 * member added by e-mail to the token's {@code sub} at their first sign-in.
 */
@Service
public class Memberships {

  /** The answer for one token. */
  sealed interface Outcome {
    record Allowed(Member member) implements Outcome {}

    record Refused(String type, String detail) implements Outcome {}
  }

  static final String NO_MEMBERSHIP = "urn:timeledger:problem:no-membership";
  static final String EMAIL_NOT_VERIFIED = "urn:timeledger:problem:email-not-verified";
  static final String DEACTIVATED = "urn:timeledger:problem:member-deactivated";

  private record Row(
      UUID id, UUID tenantId, String email, String displayName, String role, boolean active) {
    Member member() {
      return new Member(id, tenantId, email, displayName, role);
    }
  }

  private final JdbcClient jdbc;
  private final TransactionTemplate transaction;

  Memberships(JdbcClient jdbc, TransactionTemplate transaction) {
    this.jdbc = jdbc;
    this.transaction = transaction;
  }

  /** Must run inside {@code TenantContext.runAs} with the token's tenant. */
  Outcome resolve(String sub, String email, boolean emailVerified) {
    return transaction.execute(status -> resolveInTransaction(sub, email, emailVerified));
  }

  private Outcome resolveInTransaction(String sub, String email, boolean emailVerified) {
    Optional<Row> member = bySub(sub);
    if (member.isEmpty()) {
      if (email == null || email.isBlank()) {
        return new Outcome.Refused(NO_MEMBERSHIP, "You are not a member of this organisation.");
      }
      if (!emailVerified) {
        // Linking by an unverified address would let anyone claim someone else's membership.
        return new Outcome.Refused(
            EMAIL_NOT_VERIFIED, "Your e-mail address is not verified at the identity provider.");
      }
      member = link(sub, email);
      if (member.isPresent()) {
        jdbc.sql(
                """
                insert into audit_log (tenant_id, actor_id, action, entity_type, entity_id)
                values (:tenant, :member, 'member.linked', 'member', :member)\
                """)
            .param("tenant", member.get().tenantId())
            .param("member", member.get().id())
            .update();
      } else {
        // A parallel first request may have linked it a moment ago.
        member = bySub(sub);
      }
    }
    if (member.isEmpty()) {
      return new Outcome.Refused(NO_MEMBERSHIP, "You are not a member of this organisation.");
    }
    if (!member.get().active()) {
      return new Outcome.Refused(DEACTIVATED, "Your membership has been deactivated.");
    }
    return new Outcome.Allowed(member.get().member());
  }

  private Optional<Row> bySub(String sub) {
    return jdbc.sql(
            "select id, tenant_id, email, display_name, role, active from members where sub = :sub")
        .param("sub", sub)
        .query(Row.class)
        .optional();
  }

  /** Links only a member without a {@code sub}: a link is made once and never overwritten. */
  private Optional<Row> link(String sub, String email) {
    return jdbc.sql(
            """
            update members set sub = :sub
             where lower(email) = lower(:email) and sub is null
            returning id, tenant_id, email, display_name, role, active\
            """)
        .param("sub", sub)
        .param("email", email)
        .query(Row.class)
        .optional();
  }

  /** The name of the tenant that {@code TenantContext} is set to. */
  public String tenantName() {
    return transaction.execute(
        status -> jdbc.sql("select name from tenants").query(String.class).single());
  }
}
