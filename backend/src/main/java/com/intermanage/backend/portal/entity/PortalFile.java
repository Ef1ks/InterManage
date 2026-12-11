package com.intermanage.backend.portal.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Plik pobrany z portalu tak, jak przyszedł (opis w V259__portal_reports.sql). */
@Entity
@Table(name = "portal_files")
public class PortalFile {

    private static final int ERROR_LENGTH = 4000;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private PortalTaskKind kind;

    @Column(name = "source_key", nullable = false, updatable = false)
    private String sourceKey;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Basic(fetch = FetchType.LAZY)
    @Column(nullable = false, updatable = false)
    private byte[] content;

    @Column(nullable = false, updatable = false)
    private int size;

    @Column(name = "task_id", updatable = false)
    private UUID taskId;

    @Column(name = "downloaded_at", nullable = false, updatable = false)
    private Instant downloadedAt;

    @Column(name = "imported_at")
    private Instant importedAt;

    @Column(name = "import_error")
    private String importError;

    protected PortalFile() {
    }

    public PortalFile(UUID storeId, PortalTaskKind kind, String sourceKey, String fileName, byte[] content,
            UUID taskId) {
        this.storeId = storeId;
        this.kind = kind;
        this.sourceKey = sourceKey;
        this.fileName = fileName;
        this.content = content;
        this.size = content.length;
        this.taskId = taskId;
        this.downloadedAt = Instant.now();
    }

    /** Wynik wczytania; {@code error} puste = wczytany bez błędu. */
    public void imported(String error) {
        this.importedAt = Instant.now();
        this.importError = error == null || error.length() <= ERROR_LENGTH ? error : error.substring(0, ERROR_LENGTH);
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

    public String getSourceKey() {
        return sourceKey;
    }

    public String getFileName() {
        return fileName;
    }

    public byte[] getContent() {
        return content;
    }

    public String getImportError() {
        return importError;
    }
}
