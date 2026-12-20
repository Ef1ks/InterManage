package com.intermanage.backend.offer.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Progi zamawiacza w sklepie: o ile taniej niż baza i od ilu procent towar jest przeceniony. */
@Entity
@Table(name = "offer_store_settings")
public class OfferStoreSettings {

    @Id
    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "base_discount_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal baseDiscountPercent;

    @Column(name = "deal_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal dealPercent;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OfferStoreSettings() {
    }

    public OfferStoreSettings(UUID storeId) {
        this.storeId = storeId;
    }

    public void change(BigDecimal baseDiscountPercent, BigDecimal dealPercent, UUID userId) {
        this.baseDiscountPercent = baseDiscountPercent;
        this.dealPercent = dealPercent;
        this.updatedBy = userId;
        this.updatedAt = Instant.now();
    }

    public UUID getStoreId() {
        return storeId;
    }

    public BigDecimal getBaseDiscountPercent() {
        return baseDiscountPercent;
    }

    public BigDecimal getDealPercent() {
        return dealPercent;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
