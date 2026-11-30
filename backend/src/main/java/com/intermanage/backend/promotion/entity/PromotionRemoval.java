package com.intermanage.backend.promotion.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Oznaczenia promocji artykułu zdjęte z sali po jej końcu; cofnięcie to znacznik. */
@Entity
@Table(name = "promotion_removals")
public class PromotionRemoval {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false, length = 13)
    private String itm8;

    @Column(name = "end_date", nullable = false, updatable = false)
    private LocalDate endDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "removed_by", updatable = false)
    private AppUser removedBy;

    @Column(name = "removed_at", nullable = false, updatable = false)
    private Instant removedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected PromotionRemoval() {
    }

    public PromotionRemoval(UUID storeId, String itm8, LocalDate endDate, AppUser removedBy) {
        this.storeId = storeId;
        this.itm8 = itm8;
        this.endDate = endDate;
        this.removedBy = removedBy;
    }

    @PrePersist
    void onCreate() {
        removedAt = Instant.now();
    }

    public void cancel(AppUser user) {
        cancelledAt = Instant.now();
        cancelledBy = user;
    }

    public UUID getId() {
        return id;
    }

    public String getItm8() {
        return itm8;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public AppUser getRemovedBy() {
        return removedBy;
    }

    public Instant getRemovedAt() {
        return removedAt;
    }
}
