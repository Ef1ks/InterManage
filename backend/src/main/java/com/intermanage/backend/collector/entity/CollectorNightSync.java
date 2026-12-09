package com.intermanage.backend.collector.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Noce, w które kolektory sklepu łączą się z serwerem także od 22:00 do 5:00. Noc z datą D zaczyna się D o 22:00.
 * Bez wiersza (albo po ostatniej nocy) kolektory w nocy same się nie łączą.
 */
@Entity
@Table(name = "collector_night_sync")
public class CollectorNightSync {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "first_night", nullable = false)
    private LocalDate firstNight;

    @Column(name = "last_night", nullable = false)
    private LocalDate lastNight;

    @Column(name = "set_by")
    private UUID setBy;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    protected CollectorNightSync() {
    }

    public CollectorNightSync(UUID storeId) {
        this.storeId = storeId;
    }

    public void set(LocalDate firstNight, LocalDate lastNight, UUID setBy) {
        this.firstNight = firstNight;
        this.lastNight = lastNight;
        this.setBy = setBy;
        this.setAt = Instant.now();
    }

    public UUID getStoreId() {
        return storeId;
    }

    public LocalDate getFirstNight() {
        return firstNight;
    }

    public LocalDate getLastNight() {
        return lastNight;
    }

    public UUID getSetBy() {
        return setBy;
    }

    public Instant getSetAt() {
        return setAt;
    }
}
