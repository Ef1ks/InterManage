package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Głos konta na odpowiedź ankiety. Zdjęcie głosu to znacznik, ponowny głos to nowy wiersz. */
@Entity
@Table(name = "chat_poll_votes")
public class ChatPollVote {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(name = "option_id", nullable = false, updatable = false)
    private UUID optionId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected ChatPollVote() {
    }

    public ChatPollVote(UUID messageId, UUID optionId, UUID userId) {
        this.messageId = messageId;
        this.optionId = optionId;
        this.userId = userId;
        this.createdAt = Instant.now();
    }

    public void remove() {
        removedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public UUID getOptionId() {
        return optionId;
    }

    public UUID getUserId() {
        return userId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
