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

    /** Które z tych dokumentów z raportu należą już do jakiejś MM z aplikacji (wydania, przyjęcia albo poprawki). */
    @Query("select n.documentId from TransferNote n where n.documentId in :documentIds and n.cancelledAt is null")
    List<UUID> findUsedDocuments(Collection<UUID> documentIds);

    /** Przyjęcia podanych MM (z aplikacji i z raportu): zatwierdzone i przeliczone przez magazyniera, od najstarszego. */
    @Query("""
            select n from TransferNote n
            where n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT
              and (n.approvedAt is not null or n.countedAt is not null) and n.cancelledAt is null
              and (n.sourceNoteId in :noteIds or n.sourceDocumentId in :documentIds)
            order by n.createdAt""")
    List<TransferNote> findReceipts(Collection<UUID> noteIds, Collection<UUID> documentIds);

    /** Ile przeliczonych MM czeka w sklepie na przyjęcie na komputerze. */
    @Query("""
            select count(n) from TransferNote n
            where n.storeId = :storeId and n.countedAt is not null and n.approvedAt is null and n.cancelledAt is null""")
    long countCounted(UUID storeId);

    /** Niedokończone wydania i poprawki sklepu (np. MM z kolektora bez wybranego sklepu), od najnowszego. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.approvedAt is null and n.cancelledAt is null and n.createdAt >= :since
              and n.kind <> com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT
            order by n.createdAt desc""")
    List<TransferNote> findDrafts(UUID storeId, Instant since);

    /** Wycofania i poprawki podanych MM, które jeszcze nie są w Mercalys: szkice i te z makrem w toku. */
    @Query("""
            select n from TransferNote n
            where n.cancelledAt is null and n.documentId is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.REVERSAL
              and (n.sourceNoteId in :noteIds or n.sourceDocumentId in :documentIds)
            order by n.createdAt""")
    List<TransferNote> findUnconfirmedReversals(Collection<UUID> noteIds, Collection<UUID> documentIds);

    /** Przyjęcia bez MM drugiego sklepu, zatwierdzone u przyjmującego albo dotyczące tego sklepu. */
    @Query("""
            select n from TransferNote n
            where (n.storeId = :storeId or n.targetStoreId = :storeId)
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT
              and n.sourceNoteId is null and n.sourceDocumentId is null
              and n.approvedAt >= :from and n.approvedAt < :to and n.cancelledAt is null
            order by n.approvedAt desc""")
    List<TransferNote> findUnissued(UUID storeId, Instant from, Instant to);

    /** Czyim dokumentem jest ta MM z raportu w tym sklepie. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.documentId = :documentId and n.cancelledAt is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.RECEIPT""")
    List<TransferNote> findReceiptsByDocument(UUID storeId, UUID documentId);

    /** Zaczęte wydanie do przyjęcia, które drugi sklep ma już w Mercalys. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.receiptNoteId = :receiptId and n.approvedAt is null
              and n.cancelledAt is null
            order by n.createdAt""")
    List<TransferNote> findDraftsForReceipt(UUID storeId, UUID receiptId);

    /** Zatwierdzone wycofania i poprawki podanej MM. */
    @Query("""
            select n from TransferNote n
            where n.storeId = :storeId and n.approvedAt is not null and n.cancelledAt is null
              and n.kind = com.intermanage.backend.transfernote.entity.TransferNoteKind.REVERSAL
              and (n.sourceNoteId = :noteId or n.sourceDocumentId = :documentId)""")
    List<TransferNote> findReversals(UUID storeId, UUID noteId, UUID documentId);
}
