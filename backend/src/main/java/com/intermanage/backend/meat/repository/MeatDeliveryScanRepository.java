package com.intermanage.backend.meat.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.meat.entity.MeatDeliveryScan;

public interface MeatDeliveryScanRepository extends JpaRepository<MeatDeliveryScan, UUID> {

    Optional<MeatDeliveryScan> findByIdAndStoreId(UUID id, UUID storeId);

    /** Skany PDF, z których powstała dostawa w Przyjęciu dostaw (to samo id), a dostawa nie ma żadnego zdjęcia. */
    @Query("""
            select s.id from MeatDeliveryScan s
            where s.contentType = 'application/pdf'
              and exists (select 1 from Delivery d where d.id = s.id)
              and not exists (select 1 from DeliveryPhoto p where p.delivery.id = s.id)
            order by s.createdAt""")
    List<UUID> findWithoutDeliveryPhotos();
}
