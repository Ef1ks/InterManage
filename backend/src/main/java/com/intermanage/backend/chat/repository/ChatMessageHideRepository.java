package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatMessageHide;

public interface ChatMessageHideRepository extends JpaRepository<ChatMessageHide, UUID> {

    @Query("select h from ChatMessageHide h where h.userId = :userId and h.messageId in :messageIds and h.removedAt is null")
    List<ChatMessageHide> findActive(UUID userId, Collection<UUID> messageIds);
}
