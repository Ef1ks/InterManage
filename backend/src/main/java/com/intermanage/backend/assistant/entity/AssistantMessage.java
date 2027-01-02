package com.intermanage.backend.assistant.entity;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.assistant.dto.AssistantQuestionKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Wiadomość rozmowy z asystentem. Odpowiedź ma też artykuły, o które pytano ({@code articles}, JSON z danymi karty
 * artykułu z chwili odpowiedzi), wywołane narzędzia ({@code toolCalls}, JSON), propozycje dopięcia kodu
 * ({@code codeProposals}, JSON) i założenia kartoteki ({@code articleProposals}, JSON) i zużycie tokenów.
 */
@Entity
@Table(name = "assistant_messages")
public class AssistantMessage {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20, updatable = false)
    private AssistantRole role;

    @Column(name = "content", nullable = false, updatable = false, columnDefinition = "text")
    private String content;

    @Column(name = "articles", updatable = false, columnDefinition = "text")
    private String articles;

    @Column(name = "tool_calls", updatable = false, columnDefinition = "text")
    private String toolCalls;

    @Column(name = "code_proposals", updatable = false, columnDefinition = "text")
    private String codeProposals;

    @Column(name = "article_proposals", updatable = false, columnDefinition = "text")
    private String articleProposals;

    /** Propozycje kodu PLU (JSON, V287). */
    @Column(name = "plu_proposals", updatable = false, columnDefinition = "text")
    private String pluProposals;

    /** Propozycje promocji (JSON, V294). */
    @Column(name = "promo_proposals", updatable = false, columnDefinition = "text")
    private String promoProposals;

    /** Propozycje naprawy karty artykułu (JSON, V296). */
    @Column(name = "sale_fix_proposals", updatable = false, columnDefinition = "text")
    private String saleFixProposals;

    /** Propozycje przeniesienia stanu (JSON, V301). */
    @Column(name = "transfer_proposals", updatable = false, columnDefinition = "text")
    private String transferProposals;

    /** Propozycje usunięcia artykułu (JSON, V320). */
    @Column(name = "delete_proposals", updatable = false, columnDefinition = "text")
    private String deleteProposals;

    /** Propozycje protokołu (JSON, V323). */
    @Column(name = "protocol_proposals", updatable = false, columnDefinition = "text")
    private String protocolProposals;

    /** MM: id szkiców i czy otworzyć listę MM (JSON, V316). */
    @Column(name = "transfer_notes", updatable = false, columnDefinition = "text")
    private String transferNotes;

    /** Pytanie z odpowiedziami do kliknięcia (JSON, V294). */
    @Column(name = "choice", updatable = false, columnDefinition = "text")
    private String choice;

    /** Raporty aplikacji przy odpowiedzi (JSON, V295). */
    @Column(name = "reports", updatable = false, columnDefinition = "text")
    private String reports;

    /** Tabele z wyników narzędzi (JSON, V295). */
    @Column(name = "data_tables", updatable = false, columnDefinition = "text")
    private String dataTables;

    /** Informacje z internetu (JSON, V348); po 2 latach znikają ({@code AssistantWebCleanup}). */
    @Column(name = "web_results", columnDefinition = "text")
    private String webResults;

    /** Pytania, na które osoba odpowiedziała „Nie” albo które już załatwiła ({@link AssistantQuestionKind}). */
    @Column(name = "answered", length = 200)
    private String answered;

    @Column(name = "total_tokens", updatable = false)
    private Integer totalTokens;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AssistantMessage() {
    }

    public AssistantMessage(UUID conversationId, AssistantRole role, String content, String articles,
            String toolCalls, String codeProposals, String articleProposals, String pluProposals,
            String promoProposals, String saleFixProposals, String transferProposals, String deleteProposals,
            String protocolProposals, String transferNotes, String choice, String reports, String dataTables,
            String webResults, Integer totalTokens) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.articles = articles;
        this.toolCalls = toolCalls;
        this.codeProposals = codeProposals;
        this.articleProposals = articleProposals;
        this.pluProposals = pluProposals;
        this.promoProposals = promoProposals;
        this.saleFixProposals = saleFixProposals;
        this.transferProposals = transferProposals;
        this.deleteProposals = deleteProposals;
        this.protocolProposals = protocolProposals;
        this.transferNotes = transferNotes;
        this.choice = choice;
        this.reports = reports;
        this.dataTables = dataTables;
        this.webResults = webResults;
        this.totalTokens = totalTokens;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getConversationId() {
        return conversationId;
    }

    public AssistantRole getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public String getArticles() {
        return articles;
    }

    public String getToolCalls() {
        return toolCalls;
    }

    public String getCodeProposals() {
        return codeProposals;
    }

    public String getPluProposals() {
        return pluProposals;
    }

    public String getArticleProposals() {
        return articleProposals;
    }

    public String getPromoProposals() {
        return promoProposals;
    }

    public String getSaleFixProposals() {
        return saleFixProposals;
    }

    public String getTransferProposals() {
        return transferProposals;
    }

    public String getDeleteProposals() {
        return deleteProposals;
    }

    public String getProtocolProposals() {
        return protocolProposals;
    }

    public String getTransferNotes() {
        return transferNotes;
    }

    public String getChoice() {
        return choice;
    }

    public String getReports() {
        return reports;
    }

    public String getDataTables() {
        return dataTables;
    }

    public String getWebResults() {
        return webResults;
    }

    public Set<AssistantQuestionKind> getAnswered() {
        return answered == null || answered.isEmpty() ? Set.of() : Arrays.stream(answered.split(","))
                .map(AssistantQuestionKind::valueOf).collect(Collectors.toCollection(TreeSet::new));
    }

    public void answer(AssistantQuestionKind kind, boolean value) {
        Set<AssistantQuestionKind> kinds = new TreeSet<>(getAnswered());
        if (value) {
            kinds.add(kind);
        } else {
            kinds.remove(kind);
        }
        answered = kinds.isEmpty() ? null : kinds.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
