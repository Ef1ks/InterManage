package com.intermanage.backend.meat.entity;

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

/** Ustawienia zakupu mięsa sklepu (opis w V309__meat_scan_queue.sql). */
@Entity
@Table(name = "meat_purchase_settings")
public class MeatPurchaseSettings {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "notify_conversation_id")
    private UUID notifyConversationId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MeatPurchaseSettings() {
    }

    public MeatPurchaseSettings(UUID storeId) {
        this.storeId = storeId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getNotifyConversationId() {
        return notifyConversationId;
    }

    public AppUser getUpdatedBy() {
        return updatedBy;
    }

    public void update(UUID notifyConversationId, AppUser by) {
        this.notifyConversationId = notifyConversationId;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }
}
