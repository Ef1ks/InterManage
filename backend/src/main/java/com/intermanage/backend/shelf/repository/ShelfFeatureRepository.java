package com.intermanage.backend.shelf.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.ShelfFeature;

public interface ShelfFeatureRepository extends JpaRepository<ShelfFeature, UUID> {

    @Query("select f from ShelfFeature f where f.storeId = :storeId and f.disabledAt is null")
    Optional<ShelfFeature> findActive(UUID storeId);

    @Query("select count(f) > 0 from ShelfFeature f where f.storeId = :storeId and f.disabledAt is null")
    boolean isEnabled(UUID storeId);

    @Query("select f.storeId from ShelfFeature f where f.storeId in :storeIds and f.disabledAt is null")
    List<UUID> findEnabledStoreIds(Collection<UUID> storeIds);
}
