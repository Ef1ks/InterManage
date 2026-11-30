package com.intermanage.backend.delirecipe.entity;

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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Składnik wyrobu: nazwa, ilość na partię i jednostka. Zmiana składu daje pozycji znacznik {@code removed_at}. */
@Entity
@Table(name = "deli_recipe_items")
public class DeliRecipeItem {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "recipe_id", nullable = false, updatable = false)
    private UUID recipeId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(nullable = false, updatable = false, length = 200)
    private String name;

    @Column(name = "name_key", nullable = false, updatable = false, length = 200)
    private String nameKey;

    @Column(nullable = false, updatable = false, precision = 12, scale = 3)
    private BigDecimal quantity;

    @Column(nullable = false, updatable = false, length = 10)
    private String unit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "removed_by")
    private AppUser removedBy;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected DeliRecipeItem() {
    }

    public DeliRecipeItem(UUID recipeId, int position, String name, String nameKey, BigDecimal quantity, String unit,
            AppUser by) {
        this.recipeId = recipeId;
        this.position = position;
        this.name = name;
        this.nameKey = nameKey;
        this.quantity = quantity;
        this.unit = unit;
        this.createdBy = by;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void remove(AppUser by) {
        removedAt = Instant.now();
        removedBy = by;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRecipeId() {
        return recipeId;
    }

    public int getPosition() {
        return position;
    }

    public String getName() {
        return name;
    }

    public String getNameKey() {
        return nameKey;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public String getUnit() {
        return unit;
    }
}
