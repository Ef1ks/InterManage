package com.intermanage.backend.meat.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.meat.entity.MeatPurchaseSettings;

public interface MeatPurchaseSettingsRepository extends JpaRepository<MeatPurchaseSettings, UUID> {
}
