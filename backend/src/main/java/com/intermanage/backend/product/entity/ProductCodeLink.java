package com.intermanage.backend.product.entity;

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
import jakarta.persistence.Table;

/**
 * Zatwierdzone dopięcie kodu EAN do artykułu w Mercalys (V278). Wpis mówi tylko, że to zlecono: czy kod jest już przy
 * artykule, widać w kartotece i multikodach albo po oznaczeniu jako zrobione ręcznie. Anulowanie to znacznik.
 */
@Entity
@Table(name = "product_code_links")
public class ProductCodeLink {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(nullable = false, length = 13, updatable = false)
    private String ean;

    @Column(updatable = false)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "done_by")
    private AppUser doneBy;

    @Column(name = "done_at")
    private Instant doneAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected ProductCodeLink() {
    }

    public ProductCodeLink(UUID storeId, String itm8, String ean, String name, AppUser by) {
        this.storeId = storeId;
        this.itm8 = itm8;
        this.ean = ean;
        this.name = name;
        this.createdBy = by;
        this.createdAt = Instant.now();
    }

    /** {@code by} puste: dopięcie potwierdził raport z kodem, a nie osoba. */
    public void done(AppUser by) {
        if (doneAt == null) {
            doneAt = Instant.now();
            doneBy = by;
        }
    }

    public void undone() {
        doneAt = null;
        doneBy = null;
    }

    public void cancel(AppUser by) {
        if (cancelledAt == null) {
            cancelledAt = Instant.now();
            cancelledBy = by;
        }
    }

    public void restore() {
        cancelledAt = null;
        cancelledBy = null;
    }

    public UUID getId() {
        return id;
    }

    public String getItm8() {
        return itm8;
    }

    public String getEan() {
        return ean;
    }

    public String getName() {
        return name;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDoneAt() {
        return doneAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
