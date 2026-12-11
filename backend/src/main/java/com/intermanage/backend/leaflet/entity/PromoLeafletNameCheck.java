package com.intermanage.backend.leaflet.entity;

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

/** Wynik sprawdzenia przez AI, czy artykuł z kartoteki to towar z gazetki (opis w V257). */
@Entity
@Table(name = "promo_leaflet_name_checks")
public class PromoLeafletNameCheck {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Column(nullable = false, length = 20, updatable = false)
    private String ean;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(name = "leaflet_text", nullable = false, length = 800, updatable = false)
    private String leafletText;

    @Column(name = "catalog_text", nullable = false, length = 800, updatable = false)
    private String catalogText;

    @Column(nullable = false, updatable = false)
    private boolean matches;

    @Column(length = 300, updatable = false)
    private String reason;

    @Column(name = "checked_at", nullable = false, updatable = false)
    private Instant checkedAt;

    protected PromoLeafletNameCheck() {
    }

    public PromoLeafletNameCheck(Store store, String ean, String itm8, String leafletText, String catalogText,
            boolean matches, String reason) {
        this.store = store;
        this.ean = ean;
        this.itm8 = itm8;
        this.leafletText = leafletText;
        this.catalogText = catalogText;
        this.matches = matches;
        this.reason = reason;
        this.checkedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getEan() {
        return ean;
    }

    public String getItm8() {
        return itm8;
    }

    public String getLeafletText() {
        return leafletText;
    }

    public String getCatalogText() {
        return catalogText;
    }

    public boolean isMatches() {
        return matches;
    }

    public String getReason() {
        return reason;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }
}
