package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import com.intermanage.backend.promotion.dto.PromotionDraft;
import com.intermanage.backend.promotion.dto.PromotionRequestResponse;

/** Propozycja promocji z chwili odpowiedzi; {@code request}: zlecenie po „Tak” (nie jest zapisane w wiadomości). */
public record AssistantPromoProposal(UUID id, PromotionDraft promotion, PromotionRequestResponse request) {

    public AssistantPromoProposal withRequest(PromotionRequestResponse current) {
        return new AssistantPromoProposal(id, promotion, current);
    }
}
