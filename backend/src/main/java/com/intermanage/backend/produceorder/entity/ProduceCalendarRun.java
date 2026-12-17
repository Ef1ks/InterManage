package com.intermanage.backend.produceorder.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Budowanie kalendarza sezonowości przez AI, w tle; jedno naraz dla wszystkich sklepów. */
@Entity
@Table(name = "produce_calendar_runs")
public class ProduceCalendarRun {

    public enum Status {
        RUNNING, DONE, FAILED
    }

    /** KINDS: lista rodzajów z całej gamy, NAMES: przypisanie artykułów, SEASONS: sezon i trwałość rodzajów. */
    public enum Stage {
        KINDS, NAMES, SEASONS
    }

    private static final int MAX_MESSAGE = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "started_by", updatable = false)
    private AppUser startedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.RUNNING;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Stage stage = Stage.KINDS;

    @Column(name = "done_count", nullable = false)
    private int doneCount;

    @Column(name = "total_count", nullable = false)
    private int totalCount;

    @Column(length = MAX_MESSAGE)
    private String message;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected ProduceCalendarRun() {
    }

    public ProduceCalendarRun(Store store, AppUser startedBy) {
        this.store = store;
        this.startedBy = startedBy;
        this.startedAt = Instant.now();
    }

    public void progress(Stage stage, int done, int total) {
        this.stage = stage;
        this.doneCount = done;
        this.totalCount = total;
    }

    public void finish(Status status, String message) {
        this.status = status;
        this.message = message != null && message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) : message;
        this.finishedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Status getStatus() {
        return status;
    }

    public Stage getStage() {
        return stage;
    }

    public int getDoneCount() {
        return doneCount;
    }

    public int getTotalCount() {
        return totalCount;
    }

    public String getMessage() {
        return message;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
