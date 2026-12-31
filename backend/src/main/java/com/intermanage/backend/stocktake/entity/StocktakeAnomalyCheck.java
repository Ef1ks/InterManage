package com.intermanage.backend.stocktake.entity;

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

/** „Sprawdzone” przy marce albo artykule raportu anomalii; obowiązuje też w następnych raportach tego źródła. */
@Entity
@Table(name = "stocktake_anomaly_checks")
public class StocktakeAnomalyCheck {

    public static final int KEY_LENGTH = 200;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "source_id", nullable = false, updatable = false)
    private UUID sourceId;

    @Column(name = "item_key", nullable = false, length = KEY_LENGTH, updatable = false)
    private String itemKey;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "checked_by", updatable = false)
    private AppUser checkedBy;

    @Column(name = "checked_at", nullable = false, updatable = false)
    private Instant checkedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "undone_by")
    private AppUser undoneBy;

    @Column(name = "undone_at")
    private Instant undoneAt;

    protected StocktakeAnomalyCheck() {
    }

    public StocktakeAnomalyCheck(UUID sourceId, String itemKey, AppUser checkedBy) {
        this.sourceId = sourceId;
        this.itemKey = itemKey;
        this.checkedBy = checkedBy;
        this.checkedAt = Instant.now();
    }

    public void undo(AppUser user) {
        this.undoneBy = user;
        this.undoneAt = Instant.now();
    }

    public String getItemKey() {
        return itemKey;
    }

    public AppUser getCheckedBy() {
        return checkedBy;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }
}
