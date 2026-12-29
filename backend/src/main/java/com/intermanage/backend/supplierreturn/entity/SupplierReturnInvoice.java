package com.intermanage.backend.supplierreturn.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.ksef.entity.KsefInvoice;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Korekta z KSeF podpięta do zwrotu. Zwrot może mieć ich kilka (dostawca rozlicza go kilkoma fakturami korygującymi).
 * Odpięcie to znacznik:
 * odpiętego automat nie podpina z powrotem, a ponowne podpięcie go zdejmuje.
 */
@Entity
@Table(name = "supplier_return_invoices")
public class SupplierReturnInvoice {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "return_id", nullable = false, updatable = false)
    private UUID returnId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
    private KsefInvoice invoice;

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

    protected SupplierReturnInvoice() {
    }

    public SupplierReturnInvoice(UUID returnId, KsefInvoice invoice, AppUser createdBy) {
        this.returnId = returnId;
        this.invoice = invoice;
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

    public KsefInvoice getInvoice() {
        return invoice;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
