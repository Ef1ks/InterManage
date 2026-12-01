package com.intermanage.backend.chat.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.chat.entity.ChatTheme;

public interface ChatThemeRepository extends JpaRepository<ChatTheme, UUID> {

    Optional<ChatTheme> findByUserIdAndConversationId(UUID userId, UUID conversationId);
}
