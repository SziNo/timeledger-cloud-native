package io.github.szino.timeledger.security;

import io.github.szino.timeledger.tenant.TenantContext;
import io.github.szino.timeledger.web.Problems;
import io.github.szino.timeledger.web.RequestLogFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * After the token is verified: sets the tenant from the token's claim for the rest of the request
 * ({@link TenantContext#runAs}), finds the member, and replaces the authentication with the
 * member's role. A valid token without an active membership gets a 403 problem.
 */
final class MembershipFilter extends OncePerRequestFilter {

  private final Memberships memberships;
  private final String tenantClaim;
  private final SecurityContextHolderStrategy contexts =
      SecurityContextHolder.getContextHolderStrategy();

  MembershipFilter(Memberships memberships, String tenantClaim) {
    this.memberships = memberships;
    this.tenantClaim = tenantClaim;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication authentication = contexts.getContext().getAuthentication();
    if (!(authentication instanceof JwtAuthenticationToken token)) {
      // No token: a public route, or the authorization rules answer 401.
      chain.doFilter(request, response);
      return;
    }
    // The validators have checked that the claim is a UUID.
    UUID tenant = UUID.fromString(token.getToken().getClaimAsString(tenantClaim));
    request.setAttribute(RequestLogFilter.TENANT_ATTRIBUTE, tenant.toString());
    try {
      inTenant(tenant, token, request, response, chain);
    } catch (IOException | ServletException | RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new ServletException(e);
    }
  }

  private void inTenant(
      UUID tenant,
      JwtAuthenticationToken token,
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain)
      throws Exception {
    TenantContext.<Exception>runAs(
        tenant,
        () -> {
          Memberships.Outcome outcome =
              memberships.resolve(
                  token.getToken().getSubject(),
                  token.getToken().getClaimAsString("email"),
                  Boolean.TRUE.equals(token.getToken().getClaimAsBoolean("email_verified")));
          switch (outcome) {
            case Memberships.Outcome.Refused refused ->
                Problems.write(
                    request, response, HttpStatus.FORBIDDEN, refused.type(), refused.detail());
            case Memberships.Outcome.Allowed allowed -> {
              SecurityContext context = contexts.createEmptyContext();
              context.setAuthentication(
                  new MemberAuthentication(allowed.member(), token.getToken()));
              contexts.setContext(context);
              chain.doFilter(request, response);
            }
          }
        });
  }
}
