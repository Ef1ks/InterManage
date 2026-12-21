package com.intermanage.backend.bakery.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Rozliczanie zwrotów dostawcy piekarni dla każdego dnia tygodnia (opis w V312__bakery_return_rules.sql). */
@Entity
@Table(name = "bakery_return_rules")
public class BakeryReturnRule {

    @Id
    @Column(name = "supplier_id")
    private UUID supplierId;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private List<String> days = new ArrayList<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BakeryReturnRule() {
    }

    public BakeryReturnRule(UUID supplierId) {
        this.supplierId = supplierId;
    }

    /** {@code days}: od poniedziałku do niedzieli. */
    public void set(List<BakeryReturnSettlement> days, AppUser user) {
        this.days = new ArrayList<>(days.stream().map(BakeryReturnSettlement::name).toList());
        this.updatedBy = user;
        this.updatedAt = Instant.now();
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public List<BakeryReturnSettlement> getDays() {
        return days.stream().map(BakeryReturnSettlement::valueOf).toList();
    }
}
