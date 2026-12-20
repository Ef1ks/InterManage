package com.intermanage.backend.product.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.component.UserImages;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Własne zdjęcie produktu dla kodu EAN. Obowiązuje jedno, zastąpione i usunięte mają znacznik. {@code storeId} tylko
 * przy kodach sklepowych, które w każdym sklepie znaczą co innego.
 */
@Entity
@Table(name = "own_product_photos")
public class OwnProductPhoto {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 14, updatable = false)
    private String code;

    @Column(name = "store_id", updatable = false)
    private UUID storeId;

    @Column(name = "file_name", nullable = false, length = 255, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 40, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private int sizeBytes;

    @Column(name = "storage_key", length = 200, updatable = false)
    private String storageKey;

    @Column(updatable = false)
    private byte[] content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "removed_at")
    private Instant removedAt;

    @Column(name = "removed_by")
    private UUID removedBy;

    protected OwnProductPhoto() {
    }

    public OwnProductPhoto(String code, UUID storeId, UserImages.Stored image, UUID userId) {
        this.code = code;
        this.storeId = storeId;
        this.fileName = image.fileName();
        this.contentType = image.contentType();
        this.sizeBytes = image.sizeBytes();
        this.storageKey = image.storageKey();
        this.content = image.content();
        this.createdBy = userId;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void markRemoved(UUID userId) {
        removedAt = Instant.now();
        removedBy = userId;
    }

    public void restore() {
        removedAt = null;
        removedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getContentType() {
        return contentType;
    }

    public byte[] getContent() {
        return content;
    }

    public boolean isRemoved() {
        return removedAt != null;
    }
}
