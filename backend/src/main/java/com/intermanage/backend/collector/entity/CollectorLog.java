package com.intermanage.backend.collector.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Dziennik kolektora wysłany z urządzenia; wiersze się nie zmieniają. */
@Entity
@Table(name = "collector_logs")
public class CollectorLog {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collector_id", nullable = false, updatable = false)
    private StoreCollector collector;

    @Column(name = "program_version", length = 50, updatable = false)
    private String programVersion;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String content;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private int sizeBytes;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    protected CollectorLog() {
    }

    public CollectorLog(Store store, StoreCollector collector, String programVersion, String content, int sizeBytes) {
        this.store = store;
        this.collector = collector;
        this.programVersion = programVersion;
        this.content = content;
        this.sizeBytes = sizeBytes;
        this.uploadedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getProgramVersion() {
        return programVersion;
    }

    public String getContent() {
        return content;
    }

    public int getSizeBytes() {
        return sizeBytes;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }
}
