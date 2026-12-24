package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Załącznik wiadomości. Pliki (PDF, Excel…) i wiadomości głosowe mają treść w bazie (zaszyfrowaną kluczem aplikacji);
 * zdjęcia i filmy leżą w prywatnym R2 ({@code storageKey}) i wygasają po tygodniu ({@code expiresAt}). Listy czytają
 * projekcję bez treści.
 */
@Entity
@Table(name = "chat_attachments")
public class ChatAttachment {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "message_id", nullable = false, updatable = false)
    private ChatMessage message;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private ChatAttachmentKind kind;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(updatable = false)
    private byte[] content;

    @Column(name = "storage_key", updatable = false)
    private String storageKey;

    @Column(updatable = false)
    private String thumbhash;

    @Column(updatable = false)
    private Integer width;

    @Column(updatable = false)
    private Integer height;

    @Column(name = "duration_ms", updatable = false)
    private Integer durationMs;

    /** Kształt fali wiadomości głosowej: liczby 0-100 po przecinku. */
    @Column(updatable = false)
    private String waveform;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatAttachment() {
    }

    /** Plik w bazie; {@code storedContent} jest już zaszyfrowany ({@code ChatCrypto}), {@code sizeBytes} to rozmiar pliku. */
    public static ChatAttachment file(ChatMessage message, String fileName, String contentType, byte[] storedContent,
            long sizeBytes) {
        ChatAttachment attachment = new ChatAttachment();
        attachment.message = message;
        attachment.kind = ChatAttachmentKind.FILE;
        attachment.fileName = fileName;
        attachment.contentType = contentType;
        attachment.content = storedContent;
        attachment.sizeBytes = sizeBytes;
        attachment.createdAt = Instant.now();
        return attachment;
    }

    /**
     * Zdjęcie: w prywatnym R2 ({@code storageKey}, bez treści w bazie) albo, gdy serwer nie ma R2, w bazie
     * ({@code storedContent}). W obu wypadkach wygasa {@code expiresAt}.
     */
    public static ChatAttachment image(ChatMessage message, String fileName, String contentType, long sizeBytes,
            String storageKey, byte[] storedContent, Integer width, Integer height, Instant expiresAt) {
        ChatAttachment attachment = new ChatAttachment();
        attachment.message = message;
        attachment.kind = ChatAttachmentKind.IMAGE;
        attachment.fileName = fileName;
        attachment.contentType = contentType;
        attachment.sizeBytes = sizeBytes;
        attachment.storageKey = storageKey;
        attachment.content = storedContent;
        attachment.width = width;
        attachment.height = height;
        attachment.expiresAt = expiresAt;
        attachment.createdAt = Instant.now();
        return attachment;
    }

    /** Film: jak zdjęcie, w prywatnym R2 albo (bez R2) w bazie, i wygasa {@code expiresAt}. */
    public static ChatAttachment video(ChatMessage message, String fileName, String contentType, long sizeBytes,
            String storageKey, byte[] storedContent, Instant expiresAt) {
        ChatAttachment attachment = image(message, fileName, contentType, sizeBytes, storageKey, storedContent, null,
                null, expiresAt);
        attachment.kind = ChatAttachmentKind.VIDEO;
        return attachment;
    }

    /** Wiadomość głosowa: w bazie jak plik, z długością i kształtem fali do odtwarzacza. */
    public static ChatAttachment voice(ChatMessage message, String fileName, String contentType, byte[] storedContent,
            long sizeBytes, int durationMs, String waveform) {
        ChatAttachment attachment = file(message, fileName, contentType, storedContent, sizeBytes);
        attachment.kind = ChatAttachmentKind.AUDIO;
        attachment.durationMs = durationMs;
        attachment.waveform = waveform;
        return attachment;
    }

    public UUID getId() {
        return id;
    }

    public ChatMessage getMessage() {
        return message;
    }

    public ChatAttachmentKind getKind() {
        return kind;
    }

    public String getFileName() {
        return fileName;
    }

    public String getContentType() {
        return contentType;
    }

    /** Treść tak, jak leży w bazie (zaszyfrowana); odczyt przez {@code ChatCrypto.openFile}. */
    public byte[] getStoredContent() {
        return content;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
