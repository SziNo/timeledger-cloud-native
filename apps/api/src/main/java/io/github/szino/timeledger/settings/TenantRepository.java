package io.github.szino.timeledger.settings;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The tenants table; row-level security shows only the current tenant. */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {}
