package com.intermanage.backend.transfernote.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** „Usuń z listy” przy MM, której sklep przyjmujący nie musi już liczyć (opis kolumn w V339). */
@Entity
@Table(name = "transfer_dismissals")
public class TransferDismissal {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "note_id", updatable = false)
    private UUID noteId;

    @Column(name = "document_id", updatable = false)
    private UUID documentId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "removed_by")
    private AppUser removedBy;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected TransferDismissal() {
    }

    public TransferDismissal(UUID noteId, UUID documentId, AppUser createdBy) {
        this.noteId = noteId;
        this.documentId = documentId;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void remove(AppUser by) {
        removedBy = by;
        removedAt = Instant.now();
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

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
