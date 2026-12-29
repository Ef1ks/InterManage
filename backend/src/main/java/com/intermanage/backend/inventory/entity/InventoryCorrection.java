package com.intermanage.backend.inventory.entity;

import java.math.BigDecimal;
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
 * Ilość policzona zmieniona ręcznie na stronie. Do sum wchodzi {@code change}, więc lista wgrana później dolicza się do
 * niej jak w Mercalys. Cofnięta zostaje w bazie ze znacznikiem.
 */
@Entity
@Table(name = "store_inventory_corrections")
public class InventoryCorrection {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "inventory_id", nullable = false, updatable = false)
    private UUID inventoryId;

    /** ITM8, a bez niego EAN bez zer wiodących. */
    @Column(nullable = false, updatable = false)
    private String code;

    @Column(updatable = false)
    private String itm8;

    @Column(updatable = false)
    private String ean;

    @Column(updatable = false)
    private String name;

    /** Puste: artykuł nie był policzony. */
    @Column(name = "quantity_before", precision = 14, scale = 3, updatable = false)
    private BigDecimal quantityBefore;

    @Column(name = "quantity_after", nullable = false, precision = 14, scale = 3, updatable = false)
    private BigDecimal quantityAfter;

    @Column(nullable = false, precision = 14, scale = 3, updatable = false)
    private BigDecimal change;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected InventoryCorrection() {
    }

    public InventoryCorrection(UUID inventoryId, String code, String itm8, String ean, String name, BigDecimal before,
            BigDecimal after, AppUser createdBy) {
        this.inventoryId = inventoryId;
        this.code = code;
        this.itm8 = itm8;
        this.ean = ean;
        this.name = name;
        this.quantityBefore = before;
        this.quantityAfter = after;
        this.change = before == null ? after : after.subtract(before);
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void delete(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public BigDecimal getQuantityBefore() {
        return quantityBefore;
    }

    public BigDecimal getQuantityAfter() {
        return quantityAfter;
    }

    public BigDecimal getChange() {
        return change;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
