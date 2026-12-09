package com.intermanage.backend.supplier.entity;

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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Decyzja o propozycji zmiany NIP-u dostawcy, wspólna dla sklepów firmy: {@code sameSupplier} łączy stary NIP z nowym,
 * inaczej para to różne firmy i nie wraca w propozycjach. Cofnięcie to znacznik.
 */
@Entity
@Table(name = "supplier_nip_links")
public class SupplierNipLink {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "company_key", nullable = false, length = 60, updatable = false)
    private String companyKey;

    @Column(name = "old_nip", nullable = false, length = 10, updatable = false)
    private String oldNip;

    @Column(name = "new_nip", nullable = false, length = 10, updatable = false)
    private String newNip;

    @Column(name = "same_supplier", nullable = false, updatable = false)
    private boolean sameSupplier;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected SupplierNipLink() {
    }

    public SupplierNipLink(String companyKey, String oldNip, String newNip, boolean sameSupplier, AppUser createdBy) {
        this.companyKey = companyKey;
        this.oldNip = oldNip;
        this.newNip = newNip;
        this.sameSupplier = sameSupplier;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void markDeleted(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public String getCompanyKey() {
        return companyKey;
    }

    public String getOldNip() {
        return oldNip;
    }

    public String getNewNip() {
        return newNip;
    }

    public boolean isSameSupplier() {
        return sameSupplier;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
