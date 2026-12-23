package com.intermanage.backend.sales.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.sales.entity.SupplierTaskList;

public interface SupplierTaskListRepository extends JpaRepository<SupplierTaskList, UUID> {

    /** Obowiązująca lista: najnowsza bez znacznika usunięcia. */
    Optional<SupplierTaskList> findFirstByDeletedAtIsNullOrderByCreatedAtDesc();
}
