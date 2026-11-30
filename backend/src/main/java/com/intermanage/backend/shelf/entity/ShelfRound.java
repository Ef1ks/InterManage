package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Table;

/**
 * Obchód wysłany z przeglądarki na kolektor: alejki i odcinki w kolejności. Partie kolektor dostaje przy pobraniu,
 * a osoba, która wysłała obchód, jest autorem ruchów z kolektora (kolektor nie loguje pracownika).
 */
@Entity
@Table(name = "shelf_rounds")
public class ShelfRound {

    @Embeddable
    public static class Part {

        @Column(name = "aisle_id", nullable = false)
        private UUID aisleId;

        @Column(name = "segment_id")
        private UUID segmentId;

        protected Part() {
        }

        public Part(UUID aisleId, UUID segmentId) {
            this.aisleId = aisleId;
            this.segmentId = segmentId;
        }

        public UUID getAisleId() {
            return aisleId;
        }

        public UUID getSegmentId() {
            return segmentId;
        }
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "collector_id", nullable = false, updatable = false)
    private UUID collectorId;

    @Column(nullable = false, updatable = false, length = 120)
    private String name;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "downloaded_at")
    private Instant downloadedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "shelf_round_parts", joinColumns = @JoinColumn(name = "round_id"))
    @OrderColumn(name = "position")
    private List<Part> parts = new ArrayList<>();

    protected ShelfRound() {
    }

    public ShelfRound(UUID storeId, UUID collectorId, String name, List<Part> parts, UUID createdBy) {
        this.storeId = storeId;
        this.collectorId = collectorId;
        this.name = name;
        this.parts.addAll(parts);
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void downloaded() {
        if (downloadedAt == null) {
            downloadedAt = Instant.now();
        }
    }

    public void finish() {
        if (finishedAt == null) {
            finishedAt = Instant.now();
        }
    }

    public void cancel(UUID userId) {
        cancelledAt = Instant.now();
        cancelledBy = userId;
    }

    public void restore() {
        cancelledAt = null;
        cancelledBy = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getCollectorId() {
        return collectorId;
    }

    public String getName() {
        return name;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getDownloadedAt() {
        return downloadedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public List<Part> getParts() {
        return parts;
    }
}
