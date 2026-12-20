package com.intermanage.backend.offer.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.offer.entity.OfferStoreSettings;

public interface OfferStoreSettingsRepository extends JpaRepository<OfferStoreSettings, UUID> {
}
