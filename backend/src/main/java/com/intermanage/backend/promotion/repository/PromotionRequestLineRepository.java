package com.intermanage.backend.promotion.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.promotion.entity.PromotionRequestLine;

public interface PromotionRequestLineRepository extends JpaRepository<PromotionRequestLine, UUID> {

    List<PromotionRequestLine> findByRequestIdOrderByPosition(UUID requestId);

    int countByRequestId(UUID requestId);

    /** Linie z propozycji asystenta w tym sklepie, od najnowszego zlecenia (też anulowanego). */
    @Query("""
            select l from PromotionRequestLine l join PromotionRequest r on r.id = l.requestId
            where r.storeId = :storeId and l.proposalId in :proposalIds
            order by r.createdAt desc, r.id desc""")
    List<PromotionRequestLine> findByProposals(UUID storeId, Collection<UUID> proposalIds);
}
