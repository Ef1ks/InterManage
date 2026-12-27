package com.intermanage.backend.market.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Zmiana ceny na kasie poza promocją; każda sztuka z paragonu to osobny wiersz z raportu 517. */
@Entity
@Table(name = "market_price_changes")
public class MarketPriceChange {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(name = "sold_at", nullable = false)
    private LocalDateTime soldAt;

    @Column(nullable = false)
    private String till;

    @Column(nullable = false)
    private String receipt;

    @Column(name = "cashier_number", nullable = false)
    private String cashierNumber;

    @Column(name = "cashier_name", nullable = false)
    private String cashierName;

    @Column(nullable = false)
    private String ean;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal quantity;

    @Column(name = "price_before", nullable = false, precision = 12, scale = 2)
    private BigDecimal priceBefore;

    @Column(name = "price_after", nullable = false, precision = 12, scale = 2)
    private BigDecimal priceAfter;

    @Column(name = "value", nullable = false, precision = 12, scale = 2)
    private BigDecimal value;

    @Column(nullable = false)
    private String method;

    protected MarketPriceChange() {
    }

    public MarketPriceChange(UUID storeId, LocalDate day, LocalDateTime soldAt, String till, String receipt,
            String cashierNumber, String cashierName, String ean, String name, BigDecimal quantity,
            BigDecimal priceBefore, BigDecimal priceAfter, BigDecimal value, String method) {
        this.storeId = storeId;
        this.day = day;
        this.soldAt = soldAt;
        this.till = till;
        this.receipt = receipt;
        this.cashierNumber = cashierNumber;
        this.cashierName = cashierName;
        this.ean = ean;
        this.name = name;
        this.quantity = quantity;
        this.priceBefore = priceBefore;
        this.priceAfter = priceAfter;
        this.value = value;
        this.method = method;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public LocalDate getDay() {
        return day;
    }

    public LocalDateTime getSoldAt() {
        return soldAt;
    }

    public String getTill() {
        return till;
    }

    public String getReceipt() {
        return receipt;
    }

    public String getCashierNumber() {
        return cashierNumber;
    }

    public String getCashierName() {
        return cashierName;
    }

    public String getEan() {
        return ean;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getPriceBefore() {
        return priceBefore;
    }

    public BigDecimal getPriceAfter() {
        return priceAfter;
    }

    public BigDecimal getValue() {
        return value;
    }

    public String getMethod() {
        return method;
    }
}
