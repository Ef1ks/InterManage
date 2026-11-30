package com.intermanage.backend.delirecipe.entity;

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

/** Wgranie arkusza z recepturami: ile wyrobów dodało, ile pominęło, ile pozycji składu zapisało. */
@Entity
@Table(name = "deli_recipe_imports")
public class DeliRecipeImport {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "file_name", nullable = false, length = 300)
    private String fileName;

    @Column(name = "created_count", nullable = false)
    private int createdCount;

    @Column(name = "skipped_count", nullable = false)
    private int skippedCount;

    @Column(name = "item_count", nullable = false)
    private int itemCount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DeliRecipeImport() {
    }

    public DeliRecipeImport(UUID storeId, String fileName, AppUser by) {
        this.storeId = storeId;
        this.fileName = fileName;
        this.createdBy = by;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void finish(int createdCount, int skippedCount, int itemCount) {
        this.createdCount = createdCount;
        this.skippedCount = skippedCount;
        this.itemCount = itemCount;
    }

    public UUID getId() {
        return id;
    }
}
