package com.intermanage.backend.transfernote.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.transfernote.entity.TransferNote;

public interface TransferNoteRepository extends JpaRepository<TransferNote, UUID> {

    Optional<TransferNote> findByIdAndStoreId(UUID id, UUID storeId);

    List<TransferNote> findByStoreIdAndIdIn(UUID storeId, Collection<UUID> ids);

    /** Zatwierdzone i nieanulowane MM sklepu od podanej chwili, od najnowszej. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.approvedAt >= :since and n.cancelledAt is null
            order by n.approvedAt desc""")
    List<TransferNote> findApproved(UUID storeId, Instant since);

    /** Zatwierdzone i nieanulowane MM z tego zamówienia. */
    @Query("""
            select n from TransferNote n
            where n.deliOrderId = :orderId and n.approvedAt is not null and n.cancelledAt is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.ISSUE
            order by n.approvedAt""")
    List<TransferNote> findApprovedForOrder(UUID orderId);

    /** Zatwierdzone wycofania i poprawki podanej MM. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.approvedAt is not null and n.cancelledAt is null
              and (n.sourceNoteId = :noteId or n.sourceDocumentId = :documentId)""")
    List<TransferNote> findReversals(UUID storeId, UUID noteId, UUID documentId);
}
