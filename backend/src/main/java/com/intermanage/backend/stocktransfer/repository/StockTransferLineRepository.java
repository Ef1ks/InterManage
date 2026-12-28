package com.intermanage.backend.stocktransfer.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.stocktransfer.entity.StockTransferLine;

public interface StockTransferLineRepository extends JpaRepository<StockTransferLine, UUID> {

    List<StockTransferLine> findByTransferIdOrderByPosition(UUID transferId);

    /** Pary z propozycji asystenta w tym sklepie, od najnowszego zlecenia (też anulowanego). */
    @Query("""
            select l from StockTransferLine l join StockTransfer t on t.id = l.transferId
            where t.storeId = :storeId and l.proposalId in :proposalIds
            order by t.createdAt desc, t.id desc""")
    List<StockTransferLine> findByProposals(UUID storeId, Collection<UUID> proposalIds);

    /** Nieanulowane przeniesienia, w których z artykułu schodzi stan, od najnowszego. */
    @Query("""
            select l from StockTransferLine l join StockTransfer t on t.id = l.transferId
            where t.storeId = :storeId and l.fromItm8 = :itm8 and t.cancelledAt is null and t.createdAt >= :since
            order by t.createdAt desc, t.id desc, l.position desc""")
    List<StockTransferLine> findOutgoing(UUID storeId, String itm8, Instant since);
}
