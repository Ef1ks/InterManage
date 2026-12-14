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
 * Ustawienia dostawcy w automacie przyjęć: {@code autoEntry} = dostawa wchodzi po potwierdzeniu bez akceptacji
 * podglądu, gdy podgląd nie ma uwag. {@code invoiceDeliveries} = dostawca „z faktur” (piekarnia: WZ codziennie, faktura
 * zbiorcza do KSeF): jego faktura sama tworzy dostawę do potwierdzenia (wystawiona od tygodnia przed
 * {@code invoiceDeliveriesSince}), a artykuły zostają w obecnej cenie i czekają na ceny w Kontroli cen zakupów świeżych.
 * {@code fresh},{@code assignee} i {@code marginAlert} to dawna zakładka „Warzywa i
 * mięso” (zastąpiona Zakupami warzyw): zapis je czyści, nic ich już nie czyta.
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

    @Column(name = "invoice_deliveries", nullable = false)
    private boolean invoiceDeliveries;

    @Column(name = "invoice_deliveries_since")
    private Instant invoiceDeliveriesSince;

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

    public void update(boolean autoEntry, boolean invoiceDeliveries, UUID by) {
        this.fresh = false;
        this.assignee = null;
        this.marginAlert = null;
        this.autoEntry = autoEntry;
        if (invoiceDeliveries && !this.invoiceDeliveries) {
            this.invoiceDeliveriesSince = Instant.now();
        }
        this.invoiceDeliveries = invoiceDeliveries;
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

    public boolean isAutoEntry() {
        return autoEntry;
    }

    public boolean isInvoiceDeliveries() {
        return invoiceDeliveries;
    }

    public Instant getInvoiceDeliveriesSince() {
        return invoiceDeliveriesSince;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
