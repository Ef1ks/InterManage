package com.intermanage.backend.assistant.dto;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.intermanage.backend.assistant.entity.AssistantRole;

/**
 * Wiadomość rozmowy; przy pytaniu id zdjęć, skanów PDF ({@code documents}) i inne pliki ({@code files}), przy odpowiedzi artykuły, o które pytano, propozycje dopięcia kodu
 * i założenia kartoteki, propozycje kodu PLU, promocji, naprawy karty, przeniesienia stanu i protokołu, pytanie z odpowiedziami do kliknięcia, raporty
 * i tabele oraz sprawdzone dane.
 * {@code answered}: pytania, na które osoba odpowiedziała „Nie” albo które już załatwiła.
 */
public record AssistantMessageResponse(
        UUID id,
        AssistantRole role,
        String content,
        List<UUID> photos,
        List<UUID> documents,
        List<AssistantFile> files,
        List<AssistantArticle> articles,
        List<AssistantCodeProposal> codeProposals,
        List<AssistantArticleProposal> articleProposals,
        List<AssistantPluProposal> pluProposals,
        List<AssistantPromoProposal> promoProposals,
        List<AssistantSaleFixProposal> saleFixProposals,
        List<AssistantTransferProposal> transferProposals,
        List<AssistantDeleteProposal> deleteProposals,
        List<AssistantProtocolProposal> protocolProposals,
        AssistantTransferNotes transferNotes,
        AssistantChoice choice,
        Set<AssistantQuestionKind> answered,
        List<AssistantReport> reports,
        List<AssistantTable> tables,
        List<AssistantWebResult> webResults,
        List<AssistantToolCall> toolCalls,
        Integer totalTokens,
        Instant createdAt) {
}
