package com.intermanage.backend.shelf.service;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.entity.ShelfFeature;
import com.intermanage.backend.shelf.repository.ShelfFeatureRepository;

/**
 * Przełącznik modułu mapy sklepu i dat ważności w sklepie: domyślnie wyłączony, zmienia go tylko właściciel. Każdy
 * endpoint modułu (także API kolektora) sprawdza go przez {@link #require}.
 */
@Service
public class ShelfFeatureService {

    public static final String DISABLED = "Mapa sklepu i daty ważności są wyłączone w tym sklepie";

    private final ShelfFeatureRepository features;

    public ShelfFeatureService(ShelfFeatureRepository features) {
        this.features = features;
    }

    @Transactional(readOnly = true)
    public boolean isEnabled(UUID storeId) {
        return features.isEnabled(storeId);
    }

    public void require(UUID storeId) {
        if (!features.isEnabled(storeId)) {
            throw ApiException.forbidden(DISABLED);
        }
    }

    @Transactional(readOnly = true)
    public List<UUID> enabledStores(Collection<UUID> storeIds) {
        return storeIds.isEmpty() ? List.of() : features.findEnabledStoreIds(storeIds);
    }

    @Transactional(readOnly = true)
    public ShelfDtos.Feature get(UUID storeId) {
        return features.findActive(storeId).map(f -> new ShelfDtos.Feature(true, f.getEnabledAt()))
                .orElse(new ShelfDtos.Feature(false, null));
    }

    /** Włączenie i wyłączenie niczego nie usuwa: mapa i partie zostają na kolejne włączenie. */
    @Transactional
    public ShelfDtos.Feature set(UUID storeId, boolean enabled, UUID userId) {
        var active = features.findActive(storeId);
        if (enabled && active.isEmpty()) {
            features.save(new ShelfFeature(storeId, userId));
        } else if (!enabled) {
            active.ifPresent(feature -> feature.disable(userId));
        }
        features.flush();
        return get(storeId);
    }
}
