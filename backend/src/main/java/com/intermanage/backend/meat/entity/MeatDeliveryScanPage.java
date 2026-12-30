package com.intermanage.backend.meat.entity;

import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Kolejna strona dokumentu WZ (od drugiej); pierwsza jest w {@link MeatDeliveryScan} (V343__meat_scan_pages.sql). */
@Entity
@Table(name = "meat_delivery_scan_pages")
public class MeatDeliveryScanPage {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "scan_id", nullable = false, updatable = false)
    private MeatDeliveryScan scan;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(nullable = false, updatable = false)
    private long size;

    @Column(nullable = false, updatable = false)
    private byte[] content;

    protected MeatDeliveryScanPage() {
    }

    public MeatDeliveryScanPage(MeatDeliveryScan scan, int position, String fileName, String contentType,
            byte[] content) {
        this.scan = scan;
        this.position = position;
        this.fileName = fileName;
        this.contentType = contentType;
        this.size = content.length;
        this.content = content;
    }

    public UUID getId() {
        return id;
    }

    public int getPosition() {
        return position;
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
}
