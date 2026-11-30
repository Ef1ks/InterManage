package com.intermanage.backend.shelf.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Ruch partii (historia tylko dopisywana): ilość, powód, stan przed i po, kto i z którego kolektora. */
@Entity
@Immutable
@Table(name = "batch_movements")
public class BatchMovement {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "batch_id", nullable = false)
    private UUID batchId;

    @Column(name = "delta_qty", nullable = false, precision = 12, scale = 3)
    private BigDecimal deltaQty;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MovementReason reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_before", length = 15)
    private BatchStatus statusBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_after", nullable = false, length = 15)
    private BatchStatus statusAfter;

    @Column(name = "sales_from_before")
    private LocalDate salesFromBefore;

    @Column(name = "expiry_before")
    private LocalDate expiryBefore;

    @Column(name = "reverted_id")
    private UUID revertedId;

    @Column(length = 200)
    private String note;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "collector_id")
    private UUID collectorId;

    @Column(name = "client_id")
    private UUID clientId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected BatchMovement() {
    }

    public BatchMovement(UUID batchId, BigDecimal deltaQty, MovementReason reason, BatchStatus statusBefore,
            BatchStatus statusAfter, LocalDate salesFromBefore, LocalDate expiryBefore, UUID revertedId, String note, UUID userId,
            UUID collectorId, UUID clientId, Instant createdAt) {
        this.batchId = batchId;
        this.deltaQty = deltaQty;
        this.reason = reason;
        this.statusBefore = statusBefore;
        this.statusAfter = statusAfter;
        this.salesFromBefore = salesFromBefore;
        this.expiryBefore = expiryBefore;
        this.revertedId = revertedId;
        this.note = note;
        this.userId = userId;
        this.collectorId = collectorId;
        this.clientId = clientId;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getBatchId() {
        return batchId;
    }

    public BigDecimal getDeltaQty() {
        return deltaQty;
    }

    public MovementReason getReason() {
        return reason;
    }

    public BatchStatus getStatusBefore() {
        return statusBefore;
    }

    public BatchStatus getStatusAfter() {
        return statusAfter;
    }

    public LocalDate getSalesFromBefore() {
        return salesFromBefore;
    }

    public LocalDate getExpiryBefore() {
        return expiryBefore;
    }

    public UUID getRevertedId() {
        return revertedId;
    }

    public String getNote() {
        return note;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getCollectorId() {
        return collectorId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
