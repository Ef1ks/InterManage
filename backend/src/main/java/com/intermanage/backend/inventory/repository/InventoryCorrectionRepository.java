package com.intermanage.backend.inventory.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.inventory.entity.InventoryCorrection;

public interface InventoryCorrectionRepository extends JpaRepository<InventoryCorrection, UUID> {

    /** Niecofnięte poprawki tych artykułów, od najstarszej. */
    @Query("""
            select c from InventoryCorrection c join fetch c.createdBy
            where c.inventoryId = :inventoryId and c.code in :codes and c.deletedAt is null
            order by c.createdAt, c.id""")
    List<InventoryCorrection> findActive(UUID inventoryId, Collection<String> codes);
}
