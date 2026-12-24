package com.intermanage.backend.storeprotocol.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.store.entity.ProtocolKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Protokół z asystenta zatwierdzony przez osobę: jeden plik i jedno makro (opis w V323). */
@Entity
@Table(name = "store_protocols")
public class StoreProtocol {

    private static final int FAILURE_LENGTH = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "proposal_id", updatable = false)
    private UUID proposalId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private ProtocolKind kind;

    @Column(nullable = false, updatable = false)
    private int copies;

    @Column(name = "file_name", nullable = false, length = 120, updatable = false)
    private String fileName;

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

    protected StoreProtocol() {
    }

    public StoreProtocol(UUID storeId, UUID proposalId, ProtocolKind kind, int copies, String fileName,
            AppUser createdBy) {
        this.storeId = storeId;
        this.proposalId = proposalId;
        this.kind = kind;
        this.copies = copies;
        this.fileName = fileName;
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

    public UUID getProposalId() {
        return proposalId;
    }

    public ProtocolKind getKind() {
        return kind;
    }

    public int getCopies() {
        return copies;
    }

    public String getFileName() {
        return fileName;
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
