package com.intermanage.backend.portal.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Sprawdzenie jednej strony portalu przez agenta sklepu (opis w V259__portal_reports.sql). */
@Entity
@Table(name = "portal_tasks")
public class PortalTask {

    private static final int MESSAGE_LENGTH = 4000;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private PortalTaskKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PortalTaskStatus status;

    @Column(updatable = false)
    private String reason;

    @Column(name = "due_at", nullable = false, updatable = false)
    private Instant dueAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "agent_id")
    private UUID agentId;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(nullable = false)
    private int pages;

    @Column(name = "files_new", nullable = false)
    private int filesNew;

    @Column
    private String message;

    protected PortalTask() {
    }

    public PortalTask(UUID storeId, PortalTaskKind kind, String reason, Instant dueAt) {
        this.storeId = storeId;
        this.kind = kind;
        this.reason = reason;
        this.dueAt = dueAt;
        this.createdAt = Instant.now();
        this.status = PortalTaskStatus.WAITING;
    }

    public void start(UUID agentId) {
        this.status = PortalTaskStatus.RUNNING;
        this.agentId = agentId;
        this.startedAt = Instant.now();
    }

    public void pageRead() {
        pages++;
    }

    public void fileSaved() {
        filesNew++;
    }

    public void finish(boolean ok, String message) {
        this.status = ok ? PortalTaskStatus.DONE : PortalTaskStatus.FAILED;
        this.finishedAt = Instant.now();
        this.message = message == null || message.length() <= MESSAGE_LENGTH ? message
                : message.substring(0, MESSAGE_LENGTH);
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public PortalTaskKind getKind() {
        return kind;
    }

    public PortalTaskStatus getStatus() {
        return status;
    }

    public String getReason() {
        return reason;
    }

    public Instant getDueAt() {
        return dueAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getAgentId() {
        return agentId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public int getPages() {
        return pages;
    }

    public int getFilesNew() {
        return filesNew;
    }

    public String getMessage() {
        return message;
    }
}
