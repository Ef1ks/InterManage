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

/** „Ruch wewnątrz sklepu”: MM z Mercalys, która nie ma drugiego sklepu (V336, opis od V342). */
@Entity
@Table(name = "transfer_dismissed_documents")
public class TransferDismissedDocument {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(length = 500, updatable = false)
    private String description;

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

    protected TransferDismissedDocument() {
    }

    public TransferDismissedDocument(UUID documentId, String description, AppUser createdBy) {
        this.documentId = documentId;
        this.description = description;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void remove(AppUser by) {
        removedBy = by;
        removedAt = Instant.now();
    }

    public UUID getDocumentId() {
        return documentId;
    }

    public String getDescription() {
        return description;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }
}
