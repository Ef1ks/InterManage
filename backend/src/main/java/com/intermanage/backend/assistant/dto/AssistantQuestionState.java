package com.intermanage.backend.assistant.dto;

import java.util.UUID;

/**
 * Pytanie wysłane z numerem ({@code requestId}): trwa, gotowe z rozmową albo nieudane z powodem. {@code question}
 * pokazuje telefon, który został w międzyczasie zamknięty.
 */
public record AssistantQuestionState(UUID requestId, Status status, String question, UUID conversationId,
        String error) {

    public enum Status {
        RUNNING, DONE, FAILED
    }
}
