package com.intermanage.backend.offer.entity;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Hurtownia, od której wczytujemy oferty: pełny adres nadawcy ({@code handlowiec@hurtownia.pl}) albo cała domena
 * ({@code @hurtownia.pl}). Usunięcie z listy to {@code deletedAt}, przywrócenie je zdejmuje.
 */
@Entity
@Table(name = "offer_senders")
public class OfferSender {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 320, updatable = false)
    private String address;

    @Column(nullable = false, length = 200)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected OfferSender() {
    }

    public OfferSender(String address, String name, AppUser by) {
        this.address = address;
        this.name = name;
        this.createdBy = by;
        this.createdAt = Instant.now();
    }

    /** Czy mail od {@code fromAddress} jest od tej hurtowni (adres dokładnie albo domena). */
    public boolean matches(String fromAddress) {
        if (fromAddress == null) {
            return false;
        }
        String from = fromAddress.strip().toLowerCase(Locale.ROOT);
        return address.startsWith("@") ? from.endsWith(address) : from.equals(address);
    }

    public void delete(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public String getAddress() {
        return address;
    }

    public String getName() {
        return name;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
