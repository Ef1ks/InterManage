package com.intermanage.backend.whatsapp.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.whatsapp.entity.WhatsAppStoreSettings;

public interface WhatsAppStoreSettingsRepository extends JpaRepository<WhatsAppStoreSettings, UUID> {
}
