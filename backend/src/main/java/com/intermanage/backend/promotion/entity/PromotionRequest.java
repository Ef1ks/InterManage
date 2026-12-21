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
import jakarta.persistence.Table;

/** Promocje albo zmiany cen z asystenta zatwierdzone jednym „Tak”: jedno makro w Mercalys (opis w V294 i V308). */
@Entity
@Table(name = "promotion_requests")
public class PromotionRequest {

    private static final int FAILURE_LENGTH = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    /** Początek operacji; pusty = dzień makra. */
    @Column(name = "start_date", updatable = false)
    private LocalDate startDate;

    /** Zmiana ceny zwykłej (taryfa bez Promo, od dziś), a nie promocja (V308). */
    @Column(name = "price_change", nullable = false, updatable = false)
    private boolean priceChange;

    @Column(name = "macro_job_id")
    private UUID macroJobId;

    @Column(length = FAILURE_LENGTH)
    private String failure;

    @Column(name = "labels_file_id")
    private UUID labelsFileId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected PromotionRequest() {
    }

    public PromotionRequest(UUID storeId, LocalDate startDate, boolean priceChange, AppUser createdBy) {
        this.storeId = storeId;
        this.startDate = startDate;
        this.priceChange = priceChange;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void sent(UUID job) {
        macroJobId = job;
        failure = null;
    }

    /** Makro nie ruszyło; poprzednie (przy ponowieniu) zostaje, bo ma kod operacji z Mercalys. */
    public void failed(String reason) {
        failure = reason.length() > FAILURE_LENGTH ? reason.substring(0, FAILURE_LENGTH) : reason;
    }

    public void labelsQueued(UUID file) {
        labelsFileId = file;
    }

    public void cancel(AppUser by) {
        cancelledBy = by;
        cancelledAt = Instant.now();
    }

    public void restore() {
        cancelledBy = null;
        cancelledAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public boolean isPriceChange() {
        return priceChange;
    }

    public UUID getMacroJobId() {
        return macroJobId;
    }

    public String getFailure() {
        return failure;
    }

    public UUID getLabelsFileId() {
        return labelsFileId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
