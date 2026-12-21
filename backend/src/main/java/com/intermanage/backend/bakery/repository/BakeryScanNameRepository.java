package com.intermanage.backend.bakery.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.bakery.entity.BakeryScanName;

public interface BakeryScanNameRepository extends JpaRepository<BakeryScanName, UUID> {

    @Query("""
            select name from BakeryScanName name left join fetch name.product
            where name.storeId = :storeId and name.supplier.id = :supplierId and name.removedAt is null""")
    List<BakeryScanName> findActive(UUID storeId, UUID supplierId);

    @Query("""
            select name from BakeryScanName name
            where name.storeId = :storeId and name.supplier.id = :supplierId and name.nameKey = :nameKey
            and name.removedAt is null""")
    Optional<BakeryScanName> findActive(UUID storeId, UUID supplierId, String nameKey);
}
