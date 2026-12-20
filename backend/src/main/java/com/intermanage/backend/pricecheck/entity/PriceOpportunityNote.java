package com.intermanage.backend.pricecheck.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Uzasadnienie AI artykułu z okazji cenowych dla jednego zestawu faktów (opis w V302). */
@Entity
@Table(name = "price_opportunity_notes")
public class PriceOpportunityNote {

    public static final int WHY_LENGTH = 400;
    public static final int CAUTION_LENGTH = 200;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(name = "facts_hash", nullable = false, length = 64, updatable = false)
    private String factsHash;

    @Column(nullable = false, length = WHY_LENGTH, updatable = false)
    private String why;

    @Column(length = CAUTION_LENGTH, updatable = false)
    private String caution;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private PriceOpportunityConfidence confidence;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PriceOpportunityNote() {
    }

    public PriceOpportunityNote(UUID storeId, String itm8, String factsHash, String why, String caution,
            PriceOpportunityConfidence confidence) {
        this.storeId = storeId;
        this.itm8 = itm8;
        this.factsHash = factsHash;
        this.why = why;
        this.caution = caution;
        this.confidence = confidence;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getItm8() {
        return itm8;
    }

    public String getFactsHash() {
        return factsHash;
    }

    public String getWhy() {
        return why;
    }

    public String getCaution() {
        return caution;
    }

    public PriceOpportunityConfidence getConfidence() {
        return confidence;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
