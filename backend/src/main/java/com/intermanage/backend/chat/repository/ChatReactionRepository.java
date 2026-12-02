package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatReaction;

public interface ChatReactionRepository extends JpaRepository<ChatReaction, UUID> {

    /** Reakcja wiadomości z imieniem osoby, do listy pod dymkiem. */
    interface Summary {
        UUID getMessageId();

        UUID getUserId();

        String getUserName();

        String getEmoji();
    }

    @Query("""
            select r.messageId as messageId, r.userId as userId, u.displayName as userName, r.emoji as emoji
            from ChatReaction r join AppUser u on u.id = r.userId
            where r.messageId in :messageIds and r.removedAt is null
            order by r.createdAt, r.id""")
    List<Summary> findOfMessages(Collection<UUID> messageIds);

    @Query("""
            select r from ChatReaction r
            where r.messageId = :messageId and r.userId = :userId and r.emoji = :emoji and r.removedAt is null""")
    Optional<ChatReaction> findActive(UUID messageId, UUID userId, String emoji);
}
