package com.intermanage.backend.assistant.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.assistant.entity.AssistantMessage;

public interface AssistantMessageRepository extends JpaRepository<AssistantMessage, UUID> {

    /** Wiadomości rozmowy po kolei (UUID v7 rośnie z czasem, więc rozstrzyga równe chwile). */
    List<AssistantMessage> findByConversationIdOrderByCreatedAtAscIdAsc(UUID conversationId);
}
