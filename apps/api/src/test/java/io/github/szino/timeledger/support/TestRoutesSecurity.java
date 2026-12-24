package io.github.szino.timeledger.support;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Only in the tests: {@link TestRoutesController}'s plain routes need no token, so the tests of
 * logs, metrics, errors and shutdown stay about those things. The real rules apply to everything
 * else, and to the test routes under {@code /api/test-roles/}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class TestRoutesSecurity {

  @Bean
  @Order(0)
  SecurityFilterChain testRoutes(HttpSecurity http) throws Exception {
    return http.securityMatcher("/api/test-items/**", "/api/test-slow", "/api/test-fail")
        .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
        .csrf(csrf -> csrf.disable())
        .build();
  }
}
