package com.intermanage.backend.assistant.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.assistant.entity.AssistantConversation;

public interface AssistantConversationRepository extends JpaRepository<AssistantConversation, UUID> {

    /** Rozmowy osoby w sklepie (bez usuniętych), od ostatnio używanej. */
    List<AssistantConversation> findByStoreIdAndUserIdAndDeletedAtIsNullOrderByUpdatedAtDesc(UUID storeId,
            UUID userId, Limit limit);

    Optional<AssistantConversation> findByIdAndStoreIdAndUserId(UUID id, UUID storeId, UUID userId);
}
