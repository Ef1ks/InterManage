package com.intermanage.backend.meat.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.meat.entity.MeatSupplierNumber;

public interface MeatSupplierNumberRepository extends JpaRepository<MeatSupplierNumber, UUID> {

    @Query("""
            select n from MeatSupplierNumber n join fetch n.supplier
            where n.storeId = :storeId and n.deletedAt is null order by n.number""")
    List<MeatSupplierNumber> findActive(UUID storeId);

    @Query("""
            select n from MeatSupplierNumber n
            where n.storeId = :storeId and n.supplier.id = :supplierId and n.deletedAt is null""")
    Optional<MeatSupplierNumber> findActive(UUID storeId, UUID supplierId);

    @Query("""
            select n from MeatSupplierNumber n join fetch n.supplier
            where n.storeId = :storeId and n.number = :number and n.deletedAt is null""")
    Optional<MeatSupplierNumber> findActiveNumber(UUID storeId, int number);

    @Query("select coalesce(max(n.number), 0) from MeatSupplierNumber n where n.storeId = :storeId and n.deletedAt is null")
    int maxNumber(UUID storeId);
}
