package com.intermanage.backend.market.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.intermanage.backend.market.entity.MarketReport;

/**
 * Raporty z Marketu w sklepie: logowanie (bez hasła), czy automat jest włączony albo wstrzymany do jutra po błędach,
 * minuta godziny, w której idzie sprzedaż godzinowa, i stan każdego raportu.
 */
public record MarketStatus(boolean configured, String login, Instant updatedAt, String updatedBy, boolean enabled,
        boolean pausedToday, int minute, String minPlayerVersion, String minAgentVersion, List<ReportStatus> reports) {

    /** {@code firstDay} i {@code lastDay}: pobrane dni, {@code waiting}: ile dni czeka na pobranie. */
    public record ReportStatus(MarketReport report, LocalDate firstDay, LocalDate lastDay, Instant lastImportedAt,
            long waiting, List<FailedDay> failed) {
    }

    /** Dzień po wszystkich próbach: wróci dopiero po ponownym zleceniu. */
    public record FailedDay(LocalDate day, String error) {
    }
}
