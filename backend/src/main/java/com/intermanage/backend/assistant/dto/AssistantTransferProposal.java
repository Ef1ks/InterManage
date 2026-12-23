package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import com.intermanage.backend.stocktransfer.dto.StockTransferDraft;
import com.intermanage.backend.stocktransfer.dto.StockTransferResponse;

/** Propozycja przeniesienia stanu z chwili odpowiedzi; {@code request}: zlecenie po „Tak” (nie jest zapisane w wiadomości). */
public record AssistantTransferProposal(UUID id, StockTransferDraft transfer, Boolean print,
        StockTransferResponse request) {

    public AssistantTransferProposal withRequest(StockTransferResponse current) {
        return new AssistantTransferProposal(id, transfer, print, current);
    }
}
