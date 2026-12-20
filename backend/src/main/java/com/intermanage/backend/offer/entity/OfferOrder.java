package com.intermanage.backend.offer.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Zamówienie u hurtowni potwierdzone jako złożone. Usunięcie to znacznik. */
@Entity
@Table(name = "offer_orders")
public class OfferOrder {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private UUID senderId;

    @Column(name = "sender_name", nullable = false, length = 300, updatable = false)
    private String senderName;

    @Column(name = "ordered_at", nullable = false, updatable = false)
    private Instant orderedAt;

    @Column(name = "ordered_by", updatable = false)
    private UUID orderedBy;

    @Column(name = "line_count", nullable = false, updatable = false)
    private int lineCount;

    @Column(name = "net_total", nullable = false, precision = 14, scale = 2, updatable = false)
    private BigDecimal netTotal;

    @Column(name = "gross_total", nullable = false, precision = 14, scale = 2, updatable = false)
    private BigDecimal grossTotal;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected OfferOrder() {
    }

    public OfferOrder(UUID storeId, UUID senderId, String senderName, UUID orderedBy, int lineCount,
            BigDecimal netTotal, BigDecimal grossTotal) {
        this.storeId = storeId;
        this.senderId = senderId;
        this.senderName = senderName;
        this.orderedBy = orderedBy;
        this.orderedAt = Instant.now();
        this.lineCount = lineCount;
        this.netTotal = netTotal;
        this.grossTotal = grossTotal;
    }

    public void delete(UUID userId) {
        deletedBy = userId;
        deletedAt = Instant.now();
    }

    public void restore() {
        deletedBy = null;
        deletedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSenderId() {
        return senderId;
    }

    public String getSenderName() {
        return senderName;
    }

    public Instant getOrderedAt() {
        return orderedAt;
    }

    public UUID getOrderedBy() {
        return orderedBy;
    }

    public int getLineCount() {
        return lineCount;
    }

    public BigDecimal getNetTotal() {
        return netTotal;
    }

    public BigDecimal getGrossTotal() {
        return grossTotal;
    }

    public UUID getDeletedBy() {
        return deletedBy;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
