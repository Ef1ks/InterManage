package com.intermanage.backend.sales.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Odpowiedź pliku obrotów dla pary dostawca (NIP) + kod nomenklatury: kolumna ({@code category}) albo „nie liczyć”
 * ({@code category} null). Wspólna dla aplikacji jak kategorie; usunięcie to znacznik.
 */
@Entity
@Table(name = "supplier_turnover_rules")
public class TurnoverRule {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 10, updatable = false)
    private String nip;

    @Column(name = "supplier_name", nullable = false, length = 200, updatable = false)
    private String supplierName;

    /** Kod kategorii pasujący do linii albo rejon linii bez kategorii; {@code ""} = linie bez nomenklatury. */
    @Column(nullable = false, length = 6, updatable = false)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", updatable = false)
    private TurnoverCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private TurnoverRuleSource source;

    @Column(name = "source_month", updatable = false)
    private LocalDate sourceMonth;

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

    protected TurnoverRule() {
    }

    public TurnoverRule(String nip, String supplierName, String code, TurnoverCategory category,
            TurnoverRuleSource source, LocalDate sourceMonth, AppUser createdBy) {
        this.nip = nip;
        this.supplierName = supplierName;
        this.code = code;
        this.category = category;
        this.source = source;
        this.sourceMonth = sourceMonth;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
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

    public String getNip() {
        return nip;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public String getCode() {
        return code;
    }

    public TurnoverCategory getCategory() {
        return category;
    }

    public TurnoverRuleSource getSource() {
        return source;
    }

    public LocalDate getSourceMonth() {
        return sourceMonth;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
