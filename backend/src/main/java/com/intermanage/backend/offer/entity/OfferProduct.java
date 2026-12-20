package com.intermanage.backend.offer.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.DynamicUpdate;

import com.intermanage.backend.offer.dto.OfferItem;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** Towar hurtowni, w bazie raz: codzienna oferta tylko odświeża jego dane i aktywność. Zapisują się wyłącznie zmienione
 * kolumny, żeby dopasowanie podrodziny w tle nie ścierało się z wczytywaniem oferty. */
@Entity
@DynamicUpdate
@Table(name = "offer_products")
public class OfferProduct {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "offer_products_seq")
    @SequenceGenerator(name = "offer_products_seq", sequenceName = "offer_products_seq", allocationSize = 50)
    private Long id;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private UUID senderId;

    @Column(name = "item_key", nullable = false, length = 520, updatable = false)
    private String itemKey;

    @Column(name = "ean", length = 20)
    private String ean;

    @Column(name = "supplier_code", length = 40)
    private String supplierCode;

    @Column(name = "name", nullable = false, length = 500)
    private String name;

    @Column(name = "vat_rate", precision = 5, scale = 2)
    private BigDecimal vatRate;

    @Column(name = "unit", length = 20)
    private String unit;

    @Column(name = "net_price", precision = 12, scale = 4)
    private BigDecimal netPrice;

    @Column(name = "pack_size", precision = 12, scale = 3)
    private BigDecimal packSize;

    @Column(name = "sale_price_gross", precision = 12, scale = 2)
    private BigDecimal salePriceGross;

    @Column(name = "deposit", nullable = false)
    private boolean deposit;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "first_offer_id", nullable = false, updatable = false)
    private UUID firstOfferId;

    @Column(name = "previous_net_price", precision = 12, scale = 4)
    private BigDecimal previousNetPrice;

    @Column(name = "price_changed_at")
    private Instant priceChangedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deactivated_at")
    private Instant deactivatedAt;

    @Column(name = "subfamily_code", length = 6)
    private String subfamilyCode;

    @Column(name = "subfamily_source", length = 10)
    private String subfamilySource;

    @Column(name = "ai_checked_at")
    private Instant aiCheckedAt;

    protected OfferProduct() {
    }

    public OfferProduct(UUID senderId, UUID offerId, OfferItem item, Instant at) {
        this.senderId = senderId;
        this.itemKey = item.key();
        this.firstOfferId = offerId;
        this.createdAt = at;
        this.active = true;
        this.netPrice = scaled(item.netPrice(), 4);
        details(item);
    }

    /** Dane z nowej oferty; {@code true}, gdy zmieniła się cena (poprzednia zostaje w {@code previousNetPrice}). */
    public boolean refresh(OfferItem item, Instant at) {
        details(item);
        active = true;
        deactivatedAt = null;
        BigDecimal price = scaled(item.netPrice(), 4);
        if (same(netPrice, price)) {
            return false;
        }
        previousNetPrice = netPrice;
        netPrice = price;
        priceChangedAt = at;
        return true;
    }

    /** Nie ma go w najnowszej ofercie. */
    public void deactivate(Instant at) {
        active = false;
        deactivatedAt = at;
    }

    /** Liczby w skali kolumny i bez podmiany równych, inaczej każda oferta zapisywałaby wszystkie wiersze od nowa. */
    private void details(OfferItem item) {
        ean = item.ean();
        supplierCode = item.supplierCode();
        name = item.name();
        unit = item.unit();
        deposit = item.deposit();
        vatRate = kept(vatRate, scaled(item.vatRate(), 2));
        packSize = kept(packSize, scaled(item.packSize(), 3));
        salePriceGross = kept(salePriceGross, scaled(item.salePriceGross(), 2));
    }

    private static BigDecimal kept(BigDecimal current, BigDecimal next) {
        return same(current, next) ? current : next;
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }

    private static BigDecimal scaled(BigDecimal value, int scale) {
        return value == null ? null : value.setScale(scale, RoundingMode.HALF_UP);
    }

    public Long getId() {
        return id;
    }

    public UUID getSenderId() {
        return senderId;
    }

    public String getItemKey() {
        return itemKey;
    }

    public String getEan() {
        return ean;
    }

    public String getSupplierCode() {
        return supplierCode;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getVatRate() {
        return vatRate;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getNetPrice() {
        return netPrice;
    }

    public BigDecimal getPackSize() {
        return packSize;
    }

    public BigDecimal getSalePriceGross() {
        return salePriceGross;
    }

    public boolean isDeposit() {
        return deposit;
    }

    public boolean isActive() {
        return active;
    }

    public UUID getFirstOfferId() {
        return firstOfferId;
    }

    public BigDecimal getPreviousNetPrice() {
        return previousNetPrice;
    }

    public Instant getPriceChangedAt() {
        return priceChangedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeactivatedAt() {
        return deactivatedAt;
    }

    public String getSubfamilyCode() {
        return subfamilyCode;
    }

    public String getSubfamilySource() {
        return subfamilySource;
    }

    public Instant getAiCheckedAt() {
        return aiCheckedAt;
    }
}
