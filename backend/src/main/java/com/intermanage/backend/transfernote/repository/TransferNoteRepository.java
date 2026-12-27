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

    Optional<TransferNote> findByMacroJobId(UUID macroJobId);

    /** Zatwierdzone MM wydane przez sklep albo dla sklepu, od najnowszej. */
    @Query("""
            select n from TransferNote n
            where (n.storeId = :storeId or n.targetStoreId = :storeId) and n.targetStoreId is not null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.ISSUE
              and n.approvedAt >= :from and n.approvedAt < :to and n.cancelledAt is null
            order by n.approvedAt desc""")
    List<TransferNote> findIssued(UUID storeId, Instant from, Instant to);

    /** Które z tych dokumentów z raportu są MM z aplikacji. */
    @Query("""
            select n from TransferNote n
            where n.documentId in :documentIds and n.cancelledAt is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.ISSUE""")
    List<TransferNote> findIssuedByDocuments(Collection<UUID> documentIds);

    /** Zatwierdzone przyjęcia podanych MM (z aplikacji i z raportu), od najstarszego. */
    @Query("""
            select n from TransferNote n
            where n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT
              and n.approvedAt is not null and n.cancelledAt is null
              and (n.sourceNoteId in :noteIds or n.sourceDocumentId in :documentIds)
            order by n.approvedAt""")
    List<TransferNote> findReceipts(Collection<UUID> noteIds, Collection<UUID> documentIds);

    /** Szkice przyjęcia podanej MM, od najnowszego. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.approvedAt is null and n.cancelledAt is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT
              and (n.sourceNoteId = :noteId or n.sourceDocumentId = :documentId)
            order by n.createdAt desc""")
    List<TransferNote> findReceiptDrafts(UUID storeId, UUID noteId, UUID documentId);

    /** Przyjęcia bez MM drugiego sklepu, zatwierdzone u przyjmującego albo dotyczące tego sklepu. */
    @Query("""
            select n from TransferNote n
            where (n.storeId = :storeId or n.targetStoreId = :storeId)
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT
              and n.sourceNoteId is null and n.sourceDocumentId is null
              and n.approvedAt >= :from and n.approvedAt < :to and n.cancelledAt is null
            order by n.approvedAt desc""")
    List<TransferNote> findUnissued(UUID storeId, Instant from, Instant to);

    /** Zatwierdzone wycofania i poprawki podanej MM. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.approvedAt is not null and n.cancelledAt is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.REVERSAL
              and (n.sourceNoteId = :noteId or n.sourceDocumentId = :documentId)""")
    List<TransferNote> findReversals(UUID storeId, UUID noteId, UUID documentId);
}
