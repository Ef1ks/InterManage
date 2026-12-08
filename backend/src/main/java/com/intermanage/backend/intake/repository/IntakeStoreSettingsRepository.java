package com.intermanage.backend.intake.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.intake.entity.IntakeStoreSettings;

public interface IntakeStoreSettingsRepository extends JpaRepository<IntakeStoreSettings, UUID> {
}
