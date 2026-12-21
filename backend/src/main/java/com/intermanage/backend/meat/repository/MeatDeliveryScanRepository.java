package com.intermanage.backend.meat.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.meat.entity.MeatDeliveryScan;

public interface MeatDeliveryScanRepository extends JpaRepository<MeatDeliveryScan, UUID> {

    Optional<MeatDeliveryScan> findByIdAndStoreId(UUID id, UUID storeId);

    /**
     * Kolejka odczytów w tle danej osoby: od {@code since}, bez odrzuconych i bez tych, z których zapisano już dokument
     * (także usunięty: skan raz zapisany nie wraca do kolejki).
     */
    @Query("""
            select s from MeatDeliveryScan s
            where s.storeId = :storeId and s.createdBy.id = :userId and s.createdAt >= :since
              and s.dismissedAt is null and (s.result is not null or s.status <> 'DONE')
              and not exists (select 1 from MeatDelivery d where d.scan.id = s.id)
            order by s.createdAt desc""")
    List<MeatDeliveryScan> findQueue(UUID storeId, UUID userId, Instant since);

    /** Odczyty w tle przerwane restartem serwera. */
    @Query("select s.id from MeatDeliveryScan s where s.status = 'READING' order by s.createdAt")
    List<UUID> findReading();

    /** Skany PDF, z których powstała dostawa w Przyjęciu dostaw (to samo id), a dostawa nie ma żadnego zdjęcia. */
    @Query("""
            select s.id from MeatDeliveryScan s
            where s.contentType = 'application/pdf'
              and exists (select 1 from Delivery d where d.id = s.id)
              and not exists (select 1 from DeliveryPhoto p where p.delivery.id = s.id)
            order by s.createdAt""")
    List<UUID> findWithoutDeliveryPhotos();
}
