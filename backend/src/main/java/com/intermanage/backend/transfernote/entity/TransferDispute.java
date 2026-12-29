package com.intermanage.backend.transfernote.entity;

import java.time.Instant;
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
import jakarta.persistence.Table;

/** „Nie zgadzam się” przy różnicy na MM: prośba o ponowne przeliczenie towaru (opis kolumn w V335). */
@Entity
@Table(name = "transfer_disputes")
public class TransferDispute {

    /** Wynik ponownego przeliczenia. Nazwa stałej trafia do bazy. */
    public enum Outcome {
        /** Ilość ta sama: poprawkę wprowadza sklep wydający. */
        CONFIRMED,
        /** Inna ilość: powstała poprawka przyjęcia. */
        CORRECTED
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "note_id", updatable = false)
    private UUID noteId;

    @Column(name = "document_id", updatable = false)
    private UUID documentId;

    /** Sklep, który się nie zgadza. */
    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 500, updatable = false)
    private String description;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Outcome outcome;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resolved_by")
    private AppUser resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected TransferDispute() {
    }

    public TransferDispute(UUID noteId, UUID documentId, UUID storeId, String description, AppUser createdBy) {
        this.noteId = noteId;
        this.documentId = documentId;
        this.storeId = storeId;
        this.description = description;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void resolve(Outcome result, AppUser by) {
        outcome = result;
        resolvedBy = by;
        resolvedAt = Instant.now();
    }

    /** Odrzucone przeliczenie: towar trzeba policzyć jeszcze raz. */
    public void reopen() {
        outcome = null;
        resolvedBy = null;
        resolvedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getNoteId() {
        return noteId;
    }

    public UUID getDocumentId() {
        return documentId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getDescription() {
        return description;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Outcome getOutcome() {
        return outcome;
    }

    public AppUser getResolvedBy() {
        return resolvedBy;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }
}
