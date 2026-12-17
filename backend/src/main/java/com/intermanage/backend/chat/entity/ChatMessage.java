package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Wiadomość. Treści się nie zmienia; cofnięcie (dla wszystkich) to znacznik, który da się zdjąć. */
@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false, updatable = false)
    private ChatConversation conversation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id", updatable = false)
    private AppUser author;

    @Column(nullable = false, updatable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "retracted_by")
    private AppUser retractedBy;

    @Column(name = "retracted_at")
    private Instant retractedAt;

    /** Wiadomość, na którą ta odpowiada (z tej samej rozmowy). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reply_to_id", updatable = false)
    private ChatMessage replyTo;

    /** Identyfikator nadany przez nadawcę przed wysłaniem; ponowiona wysyłka z nim nie dubluje wiadomości. */
    @Column(name = "client_id", updatable = false)
    private UUID clientId;

    /** Wysłany kontakt: karta tej osoby z „Napisz” i „Profil”. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "contact_user_id", updatable = false)
    private AppUser contactUser;

    protected ChatMessage() {
    }

    /** {@code storedBody} jest już zaszyfrowana ({@code ChatCrypto.sealText}). */
    public ChatMessage(ChatConversation conversation, AppUser author, String storedBody, ChatMessage replyTo) {
        this.conversation = conversation;
        this.author = author;
        this.body = storedBody;
        this.replyTo = replyTo;
        this.createdAt = Instant.now();
    }

    public ChatMessage withClientId(UUID clientId) {
        this.clientId = clientId;
        return this;
    }

    public ChatMessage withContact(AppUser contactUser) {
        this.contactUser = contactUser;
        return this;
    }

    public AppUser getContactUser() {
        return contactUser;
    }

    public UUID getClientId() {
        return clientId;
    }

    public ChatMessage getReplyTo() {
        return replyTo;
    }

    public void retract(AppUser user) {
        retractedAt = Instant.now();
        retractedBy = user;
    }

    public void restore() {
        retractedAt = null;
        retractedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public ChatConversation getConversation() {
        return conversation;
    }

    public AppUser getAuthor() {
        return author;
    }

    /** Treść tak, jak leży w bazie (zaszyfrowana); odczyt przez {@code ChatCrypto.openText}. */
    public String getStoredBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public AppUser getRetractedBy() {
        return retractedBy;
    }

    public Instant getRetractedAt() {
        return retractedAt;
    }
}
