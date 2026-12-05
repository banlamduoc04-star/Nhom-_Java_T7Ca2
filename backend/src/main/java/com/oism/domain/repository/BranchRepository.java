package com.oism.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.oism.domain.model.Branch;

public interface BranchRepository extends JpaRepository<Branch, UUID> {

    /** Luon truy van kem tenant_id: findById khong bi bo loc tenant chan (NFR-TENANT-01). */
    Optional<Branch> findByIdAndTenantId(UUID id, UUID tenantId);

    List<Branch> findByTenantIdOrderByNameAsc(UUID tenantId);
    List<Branch> findByTenantId(UUID tenantId);

    boolean existsByTenantIdAndNameIgnoreCase(UUID tenantId, String name);

    long countByTenantIdAndActiveTrue(UUID tenantId);
    // Lấy chi nhánh active đầu tiên làm defaultBranchId cho webhook
    Optional<Branch> findFirstByTenantIdAndActiveTrue(UUID tenantId);
}