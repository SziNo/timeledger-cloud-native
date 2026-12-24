package io.github.szino.timeledger.tenant;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The tenant that the current work is done for.
 *
 * <p>A {@link ScopedValue}, not a {@code ThreadLocal}: the tenant is bound only while {@link
 * #runAs} runs and is gone when it returns, even after an exception, so a pooled thread can never
 * carry it to the next request. It is also not passed on to other threads (for example
 * {@code @Async} work), which then see no tenant at all: a mistake fails closed.
 *
 * <p>The database sees the tenant through {@link TenantAwareJpaTransactionManager}, which hands it
 * to PostgreSQL when a transaction begins.
 */
public final class TenantContext {

  private static final ScopedValue<UUID> TENANT = ScopedValue.newInstance();

  private TenantContext() {}

  /** The tenant of the current work, if there is one. */
  public static Optional<UUID> current() {
    return TENANT.isBound() ? Optional.of(TENANT.get()) : Optional.empty();
  }

  /** Work that may throw a checked exception, for example the rest of a servlet filter chain. */
  @FunctionalInterface
  public interface Work<X extends Exception> {
    void run() throws X;
  }

  /** Runs {@code work} for {@code tenantId}. */
  public static <X extends Exception> void runAs(UUID tenantId, Work<X> work) throws X {
    ScopedValue.where(TENANT, checked(tenantId))
        .call(() -> {
          work.run();
          return null;
        });
  }

  /** Runs {@code work} for {@code tenantId} and returns its result. */
  public static <T> T callAs(UUID tenantId, Supplier<T> work) {
    return ScopedValue.where(TENANT, checked(tenantId)).call(work::get);
  }

  private static UUID checked(UUID tenantId) {
    Objects.requireNonNull(tenantId, "tenantId");
    // The database learns the tenant when a transaction begins. Inside a running transaction a
    // new tenant would reach only the Java code, not the database: refuse it.
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException(
          "runAs must start outside a transaction: the transaction already has its tenant");
    }
    return tenantId;
  }
}
