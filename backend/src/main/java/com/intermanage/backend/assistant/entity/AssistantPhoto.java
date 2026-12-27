package com.intermanage.backend.assistant.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Zdjęcie produktu przy pytaniu do asystenta. Plik jest w prywatnym R2 ({@code storageKey}), a bez R2 w bazie.
 * {@code reading}: co model odczytał (marka, nazwa, kody); w dalszej rozmowie idzie do modelu zamiast zdjęcia.
 */
@Entity
@Table(name = "assistant_photos")
public class AssistantPhoto {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "content_type", nullable = false, length = 120, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private int sizeBytes;

    /** Nazwa pliku od osoby; pusta w starszych rozmowach. */
    @Column(name = "file_name", length = 200, updatable = false)
    private String fileName;

    @Column(name = "storage_key", length = 300, updatable = false)
    private String storageKey;

    @Column(updatable = false)
    private byte[] content;

    @Column(updatable = false, columnDefinition = "text")
    private String reading;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AssistantPhoto() {
    }

    public AssistantPhoto(UUID messageId, int position, String contentType, int sizeBytes, String fileName,
            String storageKey, byte[] content, String reading) {
        this.messageId = messageId;
        this.position = position;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.fileName = fileName;
        this.storageKey = storageKey;
        this.content = content;
        this.reading = reading;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getContentType() {
        return contentType;
    }

    public String getFileName() {
        return fileName;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public byte[] getContent() {
        return content;
    }
}
