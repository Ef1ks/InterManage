package com.intermanage.backend.stocktransfer.entity;

import java.time.Instant;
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

/** Przeniesienie stanu z asystenta zatwierdzone jednym „Tak”: jedno makro na wszystkie pary (opis w V301). */
@Entity
@Table(name = "stock_transfers")
public class StockTransfer {

    private static final int FAILURE_LENGTH = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    /** Mercalys drukuje dane transakcji, a makro zamyka PDF; bez wydruku PDF-a nie ma. */
    @Column(name = "print", nullable = false, updatable = false)
    private boolean print;

    @Column(name = "macro_job_id")
    private UUID macroJobId;

    @Column(length = FAILURE_LENGTH)
    private String failure;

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

    protected StockTransfer() {
    }

    public StockTransfer(UUID storeId, boolean print, AppUser createdBy) {
        this.storeId = storeId;
        this.print = print;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void sent(UUID job) {
        macroJobId = job;
        failure = null;
    }

    /** Makro nie ruszyło. */
    public void failed(String reason) {
        failure = reason.length() > FAILURE_LENGTH ? reason.substring(0, FAILURE_LENGTH) : reason;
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

    public boolean isPrint() {
        return print;
    }

    public UUID getMacroJobId() {
        return macroJobId;
    }

    public String getFailure() {
        return failure;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
