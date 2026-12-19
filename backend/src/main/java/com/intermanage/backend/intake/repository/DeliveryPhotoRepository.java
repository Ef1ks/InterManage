package com.intermanage.backend.intake.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.intake.entity.DeliveryPhoto;

public interface DeliveryPhotoRepository extends JpaRepository<DeliveryPhoto, UUID> {

    @Query("select p from DeliveryPhoto p where p.id = :id and p.storeId = :storeId")
    Optional<DeliveryPhoto> findInStore(UUID storeId, UUID id);

    @Query("select p from DeliveryPhoto p where p.delivery.id in :deliveryIds order by p.createdAt, p.id")
    List<DeliveryPhoto> findByDeliveries(Collection<UUID> deliveryIds);

    /** Zdjęcia wysłane, ale nieprzypięte do żadnej dostawy (telefon nie wysłał dostawy) - dane techniczne. */
    @Modifying
    @Query("delete from DeliveryPhoto p where p.delivery is null and p.createdAt < :before")
    int deleteOrphans(Instant before);

    /** Plik w bazie (bez R2) po terminie: wiersz zostaje, znika tylko zdjęcie, jak w R2 po regule cyklu życia. */
    @Modifying
    @Query("update DeliveryPhoto p set p.content = null where p.content is not null and p.expiresAt <= :now")
    int dropExpiredContent(Instant now);
}
