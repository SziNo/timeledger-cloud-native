package io.github.szino.timeledger.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class TenantContextTest {

  @Test
  void theTenantIsBoundOnlyInsideRunAs() {
    UUID tenant = UUID.randomUUID();
    assertThat(TenantContext.current()).isEmpty();
    assertThat(TenantContext.callAs(tenant, TenantContext::current)).contains(tenant);
    assertThat(TenantContext.current()).isEmpty();
  }

  @Test
  void theTenantIsGoneAfterAnException() {
    assertThatThrownBy(() ->
            TenantContext.runAs(
                UUID.randomUUID(),
                () -> {
                  throw new IllegalArgumentException("boom");
                }))
        .hasMessage("boom");
    assertThat(TenantContext.current()).isEmpty();
  }

  @Test
  void anotherThreadDoesNotInheritTheTenant() throws InterruptedException {
    UUID tenant = UUID.randomUUID();
    boolean[] seen = {true};
    TenantContext.runAs(
        tenant,
        () -> {
          Thread thread =
              Thread.ofVirtual().unstarted(() -> seen[0] = TenantContext.current().isPresent());
          thread.start();
          try {
            thread.join();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
    assertThat(seen[0]).isFalse();
  }
}
