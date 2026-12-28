package com.intermanage.backend.market.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Promocje naliczone przez kasę: suma artykułu za dzień. */
@Entity
@Table(name = "market_promo_sales")
public class MarketPromoSale {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(nullable = false)
    private String ean;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int changes;

    @Column(nullable = false, precision = 14, scale = 3)
    private BigDecimal quantity;

    @Column(name = "value", nullable = false, precision = 14, scale = 2)
    private BigDecimal value;

    protected MarketPromoSale() {
    }

    public MarketPromoSale(UUID storeId, LocalDate day, String ean, String name, int changes,
            BigDecimal quantity, BigDecimal value) {
        this.storeId = storeId;
        this.day = day;
        this.ean = ean;
        this.name = name;
        this.changes = changes;
        this.quantity = quantity;
        this.value = value;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public LocalDate getDay() {
        return day;
    }

    public String getEan() {
        return ean;
    }

    public String getName() {
        return name;
    }

    public int getChanges() {
        return changes;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getValue() {
        return value;
    }
}
