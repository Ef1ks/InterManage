package com.intermanage.backend.offer.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.offer.dto.OfferSettings;
import com.intermanage.backend.offer.entity.OfferStoreSettings;
import com.intermanage.backend.offer.mapper.SupplierOfferMapper;
import com.intermanage.backend.offer.repository.OfferStoreSettingsRepository;

/** Progi zamawiacza, osobne w każdym sklepie. */
@Service
public class OfferSettingsService {

    private final OfferStoreSettingsRepository settings;
    private final SupplierOfferMapper mapper;

    public OfferSettingsService(OfferStoreSettingsRepository settings, SupplierOfferMapper mapper) {
        this.settings = settings;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public OfferSettings get(UUID storeId) {
        return settings.findById(storeId).map(mapper::toSettings).orElse(OfferSettings.DEFAULT);
    }

    @Transactional
    public OfferSettings save(UUID storeId, UUID userId, OfferSettings request) {
        OfferStoreSettings own = settings.findById(storeId).orElseGet(() -> new OfferStoreSettings(storeId));
        own.change(request.baseDiscountPercent(), request.dealPercent(), userId);
        return mapper.toSettings(settings.save(own));
    }
}
