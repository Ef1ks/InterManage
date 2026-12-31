package com.intermanage.backend.chat.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;

public interface ChatNoticeRepository extends JpaRepository<ChatNotice, UUID> {

    @Query("select n from ChatNotice n where n.storeId = :storeId and n.kind in :kinds and n.resolvedAt is null"
            + " order by n.createdAt, n.id")
    List<ChatNotice> findOpen(UUID storeId, Collection<ChatNoticeKind> kinds);

    @Query("select n from ChatNotice n where n.storeId = :storeId and n.kind = :kind and n.subjectId = :subjectId"
            + " and n.resolvedAt is null")
    Optional<ChatNotice> findOpen(UUID storeId, ChatNoticeKind kind, String subjectId);

    boolean existsByStoreIdAndKindAndSubjectIdAndResolvedAtIsNotNull(UUID storeId, ChatNoticeKind kind,
            String subjectId);

    /** Sprawy oznaczone ręcznie jako zrobione: nie wracają, choć w aplikacji dalej wyglądają na otwarte. */
    @Query("select n from ChatNotice n where n.storeId = :storeId and n.kind in :kinds and n.byHand = true"
            + " and n.resolvedAt > :since")
    List<ChatNotice> findClosedByHand(UUID storeId, Collection<ChatNoticeKind> kinds, Instant since);

    @Query("select n from ChatNotice n where n.storeId = :storeId and n.sentAt is null and n.resolvedAt is null"
            + " order by n.createdAt, n.id")
    List<ChatNotice> findUnsent(UUID storeId);

    @Query("select max(n.sentAt) from ChatNotice n where n.storeId = :storeId and n.kind = :kind")
    Instant lastSent(UUID storeId, ChatNoticeKind kind);

    /** Wysłane przed {@code before}, dalej otwarte i jeszcze bez przypomnienia. */
    @Query("select n from ChatNotice n where n.storeId = :storeId and n.sentAt <= :before and n.remindedAt is null"
            + " and n.resolvedAt is null order by n.createdAt, n.id")
    List<ChatNotice> findToRemind(UUID storeId, Instant before);
}
