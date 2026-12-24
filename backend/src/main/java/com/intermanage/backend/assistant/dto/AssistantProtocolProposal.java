package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import com.intermanage.backend.storeprotocol.dto.ProtocolDraft;
import com.intermanage.backend.storeprotocol.dto.StoreProtocolResponse;

/**
 * Propozycja protokołu z chwili odpowiedzi; {@code copies}: kopie wydruku, o które prosiła osoba (puste = wybiera przy
 * pytaniu); {@code request}: zlecenie po „Tak” (nie jest zapisane w wiadomości).
 */
public record AssistantProtocolProposal(UUID id, ProtocolDraft protocol, Integer copies,
        StoreProtocolResponse request) {

    public AssistantProtocolProposal withRequest(StoreProtocolResponse current) {
        return new AssistantProtocolProposal(id, protocol, copies, current);
    }
}
