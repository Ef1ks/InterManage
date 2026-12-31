package com.intermanage.backend.stocktake.entity;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Raport anomalii rejonów z wgranego wydruku albo z trwającej inwentaryzacji. Każde uruchomienie to nowy wiersz. */
@Entity
@Table(name = "stocktake_anomaly_reports")
public class StocktakeAnomalyReport {

    public static final int ERROR_LENGTH = 300;
    /** Dłużej nie liczy się nigdy, więc to raport przerwany restartem serwera. */
    private static final Duration LONGEST = Duration.ofMinutes(10);

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "stocktake_id", updatable = false)
    private UUID stocktakeId;

    @Column(name = "inventory_id", updatable = false)
    private UUID inventoryId;

    @Column(nullable = false, length = 400, updatable = false)
    private String regions;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AnomalyReportStatus status = AnomalyReportStatus.RUNNING;

    @Column(length = ERROR_LENGTH)
    private String error;

    @Column(name = "previous_date", nullable = false, updatable = false)
    private LocalDate previousDate;

    @Column(name = "articles_hash", nullable = false, length = 64, updatable = false)
    private String articlesHash;

    /** Raport jako JSON ({@code AnomalyReport}); puste, dopóki się liczy. */
    @Column(columnDefinition = "text")
    private String content;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected StocktakeAnomalyReport() {
    }

    public StocktakeAnomalyReport(UUID storeId, UUID stocktakeId, UUID inventoryId, String regions,
            LocalDate previousDate, String articlesHash, AppUser createdBy) {
        this.storeId = storeId;
        this.stocktakeId = stocktakeId;
        this.inventoryId = inventoryId;
        this.regions = regions;
        this.previousDate = previousDate;
        this.articlesHash = articlesHash;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void finish(String content) {
        this.content = content;
        this.status = AnomalyReportStatus.DONE;
        this.finishedAt = Instant.now();
    }

    public void fail(String error) {
        this.error = error.length() > ERROR_LENGTH ? error.substring(0, ERROR_LENGTH) : error;
        this.status = AnomalyReportStatus.FAILED;
        this.finishedAt = Instant.now();
    }

    public AnomalyReportStatus getStatus() {
        return interrupted() ? AnomalyReportStatus.FAILED : status;
    }

    public String getError() {
        return interrupted() ? "Tworzenie raportu zostało przerwane. Uruchom je jeszcze raz." : error;
    }

    private boolean interrupted() {
        return status == AnomalyReportStatus.RUNNING && createdAt.isBefore(Instant.now().minus(LONGEST));
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSourceId() {
        return stocktakeId != null ? stocktakeId : inventoryId;
    }

    public String getRegions() {
        return regions;
    }

    public List<String> regionCodes() {
        return List.of(regions.split(","));
    }

    public LocalDate getPreviousDate() {
        return previousDate;
    }

    public String getArticlesHash() {
        return articlesHash;
    }

    public String getContent() {
        return content;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
