package com.intermanage.backend.sales.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.sales.entity.SupplierTask;

public interface SupplierTaskRepository extends JpaRepository<SupplierTask, UUID> {

    List<SupplierTask> findByListIdOrderByPosition(UUID listId);
}
