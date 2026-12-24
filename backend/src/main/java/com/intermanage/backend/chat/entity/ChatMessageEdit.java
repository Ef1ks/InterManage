package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Poprzednia treść edytowanej wiadomości, zaszyfrowana tak, jak leżała w wiadomości. */
@Entity
@Table(name = "chat_message_edits")
public class ChatMessageEdit {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(nullable = false, updatable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatMessageEdit() {
    }

    public ChatMessageEdit(UUID messageId, String storedBody) {
        this.messageId = messageId;
        this.body = storedBody;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public String getStoredBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
