package com.intermanage.backend.assistant.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.assistant.entity.AssistantMessage;

public interface AssistantMessageRepository extends JpaRepository<AssistantMessage, UUID> {

    /** Wiadomości rozmowy po kolei (UUID v7 rośnie z czasem, więc rozstrzyga równe chwile). */
    List<AssistantMessage> findByConversationIdOrderByCreatedAtAscIdAsc(UUID conversationId);

    /** Informacje z internetu w odpowiedziach sprzed {@code before}: zostaje sama odpowiedź. */
    @Modifying
    @Query("update AssistantMessage m set m.webResults = null where m.webResults is not null and m.createdAt < :before")
    int clearWebResultsBefore(Instant before);
}
