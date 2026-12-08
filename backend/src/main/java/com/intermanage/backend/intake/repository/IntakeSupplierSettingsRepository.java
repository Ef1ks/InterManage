package com.intermanage.backend.intake.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.intake.entity.IntakeSupplierSettings;

public interface IntakeSupplierSettingsRepository extends JpaRepository<IntakeSupplierSettings, UUID> {

    @Query("select s from IntakeSupplierSettings s where s.storeId = :storeId order by s.supplier.name")
    @EntityGraph(attributePaths = {"supplier", "assignee"})
    List<IntakeSupplierSettings> findInStore(UUID storeId);

    @Query("select s from IntakeSupplierSettings s where s.storeId = :storeId and s.supplier.id = :supplierId")
    @EntityGraph(attributePaths = {"supplier", "assignee"})
    Optional<IntakeSupplierSettings> findOfSupplier(UUID storeId, UUID supplierId);
}
