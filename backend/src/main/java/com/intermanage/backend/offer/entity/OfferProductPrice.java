package com.intermanage.backend.offer.entity;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** Dawna cena towaru hurtowni: wiersz powstaje tylko przy zmianie ceny. */
@Entity
@Table(name = "offer_product_prices")
public class OfferProductPrice {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "offer_product_prices_seq")
    @SequenceGenerator(name = "offer_product_prices_seq", sequenceName = "offer_product_prices_seq", allocationSize = 50)
    private Long id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "net_price", precision = 12, scale = 4, updatable = false)
    private BigDecimal netPrice;

    @Column(name = "valid_until", nullable = false, updatable = false)
    private Instant validUntil;

    protected OfferProductPrice() {
    }

    public OfferProductPrice(Long productId, BigDecimal netPrice, Instant validUntil) {
        this.productId = productId;
        this.netPrice = netPrice;
        this.validUntil = validUntil;
    }

    public Long getId() {
        return id;
    }

    public Long getProductId() {
        return productId;
    }

    public BigDecimal getNetPrice() {
        return netPrice;
    }

    public Instant getValidUntil() {
        return validUntil;
    }
}
