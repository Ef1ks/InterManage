package com.intermanage.backend.sales.entity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Wyjaśnienie AI działu odstającego od wzrostu sklepu, dla jednego zestawu faktów (opis w V317). */
@Entity
@Table(name = "department_growth_notes")
public class DepartmentGrowthNote {

    public static final int WHY_LENGTH = 700;
    public static final int OTHER_STORES_LENGTH = 500;
    public static final int ACTION_LENGTH = 280;
    public static final int MAX_ACTIONS = 3;
    public static final int CAUTION_LENGTH = 300;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "region_code", nullable = false, length = 2, updatable = false)
    private String regionCode;

    @Column(name = "facts_hash", nullable = false, length = 64, updatable = false)
    private String factsHash;

    @Column(nullable = false, length = WHY_LENGTH, updatable = false)
    private String why;

    @Column(name = "other_stores", length = OTHER_STORES_LENGTH, updatable = false)
    private String otherStores;

    /** Działania, każde w osobnej linii. */
    @Column(nullable = false, length = 900, updatable = false)
    private String actions;

    @Column(length = CAUTION_LENGTH, updatable = false)
    private String caution;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private GrowthConfidence confidence;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DepartmentGrowthNote() {
    }

    public DepartmentGrowthNote(UUID storeId, String regionCode, String factsHash, String why, String otherStores,
            List<String> actions, String caution, GrowthConfidence confidence) {
        this.storeId = storeId;
        this.regionCode = regionCode;
        this.factsHash = factsHash;
        this.why = why;
        this.otherStores = otherStores;
        this.actions = String.join("\n", actions);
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

    public String getRegionCode() {
        return regionCode;
    }

    public String getFactsHash() {
        return factsHash;
    }

    public String getWhy() {
        return why;
    }

    public String getOtherStores() {
        return otherStores;
    }

    public List<String> getActions() {
        return actions.isEmpty() ? List.of() : List.of(actions.split("\n"));
    }

    public String getCaution() {
        return caution;
    }

    public GrowthConfidence getConfidence() {
        return confidence;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
