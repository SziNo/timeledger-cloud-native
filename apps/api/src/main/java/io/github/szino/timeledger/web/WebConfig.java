package io.github.szino.timeledger.web;

import io.github.szino.timeledger.config.TimeledgerProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * The servlet filters, in a fixed order, before Spring Security (which arrives in A3): first the
 * client address, then the request log, so the log sees the real client and also logs the requests
 * that the security filters refuse.
 */
@Configuration(proxyBeanMethods = false)
class WebConfig {

  static final int CLIENT_IP_ORDER = Ordered.HIGHEST_PRECEDENCE;
  static final int REQUEST_LOG_ORDER = Ordered.HIGHEST_PRECEDENCE + 1;

  @Bean
  FilterRegistrationBean<ClientIpFilter> clientIpFilter(TimeledgerProperties properties) {
    var registration =
        new FilterRegistrationBean<>(
            new ClientIpFilter(TrustedProxies.parse(properties.trusted().proxies())));
    registration.setOrder(CLIENT_IP_ORDER);
    return registration;
  }

  @Bean
  FilterRegistrationBean<RequestLogFilter> requestLogFilter() {
    var registration = new FilterRegistrationBean<>(new RequestLogFilter());
    registration.setOrder(REQUEST_LOG_ORDER);
    return registration;
  }
}
