package io.github.szino.timeledger.ops;

import io.github.szino.timeledger.TimeledgerApplication;
import io.github.szino.timeledger.tenant.TenantContext;
import java.io.PrintStream;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code add-member} command: adds a person to a tenant by e-mail, with a role. The first
 * sign-in with a verified address of that e-mail links the membership to the person.
 *
 * <p>It runs the API's context without the web server, as the app role, through {@link
 * TenantContext#runAs}: row-level security applies, and it needs no owner password.
 *
 * <pre>
 * add-member --tenant=ID --email=ADDRESS --name="Display Name" --role=admin|manager|member
 *            [--approver=E-MAIL]
 * </pre>
 */
public final class AddMemberCommand {

  static final Set<String> ROLES = Set.of("admin", "manager", "member");

  private static final Logger log = LoggerFactory.getLogger(AddMemberCommand.class);

  private AddMemberCommand() {}

  /** What the new member looks like. */
  record NewMember(
      UUID tenant, String email, String name, String role, Optional<String> approverEmail) {}

  /** A reason not to add the member, found in the database. */
  static final class Refused extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Refused(String message) {
      super(message);
    }
  }

  /**
   * Adds the member.
   *
   * @return 0 when they were added, 1 when the database refused (no such tenant, a member with this
   *     e-mail exists, a wrong approver), 64 for a wrong command line
   */
  public static int run(String[] args, PrintStream err) {
    Options options;
    NewMember member;
    try {
      options = new Options(args, Set.of("tenant", "email", "name", "role", "approver"));
      member = parse(options);
    } catch (Options.UsageException e) {
      err.println(e.getMessage());
      err.println(
          "Usage: add-member --tenant=ID --email=ADDRESS --name=NAME --role=admin|manager|member"
              + " [--approver=E-MAIL]");
      return SeedDemoCommand.EXIT_USAGE;
    }
    SpringApplication application = new SpringApplication(TimeledgerApplication.class);
    application.setWebApplicationType(WebApplicationType.NONE);
    try (ConfigurableApplicationContext context = application.run(options.rest())) {
      UUID id =
          TenantContext.callAs(
              member.tenant(),
              () ->
                  context
                      .getBean(TransactionTemplate.class)
                      .execute(status -> add(context.getBean(JdbcClient.class), member)));
      log.atInfo()
          .setMessage("Member added: {} ({}) to tenant {}")
          .addArgument(member.email())
          .addArgument(member.role())
          .addArgument(member.tenant())
          .addKeyValue("memberId", id.toString())
          .addKeyValue("tenantId", member.tenant().toString())
          .log();
      return 0;
    } catch (Refused e) {
      log.error("The member was not added: {}", e.getMessage());
      return 1;
    }
  }

  static NewMember parse(Options options) throws Options.UsageException {
    UUID tenant;
    try {
      tenant = UUID.fromString(options.required("tenant"));
    } catch (IllegalArgumentException e) {
      throw new Options.UsageException("--tenant must be a tenant id (a UUID).");
    }
    String email = options.required("email");
    if (email.length() < 3 || email.length() > 320 || email.indexOf('@') < 1) {
      throw new Options.UsageException("--email must be an e-mail address: " + email);
    }
    String name = options.required("name");
    if (name.length() > 200) {
      throw new Options.UsageException("--name must be at most 200 characters.");
    }
    String role = options.required("role").toLowerCase(Locale.ROOT);
    if (!ROLES.contains(role)) {
      throw new Options.UsageException("--role must be admin, manager or member.");
    }
    return new NewMember(tenant, email, name, role, options.optional("approver"));
  }

  /** Runs in one transaction of the member's tenant. */
  static UUID add(JdbcClient jdbc, NewMember member) {
    // Row-level security hides other tenants: an unknown id and another tenant look the same.
    if (jdbc.sql("select count(*) from tenants").query(Long.class).single() == 0) {
      throw new Refused("There is no tenant " + member.tenant() + ".");
    }
    UUID approver = null;
    if (member.approverEmail().isPresent()) {
      String email = member.approverEmail().get();
      approver =
          jdbc.sql(
                  """
                  select id from members
                   where lower(email) = lower(:email) and active and role in ('admin', 'manager')\
                  """)
              .param("email", email)
              .query(UUID.class)
              .optional()
              .orElseThrow(() ->
                  new Refused(
                      "The approver must be an active admin or manager of the tenant: " + email));
    }
    UUID id;
    try {
      id =
          jdbc.sql(
                  """
                  insert into members (tenant_id, email, display_name, role, approver_id)
                  values (:tenant, :email, :name, :role, :approver)
                  returning id\
                  """)
              .param("tenant", member.tenant())
              .param("email", member.email())
              .param("name", member.name())
              .param("role", member.role())
              .param("approver", approver)
              .query(UUID.class)
              .single();
    } catch (DuplicateKeyException e) {
      throw new Refused("The tenant already has a member with the e-mail " + member.email() + ".");
    }
    jdbc.sql(
            """
            insert into audit_log (tenant_id, action, entity_type, entity_id, details)
            values (:tenant, 'member.added', 'member', :id, jsonb_build_object('role', :role::text))\
            """)
        .param("tenant", member.tenant())
        .param("id", id)
        .param("role", member.role())
        .update();
    return id;
  }
}
