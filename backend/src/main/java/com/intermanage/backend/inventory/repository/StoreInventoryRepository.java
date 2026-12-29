package com.intermanage.backend.inventory.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.inventory.entity.StoreInventory;

import jakarta.persistence.LockModeType;

public interface StoreInventoryRepository extends JpaRepository<StoreInventory, UUID> {

    @Query("""
            select i from StoreInventory i left join fetch i.createdBy left join fetch i.closedBy
            left join fetch i.snapshot
            where i.storeId = :storeId order by case when i.closedAt is null then 0 else 1 end, i.startedAt desc""")
    List<StoreInventory> findLatest(UUID storeId, Limit limit);

    @Query("select i from StoreInventory i where i.storeId = :storeId and i.closedAt is null")
    Optional<StoreInventory> findOpen(UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from StoreInventory i where i.id = :id")
    Optional<StoreInventory> lock(UUID id);
}
