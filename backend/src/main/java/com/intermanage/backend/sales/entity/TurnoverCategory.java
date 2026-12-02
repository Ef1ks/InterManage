package com.intermanage.backend.sales.entity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Kategoria pliku obrotów z dostawcami: nazwa kolumny z szablonu i kody nomenklatury (2, 4 albo 6 cyfr). Wspólna dla
 * całej aplikacji; usunięcie to znacznik.
 */
@Entity
@Table(name = "supplier_turnover_categories")
public class TurnoverCategory {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 200)
    private String name;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "nomenclature_codes", nullable = false, columnDefinition = "text[]")
    private List<String> nomenclatureCodes;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected TurnoverCategory() {
    }

    public TurnoverCategory(String name, List<String> nomenclatureCodes, AppUser createdBy) {
        this.name = name;
        this.nomenclatureCodes = nomenclatureCodes;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void update(String name, List<String> nomenclatureCodes, AppUser by) {
        this.name = name;
        this.nomenclatureCodes = nomenclatureCodes;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public void markDeleted(AppUser by) {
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

    public String getName() {
        return name;
    }

    public List<String> getNomenclatureCodes() {
        return nomenclatureCodes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
