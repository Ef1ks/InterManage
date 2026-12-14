package com.intermanage.backend.assistant.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.assistant.entity.AssistantRole;

/** Wiadomość rozmowy; przy odpowiedzi artykuły, o które pytano, i sprawdzone dane. */
public record AssistantMessageResponse(
        UUID id,
        AssistantRole role,
        String content,
        List<AssistantArticle> articles,
        List<AssistantToolCall> toolCalls,
        Integer totalTokens,
        Instant createdAt) {
}
