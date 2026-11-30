package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Dni alertu dla rejonu, rodziny, podrodziny (kod 2/4/6 cyfr) albo artykułu; obowiązuje najbardziej szczegółowy.
 * {@code askLegacy}: przy wykładaniu kolektor pyta, ile starych sztuk stoi na półce. Usunięcie to znacznik.
 */
@Entity
@Table(name = "shelf_alert_rules")
public class AlertRule {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(updatable = false, length = 6)
    private String code;

    @Column(updatable = false, length = 13)
    private String itm8;

    @Column(name = "alert_days", nullable = false, updatable = false)
    private int alertDays;

    @Column(name = "ask_legacy", nullable = false, updatable = false)
    private boolean askLegacy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    protected AlertRule() {
    }

    public AlertRule(UUID storeId, String code, String itm8, int alertDays, boolean askLegacy, UUID createdBy) {
        this.storeId = storeId;
        this.code = code;
        this.itm8 = itm8;
        this.alertDays = alertDays;
        this.askLegacy = askLegacy;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void delete(UUID userId) {
        deletedAt = Instant.now();
        deletedBy = userId;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getCode() {
        return code;
    }

    public String getItm8() {
        return itm8;
    }

    public int getAlertDays() {
        return alertDays;
    }

    public boolean isAskLegacy() {
        return askLegacy;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
