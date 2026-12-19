package com.intermanage.backend.whatsapp.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Grupa WhatsApp sklepu, na którą idą przyjęte dostawy; bez wiersza powiadomienia są wyłączone. */
@Entity
@Table(name = "whatsapp_store_settings")
public class WhatsAppStoreSettings {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "group_id", length = 64)
    private String groupId;

    @Column(name = "group_name", length = 200)
    private String groupName;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WhatsAppStoreSettings() {
    }

    public WhatsAppStoreSettings(UUID storeId) {
        this.storeId = storeId;
        this.updatedAt = Instant.now();
    }

    public void update(String groupId, String groupName, boolean enabled, UUID by) {
        this.groupId = groupId;
        this.groupName = groupName == null || groupName.length() <= 200 ? groupName : groupName.substring(0, 200);
        this.enabled = enabled;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getGroupName() {
        return groupName;
    }

    public boolean isEnabled() {
        return enabled;
    }
}
