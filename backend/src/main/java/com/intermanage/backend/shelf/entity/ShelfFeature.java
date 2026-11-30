package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Moduł mapy sklepu i dat ważności włączony w sklepie (aktywny wpis); wyłączenie to znacznik. */
@Entity
@Table(name = "shelf_features")
public class ShelfFeature {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "enabled_at", nullable = false, updatable = false)
    private Instant enabledAt;

    @Column(name = "enabled_by", updatable = false)
    private UUID enabledBy;

    @Column(name = "disabled_at")
    private Instant disabledAt;

    @Column(name = "disabled_by")
    private UUID disabledBy;

    protected ShelfFeature() {
    }

    public ShelfFeature(UUID storeId, UUID enabledBy) {
        this.storeId = storeId;
        this.enabledBy = enabledBy;
        this.enabledAt = Instant.now();
    }

    public void disable(UUID userId) {
        disabledAt = Instant.now();
        disabledBy = userId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public Instant getEnabledAt() {
        return enabledAt;
    }

    public UUID getEnabledBy() {
        return enabledBy;
    }
}
