package io.github.szino.timeledger.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import io.github.szino.timeledger.web.Problems;
import jakarta.servlet.DispatcherType;
import java.net.MalformedURLException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Sign-in for {@code /api}: a bearer access token from the identity provider on every request
 * (stateless, no session, no cookie, so no CSRF token either), then the member's role from the
 * database. Only for the web application: the operator commands need none of it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(AuthProperties.class)
@EnableMethodSecurity
class SecurityConfig {

  private static final Logger LOG = LoggerFactory.getLogger(SecurityConfig.class);

  @Bean
  SecurityFilterChain api(
      HttpSecurity http, JwtDecoder decoder, AuthProperties auth, Memberships memberships)
      throws Exception {
    AuthenticationEntryPoint unauthorized = SecurityConfig::unauthorized;
    AccessDeniedHandler forbidden =
        (request, response, denied) ->
            Problems.write(
                request,
                response,
                HttpStatus.FORBIDDEN,
                "about:blank",
                "Your role does not allow this.");
    http.authorizeHttpRequests(requests ->
            requests
                .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD)
                .permitAll()
                .requestMatchers("/api/version")
                .permitAll()
                .requestMatchers("/api/**")
                .hasRole("MEMBER")
                // Everything else on this port is a 404 problem, which needs no token.
                .anyRequest()
                .permitAll())
        .oauth2ResourceServer(server ->
            server
                .jwt(jwt -> jwt.decoder(decoder))
                .authenticationEntryPoint(unauthorized)
                .accessDeniedHandler(forbidden))
        .exceptionHandling(handling ->
            handling.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
        .addFilterAfter(
            new MembershipFilter(memberships, auth.tenant().claim()),
            BearerTokenAuthenticationFilter.class)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(csrf -> csrf.disable())
        .requestCache(cache -> cache.disable())
        .formLogin(form -> form.disable())
        .httpBasic(basic -> basic.disable())
        .logout(logout -> logout.disable());
    return http.build();
  }

  /** 401 with {@code WWW-Authenticate: Bearer ...} (RFC 6750) and a problem body. */
  private static void unauthorized(
      jakarta.servlet.http.HttpServletRequest request,
      jakarta.servlet.http.HttpServletResponse response,
      org.springframework.security.core.AuthenticationException failure)
      throws java.io.IOException {
    new BearerTokenAuthenticationEntryPoint().commence(request, response, failure);
    Problems.write(
        request,
        response,
        HttpStatus.UNAUTHORIZED,
        "about:blank",
        "A valid access token is required.");
  }

  /**
   * RS256 only: tokens with {@code none} or an HMAC algorithm are refused. The keys come from the
   * JWKS URI when the first token arrives (never at start), are cached, and are read again for an
   * unknown key id, which is how a key rotation reaches us. Nimbus limits those extra reads, so a
   * flood of made-up key ids cannot flood the identity provider.
   */
  @Bean
  JwtDecoder jwtDecoder(AuthProperties auth) throws MalformedURLException {
    // Short timeouts: a hanging identity provider must not hold the request threads.
    JWKSource<SecurityContext> keys =
        JWKSourceBuilder.create(
                URI.create(auth.jwks().uri()).toURL(),
                new DefaultResourceRetriever(2_000, 3_000, 512 * 1024))
            .build();
    DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
    processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, keys));
    // The claims are checked by TokenValidators (Nimbus's own check would allow 60 s of skew).
    processor.setJWTClaimsSetVerifier((claims, context) -> {});
    NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
    decoder.setJwtValidator(TokenValidators.of(auth));
    return token -> {
      try {
        return decoder.decode(token);
      } catch (BadJwtException bad) {
        throw bad;
      } catch (JwtException noKeys) {
        // The keys could not be read: the provider is down, or a burst of unknown key ids hit
        // Nimbus's limit. Spring would answer 500; the request gets 401 instead, and the pod stays
        // ready, so an outage of the provider does not take every pod out of the load balancer.
        LOG.warn("Could not read the identity provider's keys: {}", noKeys.getMessage());
        throw new BadJwtException("The token cannot be checked now.", noKeys);
      }
    };
  }

  /** Roles nest: an admin can do all a manager can, a manager all a member can. */
  @Bean
  static RoleHierarchy roleHierarchy() {
    return RoleHierarchyImpl.withDefaultRolePrefix()
        .role("ADMIN")
        .implies("MANAGER")
        .role("MANAGER")
        .implies("MEMBER")
        .build();
  }
}
