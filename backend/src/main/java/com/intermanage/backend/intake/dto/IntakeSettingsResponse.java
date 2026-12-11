package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Ustawienia automatu przyjęć w sklepie i dostawcy z ustawieniami albo z dostawami wprowadzonymi przez serwer.
 * {@code entered} i {@code withoutEdits}: trafność automatu (dostawy przyjęte bez poprawek w podglądzie).
 */
public record IntakeSettingsResponse(int slaHours, BigDecimal priceDropPercent, List<SupplierSetting> suppliers) {

    public record SupplierSetting(UUID supplierId, String supplierCode, String supplierName, boolean autoEntry,
            long entered, long withoutEdits) {
    }
}
