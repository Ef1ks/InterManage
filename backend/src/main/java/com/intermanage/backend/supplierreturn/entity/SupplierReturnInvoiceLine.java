package com.intermanage.backend.supplierreturn.entity;

import java.math.BigDecimal;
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

/**
 * Pozycja korekty z KSeF połączona ręcznie z artykułem zwrotu, gdy kod z faktury nie pasuje do sklepu albo go nie ma.
 * {@code quantity}: ilość podana ręcznie, pusta = z korekty. Rozłączenie i zmiana to znacznik.
 */
@Entity
@Table(name = "supplier_return_invoice_lines")
public class SupplierReturnInvoiceLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "return_id", nullable = false, updatable = false)
    private UUID returnId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "line_id", nullable = false, updatable = false)
    private UUID lineId;

    @Column(name = "position_key", nullable = false, updatable = false)
    private String positionKey;

    @Column(updatable = false, precision = 14, scale = 3)
    private BigDecimal quantity;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "removed_by")
    private AppUser removedBy;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected SupplierReturnInvoiceLine() {
    }

    public SupplierReturnInvoiceLine(UUID returnId, UUID invoiceId, UUID lineId, String positionKey,
            BigDecimal quantity, AppUser createdBy) {
        this.returnId = returnId;
        this.invoiceId = invoiceId;
        this.lineId = lineId;
        this.positionKey = positionKey;
        this.quantity = quantity;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void remove(AppUser by) {
        removedAt = Instant.now();
        removedBy = by;
    }

    public UUID getReturnId() {
        return returnId;
    }

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public UUID getLineId() {
        return lineId;
    }

    public String getPositionKey() {
        return positionKey;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
