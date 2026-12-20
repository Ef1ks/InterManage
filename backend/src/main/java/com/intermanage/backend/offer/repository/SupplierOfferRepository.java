package com.intermanage.backend.offer.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.offer.entity.SupplierOffer;

public interface SupplierOfferRepository extends JpaRepository<SupplierOffer, UUID> {

    /** Ostatnia oferta hurtowni z listy. */
    interface LastOffer {
        UUID getSenderId();

        Instant getOfferedAt();
    }

    @Query("""
            select o.senderId as senderId, max(o.offeredAt) as offeredAt from SupplierOffer o
             where o.replacedAt is null and o.senderId in :senderIds
             group by o.senderId""")
    List<LastOffer> findLastOffers(Collection<UUID> senderIds);

    /** Data najnowszej oferty hurtowni, która odświeżyła katalog. */
    @Query("select max(o.offeredAt) from SupplierOffer o where o.senderId = :senderId and o.appliedAt is not null")
    Optional<Instant> findNewestApplied(UUID senderId);

    /** Ostatnia wczytana oferta każdej z hurtowni (z licznikami zmian), od najnowszej. */
    @Query("""
            select o from SupplierOffer o
            where o.senderId in :senderIds and o.appliedAt is not null
              and o.offeredAt = (select max(x.offeredAt) from SupplierOffer x
                                 where x.senderId = o.senderId and x.appliedAt is not null)
            order by o.appliedAt desc""")
    List<SupplierOffer> findLatestApplied(Collection<UUID> senderIds);

    @Query("select distinct o.senderId from SupplierOffer o")
    List<UUID> findSenderIds();

    Optional<SupplierOffer> findFirstBySenderIdAndReplacedAtIsNullOrderByOfferedAtDesc(UUID senderId);
}
