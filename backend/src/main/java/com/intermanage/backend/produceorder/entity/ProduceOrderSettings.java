package com.intermanage.backend.produceorder.entity;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Ustawienia zamawiania warzyw w sklepie; brak wiersza = domyślne (bez stanów). */
@Entity
@Table(name = "produce_order_settings")
public class ProduceOrderSettings {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    /** Czy od propozycji odjąć stan z kartoteki. */
    @Column(name = "use_stock", nullable = false)
    private boolean useStock;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProduceOrderSettings() {
    }

    public ProduceOrderSettings(UUID storeId) {
        this.storeId = storeId;
    }

    public void update(boolean useStock, AppUser user) {
        this.useStock = useStock;
        this.updatedBy = user;
        this.updatedAt = Instant.now();
    }

    public boolean isUseStock() {
        return useStock;
    }
}
