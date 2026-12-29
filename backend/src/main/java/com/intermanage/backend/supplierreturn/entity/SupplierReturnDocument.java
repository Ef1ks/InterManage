package com.intermanage.backend.supplierreturn.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.document.entity.Document;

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
 * Bon podpięty do zwrotu: bon dostawy (PZ), z którą przyjechała część towaru, albo bon korekty (WZ, PK). Zwrot może
 * mieć ich kilka. Odpięcie to znacznik:
 * odpiętego automat nie podpina z powrotem, a ponowne podpięcie go zdejmuje.
 */
@Entity
@Table(name = "supplier_return_documents")
public class SupplierReturnDocument {

    public enum Role {
        DELIVERY, CORRECTION
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "return_id", nullable = false, updatable = false)
    private UUID returnId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false, updatable = false)
    private Document document;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Role role;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "removed_by")
    private AppUser removedBy;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected SupplierReturnDocument() {
    }

    public SupplierReturnDocument(UUID returnId, Document document, Role role, AppUser createdBy) {
        this.returnId = returnId;
        this.document = document;
        this.role = role;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void remove(AppUser by) {
        removedAt = Instant.now();
        removedBy = by;
    }

    /** Podpięcie z powrotem odpiętego: na końcu listy, od osoby, która podpina teraz. */
    public void restore(AppUser by) {
        removedAt = null;
        removedBy = null;
        createdBy = by;
        createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getReturnId() {
        return returnId;
    }

    public Document getDocument() {
        return document;
    }

    public Role getRole() {
        return role;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
