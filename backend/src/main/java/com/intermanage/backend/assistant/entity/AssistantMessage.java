package com.intermanage.backend.assistant.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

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

    @Column(name = "total_tokens", updatable = false)
    private Integer totalTokens;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AssistantMessage() {
    }

    public AssistantMessage(UUID conversationId, AssistantRole role, String content, String articles,
            String toolCalls, String codeProposals, String articleProposals, String pluProposals,
            Integer totalTokens) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.articles = articles;
        this.toolCalls = toolCalls;
        this.codeProposals = codeProposals;
        this.articleProposals = articleProposals;
        this.pluProposals = pluProposals;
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

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
