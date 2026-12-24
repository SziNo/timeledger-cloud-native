package io.github.szino.timeledger.entries;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The clock "today" comes from (in the tenant's time zone); a test gives a fixed one
 * ({@code @Primary}).
 */
@Configuration(proxyBeanMethods = false)
class TimeConfig {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
