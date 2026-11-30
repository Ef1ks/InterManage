package com.intermanage.backend.shelf.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.shelf.entity.ShelfSettings;

public interface ShelfSettingsRepository extends JpaRepository<ShelfSettings, UUID> {
}
