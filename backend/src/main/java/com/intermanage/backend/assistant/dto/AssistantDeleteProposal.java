package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import com.intermanage.backend.articledelete.dto.ArticleDeletionDraft;
import com.intermanage.backend.articledelete.dto.ArticleDeletionResponse;

/** Propozycja usunięcia artykułu z chwili odpowiedzi; {@code request}: zlecenie po „Tak” (nie jest zapisane w wiadomości). */
public record AssistantDeleteProposal(UUID id, ArticleDeletionDraft deletion, ArticleDeletionResponse request) {

    public AssistantDeleteProposal withRequest(ArticleDeletionResponse current) {
        return new AssistantDeleteProposal(id, deletion, current);
    }
}
