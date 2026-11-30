package com.intermanage.backend.basedelivery.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Bon z portalu, który zadanie w tle próbowało pobrać (opis w V212__base_delivery_auto_fetch.sql). Pobrany raz nie
 * wraca, nieudany ponawia się z przerwą, najwyżej {@code MAX_ATTEMPTS} razy.
 */
@Entity
@Table(name = "base_delivery_portal_fetches")
public class BasePortalFetch {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 40, updatable = false)
    private String number;

    @Column(name = "document_date")
    private LocalDate documentDate;

    @Column(name = "seen_at", nullable = false, updatable = false)
    private Instant seenAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "fetched_at")
    private Instant fetchedAt;

    @Column(name = "delivery_id")
    private UUID deliveryId;

    protected BasePortalFetch() {
    }

    public BasePortalFetch(UUID storeId, String number, LocalDate documentDate) {
        this.storeId = storeId;
        this.number = number;
        this.documentDate = documentDate;
        this.seenAt = Instant.now();
    }

    public void fetched(UUID deliveryId) {
        attempts++;
        lastAttemptAt = Instant.now();
        lastError = null;
        fetchedAt = lastAttemptAt;
        this.deliveryId = deliveryId;
    }

    /** Bon był już wgrany, zanim zadanie do niego doszło (z pliku albo z portalu przez osobę). */
    public void alreadyLoaded() {
        fetchedAt = Instant.now();
    }

    public void failed(String error) {
        attempts++;
        lastAttemptAt = Instant.now();
        lastError = error == null ? "Nieznany błąd" : error.length() > 1000 ? error.substring(0, 1000) : error;
    }

    public String getNumber() {
        return number;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getLastAttemptAt() {
        return lastAttemptAt;
    }

    public Instant getFetchedAt() {
        return fetchedAt;
    }
}
