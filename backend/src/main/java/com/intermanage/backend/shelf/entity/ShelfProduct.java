package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Produkt (ITM8 z kartoteki) na półce; usunięcie i przeniesienie to znacznik. */
@Entity
@Table(name = "shelf_products")
public class ShelfProduct {

    public static final String REMOVED = "REMOVED";
    public static final String MOVED = "MOVED";

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "shelf_id", nullable = false, updatable = false)
    private UUID shelfId;

    @Column(nullable = false, updatable = false, length = 13)
    private String itm8;

    @Column(name = "added_at", nullable = false, updatable = false)
    private Instant addedAt;

    @Column(name = "added_by", updatable = false)
    private UUID addedBy;

    @Column(name = "removed_at")
    private Instant removedAt;

    @Column(name = "removed_by")
    private UUID removedBy;

    @Column(name = "removal_reason", length = 10)
    private String removalReason;

    protected ShelfProduct() {
    }

    public ShelfProduct(UUID storeId, UUID shelfId, String itm8, UUID addedBy) {
        this.storeId = storeId;
        this.shelfId = shelfId;
        this.itm8 = itm8;
        this.addedBy = addedBy;
        this.addedAt = Instant.now();
    }

    public void remove(Instant at, UUID userId, String reason) {
        removedAt = at;
        removedBy = userId;
        removalReason = reason;
    }

    public void restore() {
        removedAt = null;
        removedBy = null;
        removalReason = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getShelfId() {
        return shelfId;
    }

    public String getItm8() {
        return itm8;
    }

    public Instant getRemovedAt() {
        return removedAt;
    }
}
