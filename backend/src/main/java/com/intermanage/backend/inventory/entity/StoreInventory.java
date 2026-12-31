package com.intermanage.backend.inventory.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Inwentura prowadzona w Mercalys: numer, pod który idą pliki inwentaryzacji, i początek liczenia. W sklepie trwa
 * najwyżej jedna ({@code closedAt} puste). Zakończoną da się otworzyć ponownie.
 */
@Entity
@Table(name = "store_inventories")
public class StoreInventory {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false)
    private int number;

    private String name;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    /** Dzień zatrzymania stanów, z którymi porównujemy policzone ilości. */
    @Column(name = "stock_date", nullable = false)
    private LocalDate stockDate;

    /** Dzień poprzedniej inwentaryzacji: początek okresu w raporcie anomalii. */
    @Column(name = "previous_date")
    private LocalDate previousDate;

    /** Zatrzymane stany; puste, dopóki nie ma raportu kartoteki z tego dnia. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "snapshot_id")
    private InventorySnapshot snapshot;

    @Column(name = "closed_at")
    private Instant closedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by")
    private AppUser closedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StoreInventory() {
    }

    public StoreInventory(UUID storeId, int number, String name, Instant startedAt, LocalDate stockDate,
            AppUser createdBy) {
        this.storeId = storeId;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
        update(number, name, startedAt, stockDate);
    }

    public final void update(int number, String name, Instant startedAt, LocalDate stockDate) {
        this.number = number;
        this.name = name == null || name.isBlank() ? null : name.strip();
        this.startedAt = startedAt;
        this.stockDate = stockDate;
    }

    /** Puste odpina zatrzymane stany (zmiana dnia). */
    public void freeze(InventorySnapshot snapshot) {
        this.snapshot = snapshot;
    }

    public void close(AppUser by) {
        closedAt = Instant.now();
        closedBy = by;
    }

    public void reopen() {
        closedAt = null;
        closedBy = null;
    }

    public boolean isOpen() {
        return closedAt == null;
    }

    public UUID getId() {
        return id;
    }

    public LocalDate getStockDate() {
        return stockDate;
    }

    public LocalDate getPreviousDate() {
        return previousDate;
    }

    public void setPreviousDate(LocalDate previousDate) {
        this.previousDate = previousDate;
    }

    public InventorySnapshot getSnapshot() {
        return snapshot;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public int getNumber() {
        return number;
    }

    public String getName() {
        return name;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public AppUser getClosedBy() {
        return closedBy;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
