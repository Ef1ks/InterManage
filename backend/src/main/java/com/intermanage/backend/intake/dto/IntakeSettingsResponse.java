package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Ustawienia automatu przyjęć w sklepie i dostawcy z ustawieniami albo z dostawami wprowadzonymi przez serwer.
 * {@code entered} i {@code withoutEdits}: trafność automatu (dostawy przyjęte bez poprawek w podglądzie).
 */
public record IntakeSettingsResponse(int slaHours, BigDecimal priceDropPercent, BigDecimal freshMarginAlert,
        List<SupplierSetting> suppliers, List<Person> assignees) {

    public record SupplierSetting(UUID supplierId, String supplierCode, String supplierName, boolean fresh,
            UUID assigneeId, String assigneeName, BigDecimal marginAlert, boolean autoEntry, long entered,
            long withoutEdits) {
    }

    public record Person(UUID id, String name) {
    }
}
