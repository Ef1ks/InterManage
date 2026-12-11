package com.intermanage.backend.basedelivery.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.basedelivery.component.BaseDifferences;

/**
 * „Wprowadź całą dostawę”: etap (COLLECT, APPLY, RECEIVE, CLOSE, DONE), stan (RUNNING, STOPPED, FAILED, DONE), makro
 * etapu ({@code jobId}), opis, różnice przy zatrzymaniu i co zrobiono przy starcie z mięsem (ceny z BL plikiem albo
 * makrem przy promocji) i warzywami (pozycje w Kontroli cen zakupów świeżych).
 */
public record BaseDeliveryRunResponse(UUID id, String stage, String status, UUID jobId, String message,
        List<BaseDifferences.Difference> differences, int meatPrices, int meatPromo, int vegetables, String startedBy,
        Instant startedAt, Instant updatedAt, Instant finishedAt) {
}
