package com.intermanage.backend.intake.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.intake.entity.IntakeFreshPrice;

public interface IntakeFreshPriceRepository extends JpaRepository<IntakeFreshPrice, UUID> {

    /** Otwarte pozycje i rozstrzygnięte od {@code from}, najnowsze najpierw. */
    @Query("""
            select f from IntakeFreshPrice f where f.storeId = :storeId
            and (f.status = com.intermanage.backend.intake.entity.FreshPriceStatus.OPEN or f.doneAt >= :from)
            order by f.createdAt desc""")
    @EntityGraph(attributePaths = {"delivery", "delivery.supplier", "product", "doneBy"})
    List<IntakeFreshPrice> findRecent(UUID storeId, Instant from);

    @Query("select f from IntakeFreshPrice f where f.storeId = :storeId and f.id in :ids")
    @EntityGraph(attributePaths = {"delivery", "delivery.supplier", "product"})
    List<IntakeFreshPrice> findInStore(UUID storeId, Collection<UUID> ids);

    boolean existsByDeliveryId(UUID deliveryId);
}
