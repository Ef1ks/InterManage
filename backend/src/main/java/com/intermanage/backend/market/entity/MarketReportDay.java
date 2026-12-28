package com.intermanage.backend.market.entity;

import java.time.Instant;
import java.time.LocalDate;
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

/** Raport z Marketu za jeden dzień: czeka na pobranie albo jest pobrany (opis w V326__market_reports.sql). */
@Entity
@Table(name = "market_report_days")
public class MarketReportDay {

    /** Tyle nieudanych prób i dzień czeka na ponowne zlecenie przez osobę. */
    public static final int MAX_ATTEMPTS = 3;
    private static final int ERROR_LENGTH = 1000;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private MarketReport report;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_by")
    private AppUser requestedBy;

    @Column(name = "job_id")
    private UUID jobId;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "imported_at")
    private Instant importedAt;

    @Column(nullable = false)
    private boolean complete;

    @Column(name = "row_count", nullable = false)
    private int rowCount;

    protected MarketReportDay() {
    }

    public MarketReportDay(UUID storeId, MarketReport report, LocalDate day, AppUser requestedBy) {
        this.storeId = storeId;
        this.report = report;
        this.day = day;
        this.requestedBy = requestedBy;
        this.requestedAt = Instant.now();
    }

    /** Osoba zleciła dzień jeszcze raz (także pobrany): próby od zera, a dane zostają do nowego pobrania. */
    public void request(AppUser by) {
        requestedBy = by;
        requestedAt = Instant.now();
        complete = false;
        attempts = 0;
        lastError = null;
    }

    public void taken(UUID job) {
        jobId = job;
    }

    public void imported(int rows, boolean wholeDay, Instant now) {
        rowCount = rows;
        complete = wholeDay;
        importedAt = now;
        jobId = null;
        lastError = null;
    }

    /** Makro się skończyło bez tego dnia; {@code counts}: komputer próbował. */
    public void missed(boolean counts, String message) {
        jobId = null;
        if (counts) {
            attempts++;
            lastError = message == null ? null : message.length() > ERROR_LENGTH ? message.substring(0, ERROR_LENGTH)
                    : message;
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public MarketReport getReport() {
        return report;
    }

    public LocalDate getDay() {
        return day;
    }

    public UUID getJobId() {
        return jobId;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getImportedAt() {
        return importedAt;
    }

    public boolean isComplete() {
        return complete;
    }

    public int getRowCount() {
        return rowCount;
    }
}
