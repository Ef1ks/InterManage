package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Akcja na półce z kolektora (dodanie, zdjęcie, wyczyszczenie), zapisana raz po identyfikatorze z kolektora. */
@Entity
@Table(name = "shelf_collector_actions")
public class ShelfCollectorAction {

    @Id
    @Column(name = "client_id")
    private UUID clientId;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "collector_id", updatable = false)
    private UUID collectorId;

    @Column(nullable = false, updatable = false, length = 20)
    private String action;

    @Column(name = "shelf_id", updatable = false)
    private UUID shelfId;

    @Column(updatable = false, length = 13)
    private String itm8;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ShelfCollectorAction() {
    }

    public ShelfCollectorAction(UUID clientId, UUID storeId, UUID collectorId, String action, UUID shelfId,
            String itm8, Instant createdAt) {
        this.clientId = clientId;
        this.storeId = storeId;
        this.collectorId = collectorId;
        this.action = action;
        this.shelfId = shelfId;
        this.itm8 = itm8;
        this.createdAt = createdAt;
    }
}
