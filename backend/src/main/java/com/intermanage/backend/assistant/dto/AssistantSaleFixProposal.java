package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import com.intermanage.backend.salefix.dto.SaleFixDraft;
import com.intermanage.backend.salefix.dto.SaleFixResponse;

/** Propozycja naprawy karty z chwili odpowiedzi; {@code request}: zlecenie po „Tak” (nie jest zapisane w wiadomości). */
public record AssistantSaleFixProposal(UUID id, SaleFixDraft fix, SaleFixResponse request) {

    public AssistantSaleFixProposal withRequest(SaleFixResponse current) {
        return new AssistantSaleFixProposal(id, fix, current);
    }
}
