package com.intermanage.backend.produceorder.entity;

import java.time.Instant;
import java.time.LocalDate;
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

/** Wyjątek od stałych dni dostaw warzyw w sklepie: dodatkowa dostawa ({@code delivers}) albo odwołana stała. */
@Entity
@Table(name = "produce_delivery_days")
public class ProduceDeliveryDay {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(nullable = false, updatable = false)
    private boolean delivers;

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

    protected ProduceDeliveryDay() {
    }

    public ProduceDeliveryDay(UUID storeId, LocalDate day, boolean delivers, AppUser user) {
        this.storeId = storeId;
        this.day = day;
        this.delivers = delivers;
        this.createdBy = user;
        this.createdAt = Instant.now();
    }

    public void delete(AppUser user) {
        this.deletedBy = user;
        this.deletedAt = Instant.now();
    }

    public void restore() {
        this.deletedBy = null;
        this.deletedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public LocalDate getDay() {
        return day;
    }

    public boolean isDelivers() {
        return delivers;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
