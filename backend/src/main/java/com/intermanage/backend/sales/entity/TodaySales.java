package com.intermanage.backend.sales.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Ostatni odczyt sprzedaży trwającego dnia (jeden na sklep); artykuły są w {@code sales_today_lines}. */
@Entity
@Table(name = "sales_today")
public class TodaySales {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(nullable = false)
    private LocalDate day;

    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;

    @Column(name = "imported_at", nullable = false)
    private Instant importedAt;

    protected TodaySales() {
    }

    public TodaySales(UUID storeId) {
        this.storeId = storeId;
    }

    public void read(LocalDate day, LocalDateTime generatedAt) {
        this.day = day;
        this.generatedAt = generatedAt;
        this.importedAt = Instant.now();
    }

    public LocalDate getDay() {
        return day;
    }

    public LocalDateTime getGeneratedAt() {
        return generatedAt;
    }
}
