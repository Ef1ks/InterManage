package com.intermanage.backend.assistant.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Rozmowa osoby z asystentem AI w sklepie. Widzi ją tylko autor; usunięcie to znacznik. */
@Entity
@Table(name = "assistant_conversations")
public class AssistantConversation {

    /** Najdłuższy tytuł (pierwsze pytanie rozmowy). */
    public static final int TITLE_LENGTH = 200;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "title", nullable = false, length = TITLE_LENGTH)
    private String title;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected AssistantConversation() {
    }

    public AssistantConversation(UUID storeId, UUID userId, String title) {
        this.storeId = storeId;
        this.userId = userId;
        this.title = shorten(title);
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    private static String shorten(String title) {
        String plain = title.strip().replaceAll("\\s+", " ");
        return plain.length() <= TITLE_LENGTH ? plain : plain.substring(0, TITLE_LENGTH - 1) + "…";
    }

    public void touch() {
        updatedAt = Instant.now();
    }

    public void markDeleted() {
        deletedAt = Instant.now();
    }

    public void restore() {
        deletedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getTitle() {
        return title;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
