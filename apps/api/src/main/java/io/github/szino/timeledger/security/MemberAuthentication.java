package io.github.szino.timeledger.security;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * A verified token of a known, active member. The authority is the member's role from the database
 * ({@code ROLE_ADMIN}, {@code ROLE_MANAGER}, {@code ROLE_MEMBER}), never from the token.
 */
final class MemberAuthentication extends AbstractAuthenticationToken {

  private final Member member;
  private final Jwt token;

  MemberAuthentication(Member member, Jwt token) {
    super(
        List.of(
            new SimpleGrantedAuthority(
                "ROLE_" + member.role().toUpperCase(java.util.Locale.ROOT))));
    this.member = member;
    this.token = token;
    setAuthenticated(true);
  }

  @Override
  public Member getPrincipal() {
    return member;
  }

  @Override
  public Jwt getCredentials() {
    return token;
  }
}
