package com.intermanage.backend.intake.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Ustawienia automatu przyjęć w sklepie; bez wiersza obowiązują wartości domyślne. */
@Entity
@Table(name = "intake_store_settings")
public class IntakeStoreSettings {

    public static final int DEFAULT_SLA_HOURS = 24;
    public static final BigDecimal DEFAULT_PRICE_DROP = new BigDecimal("30");
    public static final BigDecimal DEFAULT_FRESH_MARGIN = new BigDecimal("15");

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "sla_hours", nullable = false)
    private int slaHours = DEFAULT_SLA_HOURS;

    @Column(name = "price_drop_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal priceDropPercent = DEFAULT_PRICE_DROP;

    @Column(name = "fresh_margin_alert", nullable = false, precision = 5, scale = 2)
    private BigDecimal freshMarginAlert = DEFAULT_FRESH_MARGIN;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected IntakeStoreSettings() {
    }

    public IntakeStoreSettings(UUID storeId) {
        this.storeId = storeId;
        this.updatedAt = Instant.now();
    }

    public void update(int slaHours, BigDecimal priceDropPercent, BigDecimal freshMarginAlert, UUID by) {
        this.slaHours = slaHours;
        this.priceDropPercent = priceDropPercent;
        this.freshMarginAlert = freshMarginAlert;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public UUID getStoreId() {
        return storeId;
    }

    public int getSlaHours() {
        return slaHours;
    }

    public BigDecimal getPriceDropPercent() {
        return priceDropPercent;
    }

    public BigDecimal getFreshMarginAlert() {
        return freshMarginAlert;
    }
}
