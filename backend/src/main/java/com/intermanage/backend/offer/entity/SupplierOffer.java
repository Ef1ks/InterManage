package com.intermanage.backend.offer.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Oferta hurtowni z załącznika maila. Wspólna dla firmy; z kartoteką sklepu łączy ją dopiero odczyt. */
@Entity
@Table(name = "supplier_offers")
public class SupplierOffer {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "mail_id", nullable = false, updatable = false)
    private UUID mailId;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private UUID senderId;

    @Column(name = "file_name", nullable = false, length = 300, updatable = false)
    private String fileName;

    @Column(name = "sender_name", length = 300, updatable = false)
    private String senderName;

    @Column(name = "sender_email", length = 320, updatable = false)
    private String senderEmail;

    @Column(name = "offered_at", nullable = false, updatable = false)
    private Instant offeredAt;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "replaced_at")
    private Instant replacedAt;

    @Column(name = "applied_at")
    private Instant appliedAt;

    @Column(name = "new_count")
    private Integer newCount;

    @Column(name = "deactivated_count")
    private Integer deactivatedCount;

    @Column(name = "price_changed_count")
    private Integer priceChangedCount;

    /** Plik dużo krótszy niż katalog hurtowni (np. urwany): niczego nie wyłączył. */
    @Column(nullable = false)
    private boolean partial;

    protected SupplierOffer() {
    }

    public SupplierOffer(UUID mailId, UUID senderId, String fileName, String senderName, String senderEmail, Instant offeredAt,
            int lineCount) {
        this.mailId = mailId;
        this.senderId = senderId;
        this.fileName = fileName.length() <= 300 ? fileName : fileName.substring(0, 300);
        this.senderName = senderName;
        this.senderEmail = senderEmail;
        this.offeredAt = offeredAt;
        this.lineCount = lineCount;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getMailId() {
        return mailId;
    }

    public UUID getSenderId() {
        return senderId;
    }

    public String getFileName() {
        return fileName;
    }

    public String getSenderName() {
        return senderName;
    }

    public String getSenderEmail() {
        return senderEmail;
    }

    public Instant getOfferedAt() {
        return offeredAt;
    }

    public int getLineCount() {
        return lineCount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReplacedAt() {
        return replacedAt;
    }

    /** Oferta odświeżyła katalog hurtowni. */
    public void applied(int newCount, int deactivatedCount, int priceChangedCount, boolean partial) {
        this.appliedAt = Instant.now();
        this.newCount = newCount;
        this.deactivatedCount = deactivatedCount;
        this.priceChangedCount = priceChangedCount;
        this.partial = partial;
    }

    public Instant getAppliedAt() {
        return appliedAt;
    }

    public Integer getNewCount() {
        return newCount;
    }

    public Integer getDeactivatedCount() {
        return deactivatedCount;
    }

    public Integer getPriceChangedCount() {
        return priceChangedCount;
    }

    public boolean isPartial() {
        return partial;
    }
}
