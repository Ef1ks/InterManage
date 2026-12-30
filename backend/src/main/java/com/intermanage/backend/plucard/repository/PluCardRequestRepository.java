package com.intermanage.backend.plucard.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.plucard.entity.PluCardRequest;
import com.intermanage.backend.plucard.entity.PluProductType;

public interface PluCardRequestRepository extends JpaRepository<PluCardRequest, UUID> {

    Optional<PluCardRequest> findByIdAndStoreId(UUID id, UUID storeId);

    List<PluCardRequest> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Limit limit);

    Optional<PluCardRequest> findByMacroJobId(UUID macroJobId);

    /** Teksty z Karty PLU ze zdjęcia, bez samego zdjęcia. */
    interface SentCard {

        String getComposition();

        String getProducer();

        String getStorage();

        PluProductType getProductType();

        Integer getOtherShelfLifeDays();

        Instant getSentAt();
    }

    /** Karty PLU artykułu wpisane udanym makrem, od najnowszej. */
    @Query("""
            select r.composition as composition, r.producer as producer, r.storage as storage,
                r.productType as productType, r.otherShelfLifeDays as otherShelfLifeDays, r.sentAt as sentAt
            from PluCardRequest r join AgentMacroJob j on j.id = r.macroJobId
            where r.storeId = :storeId and r.product.id = :productId and r.cancelledAt is null
              and r.sentAt is not null and j.status = com.intermanage.backend.agent.entity.AgentMacroStatus.DONE
            order by r.sentAt desc""")
    List<SentCard> findSentCards(UUID storeId, UUID productId);
}
