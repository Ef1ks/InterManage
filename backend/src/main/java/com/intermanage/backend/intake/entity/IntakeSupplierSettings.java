package com.intermanage.backend.intake.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.supplier.entity.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Ustawienia dostawcy w automacie przyjęć: {@code fresh} = warzywa i mięso (ceny ustala pracownik działu
 * {@code assignee}, powiadomienie przy marży poniżej {@code marginAlert}, pusty = próg sklepu), {@code autoEntry} =
 * dostawa wchodzi po potwierdzeniu bez akceptacji podglądu, gdy podgląd nie ma uwag.
 */
@Entity
@Table(name = "intake_supplier_settings")
public class IntakeSupplierSettings {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_id", nullable = false, updatable = false)
    private Supplier supplier;

    @Column(nullable = false)
    private boolean fresh;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assignee_id")
    private AppUser assignee;

    @Column(name = "margin_alert", precision = 5, scale = 2)
    private BigDecimal marginAlert;

    @Column(name = "auto_entry", nullable = false)
    private boolean autoEntry;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected IntakeSupplierSettings() {
    }

    public IntakeSupplierSettings(UUID storeId, Supplier supplier) {
        this.storeId = storeId;
        this.supplier = supplier;
        this.updatedAt = Instant.now();
    }

    public void update(boolean fresh, AppUser assignee, BigDecimal marginAlert, boolean autoEntry, UUID by) {
        this.fresh = fresh;
        this.assignee = assignee;
        this.marginAlert = marginAlert;
        this.autoEntry = autoEntry;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public Supplier getSupplier() {
        return supplier;
    }

    public boolean isFresh() {
        return fresh;
    }

    public AppUser getAssignee() {
        return assignee;
    }

    public BigDecimal getMarginAlert() {
        return marginAlert;
    }

    public boolean isAutoEntry() {
        return autoEntry;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
