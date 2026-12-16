package com.intermanage.backend.intake.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Zdjęcie dostawy. Telefon wysyła je przed samą dostawą (zdjęcie dokumentu od razu idzie do odczytu AI), więc do
 * wysłania dostawy {@code delivery} jest pusty. Plik w prywatnym R2 ({@code storageKey}), a bez R2 w bazie; po
 * {@code expiresAt} (60 dni) pliku już nie ma, wiersz zostaje.
 */
@Entity
@Table(name = "delivery_photos")
public class DeliveryPhoto {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "delivery_id")
    private Delivery delivery;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private DeliveryPhotoKind kind;

    @Column(name = "content_type", nullable = false, length = 50, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private int sizeBytes;

    @Column(name = "storage_key", length = 300, updatable = false)
    private String storageKey;

    @Column
    private byte[] content;

    @Column(name = "read_nip", length = 10)
    private String readNip;

    @Column(name = "read_name", length = 200)
    private String readName;

    @Column(name = "read_document_number", length = 100)
    private String readDocumentNumber;

    @Column(name = "read_document_date")
    private LocalDate readDocumentDate;

    /** O ile stopni w prawo obrócić zdjęcie przy pokazywaniu i druku (0, 90, 180, 270); plik zostaje bez zmian. */
    @Column(nullable = false)
    private int rotation;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DeliveryPhoto() {
    }

    public DeliveryPhoto(UUID storeId, DeliveryPhotoKind kind, String contentType, int sizeBytes, String storageKey,
            byte[] content, Instant expiresAt, AppUser createdBy) {
        this.storeId = storeId;
        this.kind = kind;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.storageKey = storageKey;
        this.content = content;
        this.expiresAt = expiresAt;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void read(String nip, String name, String documentNumber, LocalDate documentDate) {
        this.readNip = nip;
        this.readName = name;
        this.readDocumentNumber = documentNumber;
        this.readDocumentDate = documentDate;
    }

    public void rotate(int rotation) {
        this.rotation = rotation;
    }

    public void attach(Delivery delivery) {
        this.delivery = delivery;
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public Delivery getDelivery() {
        return delivery;
    }

    public DeliveryPhotoKind getKind() {
        return kind;
    }

    public String getContentType() {
        return contentType;
    }

    public int getSizeBytes() {
        return sizeBytes;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public byte[] getContent() {
        return content;
    }

    public String getReadNip() {
        return readNip;
    }

    public String getReadName() {
        return readName;
    }

    public String getReadDocumentNumber() {
        return readDocumentNumber;
    }

    public LocalDate getReadDocumentDate() {
        return readDocumentDate;
    }

    public int getRotation() {
        return rotation;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
