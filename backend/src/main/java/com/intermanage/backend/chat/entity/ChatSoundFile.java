package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Własny dźwięk nowej wiadomości konta (MP3, WAV, OGG, M4A). Obowiązuje jeden; wymiana i usunięcie to znacznik. */
@Entity
@Table(name = "chat_sound_files")
public class ChatSoundFile {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false)
    private String name;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Basic(fetch = FetchType.LAZY)
    @Column(nullable = false, updatable = false)
    private byte[] content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected ChatSoundFile() {
    }

    public ChatSoundFile(UUID userId, String name, String contentType, byte[] content) {
        this.userId = userId;
        this.name = name;
        this.contentType = contentType;
        this.content = content;
        this.createdAt = Instant.now();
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

    public UUID getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public String getContentType() {
        return contentType;
    }

    public byte[] getContent() {
        return content;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
