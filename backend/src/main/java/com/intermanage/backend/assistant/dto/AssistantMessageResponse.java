package com.intermanage.backend.assistant.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.assistant.entity.AssistantRole;

/**
 * Wiadomość rozmowy; przy pytaniu id zdjęć, przy odpowiedzi artykuły, o które pytano, propozycje dopięcia kodu
 * i założenia kartoteki, propozycje kodu PLU oraz sprawdzone dane.
 */
public record AssistantMessageResponse(
        UUID id,
        AssistantRole role,
        String content,
        List<UUID> photos,
        List<AssistantArticle> articles,
        List<AssistantCodeProposal> codeProposals,
        List<AssistantArticleProposal> articleProposals,
        List<AssistantPluProposal> pluProposals,
        List<AssistantToolCall> toolCalls,
        Integer totalTokens,
        Instant createdAt) {
}
