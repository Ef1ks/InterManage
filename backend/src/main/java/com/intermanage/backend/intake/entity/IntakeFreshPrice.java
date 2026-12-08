package com.intermanage.backend.intake.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.product.entity.Product;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Artykuł z przyjęcia warzyw albo mięsa: serwer wprowadza dostawę bez zmiany ceny, a cenę ustala pracownik działu.
 * Decyzja (nowa cena albo „zostaje”) to znacznik osoby i czasu, który da się cofnąć ({@link #reopen}).
 */
@Entity
@Table(name = "intake_fresh_prices")
public class IntakeFreshPrice {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "delivery_id", nullable = false, updatable = false)
    private Delivery delivery;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, updatable = false)
    private Product product;

    @Column(name = "purchase_price", nullable = false, precision = 14, scale = 4)
    private BigDecimal purchasePrice;

    @Column(name = "vat_percent", precision = 5, scale = 2)
    private BigDecimal vatPercent;

    @Column(name = "sale_price_before", precision = 12, scale = 2)
    private BigDecimal salePriceBefore;

    @Column(name = "margin_before", precision = 7, scale = 2)
    private BigDecimal marginBefore;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FreshPriceStatus status = FreshPriceStatus.OPEN;

    @Column(name = "new_sale_price", precision = 12, scale = 2)
    private BigDecimal newSalePrice;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "done_by")
    private AppUser doneBy;

    @Column(name = "done_at")
    private Instant doneAt;

    @Column(nullable = false)
    private boolean alerted;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IntakeFreshPrice() {
    }

    public IntakeFreshPrice(UUID storeId, Delivery delivery, Product product, BigDecimal purchasePrice,
            BigDecimal vatPercent, BigDecimal salePriceBefore, BigDecimal marginBefore) {
        this.storeId = storeId;
        this.delivery = delivery;
        this.product = product;
        this.purchasePrice = purchasePrice;
        this.vatPercent = vatPercent;
        this.salePriceBefore = salePriceBefore;
        this.marginBefore = marginBefore;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void changed(BigDecimal price, AppUser by) {
        this.status = FreshPriceStatus.CHANGED;
        this.newSalePrice = price;
        this.doneBy = by;
        this.doneAt = Instant.now();
    }

    public void kept(AppUser by) {
        this.status = FreshPriceStatus.KEPT;
        this.newSalePrice = null;
        this.doneBy = by;
        this.doneAt = Instant.now();
    }

    public void reopen() {
        this.status = FreshPriceStatus.OPEN;
        this.newSalePrice = null;
        this.doneBy = null;
        this.doneAt = null;
    }

    public void alerted() {
        this.alerted = true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public Delivery getDelivery() {
        return delivery;
    }

    public Product getProduct() {
        return product;
    }

    public BigDecimal getPurchasePrice() {
        return purchasePrice;
    }

    public BigDecimal getVatPercent() {
        return vatPercent;
    }

    public BigDecimal getSalePriceBefore() {
        return salePriceBefore;
    }

    public BigDecimal getMarginBefore() {
        return marginBefore;
    }

    public FreshPriceStatus getStatus() {
        return status;
    }

    public BigDecimal getNewSalePrice() {
        return newSalePrice;
    }

    public AppUser getDoneBy() {
        return doneBy;
    }

    public Instant getDoneAt() {
        return doneAt;
    }

    public boolean isAlerted() {
        return alerted;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
