package com.intermanage.backend.assistant.dto;

import com.intermanage.backend.ai.dto.AiUsageSummary;

/** Odpowiedź na pytanie: rozmowa (nowa albo dalsza), zapisane pytanie, odpowiedź i zużycie tokenów. */
public record AssistantReply(
        AssistantConversationSummary conversation,
        AssistantMessageResponse question,
        AssistantMessageResponse answer,
        AiUsageSummary usage) {
}
