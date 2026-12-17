package com.intermanage.backend.produceorder.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.produceorder.entity.ProduceOrderSettings;

public interface ProduceOrderSettingsRepository extends JpaRepository<ProduceOrderSettings, UUID> {
}
