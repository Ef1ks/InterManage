package com.intermanage.backend.sales.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.sales.entity.PlacedOrderLine;

public interface PlacedOrderLineRepository extends JpaRepository<PlacedOrderLine, UUID> {

    List<PlacedOrderLine> findByOrderImportId(UUID importId);
}
