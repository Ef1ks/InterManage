package com.intermanage.backend.chat.entity;

import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Odpowiedź ankiety; {@code label} zaszyfrowany jak treść wiadomości. */
@Entity
@Table(name = "chat_poll_options")
public class ChatPollOption {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(nullable = false, updatable = false)
    private String label;

    protected ChatPollOption() {
    }

    public ChatPollOption(UUID messageId, int position, String storedLabel) {
        this.messageId = messageId;
        this.position = position;
        this.label = storedLabel;
    }

    public UUID getId() {
        return id;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public int getPosition() {
        return position;
    }

    public String getStoredLabel() {
        return label;
    }
}
