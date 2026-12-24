package com.intermanage.backend.chat.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatMessagePin;

public interface ChatMessagePinRepository extends JpaRepository<ChatMessagePin, UUID> {

    /** Przypięte teraz wiadomości rozmowy od ostatnio przypiętej, bez cofniętych i usuniętych u konta. */
    @Query("""
            select p from ChatMessagePin p join fetch p.message m left join fetch m.author left join fetch p.pinnedBy
            left join fetch m.contactUser
            where p.conversationId = :conversationId and p.unpinnedAt is null and p.expiresAt > instant
              and m.retractedAt is null
              and not exists (select 1 from ChatMessageHide h where h.messageId = m.id and h.userId = :userId
                  and h.removedAt is null)
            order by p.pinnedAt desc, p.id desc""")
    List<ChatMessagePin> findVisible(UUID conversationId, UUID userId);

    /** Wszystkie niezamknięte przypięcia rozmowy od najstarszego (limit na rozmowę, też po wygaśnięciu). */
    @Query("""
            select p from ChatMessagePin p join fetch p.message
            where p.conversationId = :conversationId and p.unpinnedAt is null order by p.pinnedAt, p.id""")
    List<ChatMessagePin> findOpen(UUID conversationId);

    @Query("select p from ChatMessagePin p where p.message.id = :messageId and p.unpinnedAt is null")
    Optional<ChatMessagePin> findOpenOf(UUID messageId);
}
