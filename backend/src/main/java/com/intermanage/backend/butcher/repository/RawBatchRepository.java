package com.intermanage.backend.butcher.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.meat.entity.MeatDelivery;

/** Partie surowca z przyjęć (zakup mięsa): każdy artykuł ma partię z najnowszego przyjęcia do danego dnia. */
public interface RawBatchRepository extends Repository<MeatDelivery, UUID> {

    interface CurrentBatch {
        UUID getProductId();

        String getBatchNumber();

        LocalDate getDeliveryDate();

        UUID getDeliveryId();

        String getDocumentNumber();

        String getSupplierName();
    }

    /**
     * Najnowsza aktywna dostawa z numerem partii do dnia {@code day} włącznie z tym artykułem w pozycjach (przy tej
     * samej dacie później wprowadzona), więc nowsza partia z automatu zastępuje starszą.
     */
    @Query(value = """
            select distinct on (l.product_id) l.product_id as productId, d.batch_number as batchNumber,
                d.delivery_date as deliveryDate, d.id as deliveryId, d.document_number as documentNumber,
                s.name as supplierName
            from meat_delivery_lines l
            join meat_deliveries d on d.id = l.delivery_id
            join suppliers s on s.id = d.supplier_id
            where d.store_id = :storeId and d.deleted_at is null and d.batch_number is not null
              and d.delivery_date <= :day and l.product_id in (:productIds)
            order by l.product_id, d.delivery_date desc, d.created_at desc""", nativeQuery = true)
    List<CurrentBatch> findCurrent(UUID storeId, Collection<UUID> productIds, LocalDate day);
}
