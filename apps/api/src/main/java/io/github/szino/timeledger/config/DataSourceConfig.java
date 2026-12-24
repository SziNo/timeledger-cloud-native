package io.github.szino.timeledger.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The connection pool of the app's database role.
 *
 * <p>The pool does not connect at start ({@code initializationFailTimeout = -1}): the process
 * starts even while the database is down. {@code /healthz} then answers 200 and {@code /readyz}
 * 503, so an outage of the database never stops or restarts the pods.
 */
@Configuration(proxyBeanMethods = false)
class DataSourceConfig {

  @Bean
  HikariDataSource dataSource(TimeledgerProperties properties) {
    TimeledgerProperties.Db db = properties.db();
    HikariConfig config = new HikariConfig();
    config.setPoolName("timeledger");
    config.setJdbcUrl(db.jdbcUrl());
    config.setUsername(db.user());
    config.setPassword(db.password());
    config.setInitializationFailTimeout(-1);
    // A short wait, so /readyz answers quickly when the database is gone.
    config.setConnectionTimeout(3_000);
    config.setValidationTimeout(2_000);
    config.setMaximumPoolSize(db.poolSize());
    return new HikariDataSource(config);
  }
}
