package com.intermanage.backend.salefix.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.salefix.entity.SaleFixLine;

public interface SaleFixLineRepository extends JpaRepository<SaleFixLine, UUID> {

    List<SaleFixLine> findBySaleFixIdOrderByPosition(UUID saleFixId);

    /** Linie z propozycji asystenta w tym sklepie, od najnowszego zlecenia (też anulowanego). */
    @Query("""
            select l from SaleFixLine l join SaleFix r on r.id = l.saleFixId
            where r.storeId = :storeId and l.proposalId in :proposalIds
            order by r.createdAt desc, r.id desc""")
    List<SaleFixLine> findByProposals(UUID storeId, Collection<UUID> proposalIds);
}
