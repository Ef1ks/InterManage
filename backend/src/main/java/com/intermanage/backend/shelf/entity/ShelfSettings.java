package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Ustawienia dat ważności sklepu: domyślne dni alertu (wiersz nadpisywany). */
@Entity
@Table(name = "shelf_settings")
public class ShelfSettings {

    /** Bez zapisanych ustawień: alert na tyle dni przed końcem terminu. */
    public static final int DEFAULT_ALERT_DAYS = 3;

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "default_alert_days", nullable = false)
    private int defaultAlertDays;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected ShelfSettings() {
    }

    public ShelfSettings(UUID storeId) {
        this.storeId = storeId;
        this.defaultAlertDays = DEFAULT_ALERT_DAYS;
        this.updatedAt = Instant.now();
    }

    public void change(int days, UUID userId) {
        defaultAlertDays = days;
        updatedAt = Instant.now();
        updatedBy = userId;
    }

    public int getDefaultAlertDays() {
        return defaultAlertDays;
    }
}
