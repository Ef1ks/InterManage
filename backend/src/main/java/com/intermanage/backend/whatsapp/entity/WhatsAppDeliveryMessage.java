package com.intermanage.backend.whatsapp.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Dostawa w kolejce na grupę WhatsApp, a po wysłaniu wpis w historii. Treść powstaje dopiero przy wysyłce. */
@Entity
@Table(name = "whatsapp_delivery_messages")
public class WhatsAppDeliveryMessage {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "delivery_id", nullable = false, updatable = false)
    private UUID deliveryId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "parts_sent", nullable = false)
    private int partsSent;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    protected WhatsAppDeliveryMessage() {
    }

    public WhatsAppDeliveryMessage(UUID storeId, UUID deliveryId) {
        this.storeId = storeId;
        this.deliveryId = deliveryId;
        this.createdAt = Instant.now();
        this.nextAttemptAt = createdAt;
    }

    public void partSent() {
        partsSent++;
    }

    public void sent() {
        attempts++;
        sentAt = Instant.now();
        lastError = null;
    }

    /** Nieudana próba: kolejna o {@code next}, a bez niej wiadomość zostaje porzucona. */
    public void attemptFailed(String error, Instant next) {
        attempts++;
        if (next == null) {
            abandon(error);
        } else {
            lastError = cut(error);
            nextAttemptAt = next;
        }
    }

    public void abandon(String reason) {
        lastError = cut(reason);
        failedAt = Instant.now();
    }

    private static String cut(String value) {
        return value == null || value.length() <= 500 ? value : value.substring(0, 500);
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getDeliveryId() {
        return deliveryId;
    }

    public int getAttempts() {
        return attempts;
    }

    public int getPartsSent() {
        return partsSent;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getSentAt() {
        return sentAt;
    }
}
