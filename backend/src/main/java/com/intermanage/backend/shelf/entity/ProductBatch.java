package com.intermanage.backend.shelf.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Partia towaru z datą ważności. Ilość i stan zmieniają tylko ruchy ({@link BatchMovement}), zapisywane razem z
 * partią w serwisie; sprzedaż do wskaźnika liczy się od {@code salesFrom}.
 */
@Entity
@Table(name = "product_batches")
public class ProductBatch {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false, length = 13)
    private String itm8;

    @Column(name = "product_id", updatable = false)
    private UUID productId;

    @Column(name = "expiry_date", nullable = false)
    private LocalDate expiryDate;

    @Column(name = "initial_qty", nullable = false, updatable = false, precision = 12, scale = 3)
    private BigDecimal initialQty;

    @Column(name = "legacy_qty_reported", precision = 12, scale = 3)
    private BigDecimal legacyQtyReported;

    @Column(name = "current_qty", nullable = false, precision = 12, scale = 3)
    private BigDecimal currentQty;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private BatchStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 15)
    private BatchSource source;

    @Column(name = "source_key", updatable = false, length = 80)
    private String sourceKey;

    @Column(name = "base_delivery_id", updatable = false)
    private UUID baseDeliveryId;

    @Column(name = "sales_from", nullable = false)
    private LocalDate salesFrom;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProductBatch() {
    }

    public ProductBatch(UUID storeId, String itm8, UUID productId, LocalDate expiryDate, BigDecimal quantity,
            BigDecimal legacyQty, BatchSource source, String sourceKey, UUID baseDeliveryId, LocalDate salesFrom,
            UUID createdBy) {
        this.storeId = storeId;
        this.itm8 = itm8;
        this.productId = productId;
        this.expiryDate = expiryDate;
        this.initialQty = quantity;
        this.currentQty = quantity;
        this.legacyQtyReported = legacyQty;
        this.status = BatchStatus.ACTIVE;
        this.source = source;
        this.sourceKey = sourceKey;
        this.baseDeliveryId = baseDeliveryId;
        this.salesFrom = salesFrom;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
        if (source != BatchSource.BASE_DELIVERY) {
            this.confirmedAt = createdAt;
        }
    }

    /** Zmiana z ruchu: nowy stan, ilość o {@code delta}, opcjonalnie nowy dzień liczenia sprzedaży. */
    public void apply(BatchStatus newStatus, BigDecimal delta, LocalDate newSalesFrom) {
        status = newStatus;
        currentQty = currentQty.add(delta);
        if (currentQty.signum() < 0) {
            currentQty = BigDecimal.ZERO;
        }
        if (newSalesFrom != null) {
            salesFrom = newSalesFrom;
        }
        updatedAt = Instant.now();
    }

    public void changeExpiry(LocalDate date) {
        expiryDate = date;
        updatedAt = Instant.now();
    }

    public void confirm(boolean confirmed) {
        confirmedAt = confirmed ? Instant.now() : null;
    }

    /** Spis ilości: stare sztuki z pierwszego pytania już nie mają znaczenia. */
    public void clearLegacy() {
        legacyQtyReported = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getItm8() {
        return itm8;
    }

    public UUID getProductId() {
        return productId;
    }

    public LocalDate getExpiryDate() {
        return expiryDate;
    }

    public BigDecimal getInitialQty() {
        return initialQty;
    }

    public BigDecimal getLegacyQtyReported() {
        return legacyQtyReported;
    }

    public BigDecimal getCurrentQty() {
        return currentQty;
    }

    public BatchStatus getStatus() {
        return status;
    }

    public BatchSource getSource() {
        return source;
    }

    public LocalDate getSalesFrom() {
        return salesFrom;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getBaseDeliveryId() {
        return baseDeliveryId;
    }
}
