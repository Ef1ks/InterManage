package com.intermanage.backend.chat.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatConversationState;

public interface ChatConversationStateRepository extends JpaRepository<ChatConversationState, UUID> {

    List<ChatConversationState> findByUserId(UUID userId);

    Optional<ChatConversationState> findByUserIdAndConversationId(UUID userId, UUID conversationId);

    /** Odczyt rozmowy zdejmuje „oznaczona jako nieprzeczytana”. */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            update ChatConversationState s set s.markedUnread = false
            where s.userId = :userId and s.conversationId = :conversationId and s.markedUnread = true""")
    int clearMarkedUnread(UUID userId, UUID conversationId);

    /** Kto z podanych ma rozmowę w archiwum (bez powiadomień, jak wyciszona). */
    @Query("""
            select s.userId from ChatConversationState s
            where s.conversationId = :conversationId and s.userId in :userIds and s.archivedAt is not null""")
    List<UUID> findArchiving(java.util.Collection<UUID> userIds, UUID conversationId);
}
