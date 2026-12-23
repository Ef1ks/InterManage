package com.intermanage.backend.articledelete.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.articledelete.entity.ArticleDeletionLine;

public interface ArticleDeletionLineRepository extends JpaRepository<ArticleDeletionLine, UUID> {

    List<ArticleDeletionLine> findByDeletionIdOrderByPosition(UUID deletionId);

    /** Linie z propozycji asystenta w tym sklepie, od najnowszego zlecenia (też anulowanego). */
    @Query("""
            select l from ArticleDeletionLine l join ArticleDeletion d on d.id = l.deletionId
            where d.storeId = :storeId and l.proposalId in :proposalIds
            order by d.createdAt desc, d.id desc""")
    List<ArticleDeletionLine> findByProposals(UUID storeId, Collection<UUID> proposalIds);
}
