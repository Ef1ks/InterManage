package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatStar;

public interface ChatStarRepository extends JpaRepository<ChatStar, UUID> {

    @Query("select s from ChatStar s where s.userId = :userId and s.messageId in :messageIds and s.removedAt is null")
    List<ChatStar> findActive(UUID userId, Collection<UUID> messageIds);

    /** Wiadomości z gwiazdką konta od ostatnio oznaczonej, bez cofniętych i usuniętych u konta. */
    @Query("""
            select s.messageId from ChatStar s join ChatMessage m on m.id = s.messageId
            where s.userId = :userId and s.removedAt is null and m.retractedAt is null
              and m.conversation.id in :conversationIds
              and not exists (select 1 from ChatMessageHide h where h.messageId = m.id and h.userId = :userId
                  and h.removedAt is null)
            order by s.createdAt desc, s.id desc""")
    List<UUID> findStarred(UUID userId, Collection<UUID> conversationIds, Limit limit);
}
