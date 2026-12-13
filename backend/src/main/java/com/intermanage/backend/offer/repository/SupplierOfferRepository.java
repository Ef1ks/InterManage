package com.intermanage.backend.offer.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.offer.entity.SupplierOffer;

public interface SupplierOfferRepository extends JpaRepository<SupplierOffer, UUID> {

    /** Ostatnia oferta hurtowni z listy. */
    interface LastOffer {
        UUID getSenderId();

        Instant getOfferedAt();
    }

    List<SupplierOffer> findByReplacedAtIsNullOrderByOfferedAtDesc(Limit limit);

    @Query("""
            select o.senderId as senderId, max(o.offeredAt) as offeredAt from SupplierOffer o
             where o.replacedAt is null and o.senderId in :senderIds
             group by o.senderId""")
    List<LastOffer> findLastOffers(Collection<UUID> senderIds);
}
