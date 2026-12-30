package com.intermanage.backend.meat.entity;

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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Skan albo zdjęcie dokumentu WZ (opis w V63__meat_deliveries.sql). */
@Entity
@Table(name = "meat_delivery_scans")
public class MeatDeliveryScan {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(nullable = false, updatable = false)
    private long size;

    @Column(nullable = false, updatable = false)
    private byte[] content;

    /** Liczba zdjęć dokumentu; dalsze strony są w {@link MeatDeliveryScanPage}. */
    @Column(name = "page_count", nullable = false, updatable = false)
    private int pageCount = 1;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** READING (AI czyta w tle), DONE, FAILED. */
    @Column(nullable = false, length = 10)
    private String status = DONE;

    /** Odczyt w JSON ({@code MeatScanResult}) do sprawdzenia; tylko z odczytu w tle. */
    @Column
    private String result;

    @Column(length = 500)
    private String error;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "dismissed_at")
    private Instant dismissedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "dismissed_by")
    private AppUser dismissedBy;

    public static final String READING = "READING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    protected MeatDeliveryScan() {
    }

    public MeatDeliveryScan(UUID storeId, String fileName, String contentType, byte[] content, int pageCount,
            AppUser createdBy) {
        this.storeId = storeId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.size = content.length;
        this.content = content;
        this.pageCount = pageCount;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getFileName() {
        return fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public byte[] getContent() {
        return content;
    }

    public int getPageCount() {
        return pageCount;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getStatus() {
        return status;
    }

    public String getResult() {
        return result;
    }

    public String getError() {
        return error;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public boolean isDismissed() {
        return dismissedAt != null;
    }

    /** Czeka na odczyt w tle (nowy albo ponowiony). */
    public void queue() {
        status = READING;
        error = null;
        result = null;
        readAt = null;
    }

    public void read(String json) {
        status = DONE;
        result = json;
        error = null;
        readAt = Instant.now();
    }

    public void fail(String message) {
        status = FAILED;
        error = message == null ? null : message.length() > 500 ? message.substring(0, 500) : message;
        readAt = Instant.now();
    }

    public void dismiss(AppUser by) {
        dismissedAt = Instant.now();
        dismissedBy = by;
    }

    public void restore() {
        dismissedAt = null;
        dismissedBy = null;
    }
}
