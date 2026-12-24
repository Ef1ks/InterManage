package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatPollVote;

public interface ChatPollVoteRepository extends JpaRepository<ChatPollVote, UUID> {

    /** Głos z imieniem osoby, do wyników ankiety. */
    interface Summary {
        UUID getMessageId();

        UUID getOptionId();

        UUID getUserId();

        String getUserName();
    }

    @Query("""
            select v.messageId as messageId, v.optionId as optionId, v.userId as userId, u.displayName as userName
            from ChatPollVote v join AppUser u on u.id = v.userId
            where v.messageId in :messageIds and v.removedAt is null order by v.createdAt, v.id""")
    List<Summary> findOfMessages(Collection<UUID> messageIds);

    @Query("select v from ChatPollVote v where v.messageId = :messageId and v.userId = :userId and v.removedAt is null")
    List<ChatPollVote> findActive(UUID messageId, UUID userId);
}
