package io.github.szino.timeledger.tenant;

import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Every transaction of the app goes through {@link TenantAwareJpaTransactionManager}. */
@Configuration(proxyBeanMethods = false)
class TransactionConfig {

  // Named "transactionManager": Spring Boot's own JPA transaction manager then steps back.
  @Bean
  TenantAwareJpaTransactionManager transactionManager(
      EntityManagerFactory entityManagerFactory, DataSource dataSource) {
    return new TenantAwareJpaTransactionManager(entityManagerFactory, dataSource);
  }
}
