package com.intermanage.backend.market.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Godzina sprzedaży z raportu 521: {@code hour} 13 to od 13:00 do 14:00. */
@Entity
@Table(name = "market_hours")
public class MarketHour {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(nullable = false)
    private short hour;

    @Column(nullable = false)
    private int customers;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal gross;

    protected MarketHour() {
    }

    public MarketHour(UUID storeId, LocalDate day, short hour, int customers, BigDecimal gross) {
        this.storeId = storeId;
        this.day = day;
        this.hour = hour;
        this.customers = customers;
        this.gross = gross;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public LocalDate getDay() {
        return day;
    }

    public short getHour() {
        return hour;
    }

    public int getCustomers() {
        return customers;
    }

    public BigDecimal getGross() {
        return gross;
    }
}
