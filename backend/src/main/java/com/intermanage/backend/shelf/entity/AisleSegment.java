package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Odcinek długiej alejki: ręcznie zaznaczone regały i palety, wysyłany na kolektor jak alejka. */
@Entity
@Table(name = "shelf_aisle_segments")
public class AisleSegment {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "aisle_id", nullable = false)
    private UUID aisleId;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(nullable = false)
    private int position;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    protected AisleSegment() {
    }

    public AisleSegment(UUID id, UUID storeId) {
        this.id = id;
        this.storeId = storeId;
        this.createdAt = Instant.now();
    }

    public void change(UUID aisleId, String name, int position) {
        this.aisleId = aisleId;
        this.name = name;
        this.position = position;
    }

    public void delete(Instant at, UUID userId) {
        deletedAt = at;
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

    public UUID getAisleId() {
        return aisleId;
    }

    public String getName() {
        return name;
    }

    public int getPosition() {
        return position;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
