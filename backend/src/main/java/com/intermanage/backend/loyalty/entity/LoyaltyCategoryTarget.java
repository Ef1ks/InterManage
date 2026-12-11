package com.intermanage.backend.loyalty.entity;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Wiersz wierności dla kategorii pliku obrotów w sklepie (opis w V261__loyalty_category_targets.sql). */
@Entity
@Table(name = "loyalty_category_targets")
public class LoyaltyCategoryTarget {

    @Embeddable
    public record Key(@Column(name = "store_id") UUID storeId, @Column(name = "category_id") UUID categoryId)
            implements Serializable {
    }

    @EmbeddedId
    private Key id;

    /** Kod wiersza wierności; {@code null} = nie liczyć do wierności. */
    @Column(name = "region_code")
    private String regionCode;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "set_by")
    private AppUser setBy;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    protected LoyaltyCategoryTarget() {
    }

    public LoyaltyCategoryTarget(UUID storeId, UUID categoryId) {
        this.id = new Key(storeId, categoryId);
    }

    public void set(String regionCode, AppUser by) {
        this.regionCode = regionCode;
        this.setBy = by;
        this.setAt = Instant.now();
    }

    public Key getId() {
        return id;
    }

    public String getRegionCode() {
        return regionCode;
    }
}
