package com.intermanage.backend.inventory.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Zatrzymane stany inwentury; same stany są w {@code store_inventory_stocks} i zapisuje je jedno zapytanie. */
@Entity
@Table(name = "store_inventory_snapshots")
public class InventorySnapshot {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "inventory_id", nullable = false, updatable = false)
    private UUID inventoryId;

    @Column(name = "stock_date", nullable = false, updatable = false)
    private LocalDate stockDate;

    /** Czas wygenerowania raportu, z którego są stany. */
    @Column(name = "report_at", nullable = false, updatable = false)
    private LocalDateTime reportAt;

    /** Zatrzymane dopiero przy zakończeniu inwentury; ponowne otwarcie je odpina. */
    @Column(nullable = false, updatable = false)
    private boolean closing;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected InventorySnapshot() {
    }

    public InventorySnapshot(UUID inventoryId, LocalDate stockDate, LocalDateTime reportAt, boolean closing) {
        this.inventoryId = inventoryId;
        this.stockDate = stockDate;
        this.reportAt = reportAt;
        this.closing = closing;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public boolean isClosing() {
        return closing;
    }

    public LocalDateTime getReportAt() {
        return reportAt;
    }
}
