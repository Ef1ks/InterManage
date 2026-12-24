package com.intermanage.backend.assistant.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Raport i filtry od modelu; niepotrzebne w danym raporcie są pomijane. Zapisane przy odpowiedzi, żeby telefon mógł
 * policzyć ten sam raport. {@code view}: zakładka albo rodzaj pozycji, {@code compare}: z czym porównać,
 * {@code store}: numer drugiego sklepu, {@code query}: słowa z nazwy.
 */
public record AssistantReportRequest(AssistantReportKind kind, LocalDate from, LocalDate to,
        List<String> nomenclatures, String measure, Integer limit, String breakdown, String protocol, String supplier,
        String anomaly, String view, String compare, String store, String query) {

    public AssistantReportRequest {
        nomenclatures = nomenclatures == null ? List.of() : List.copyOf(nomenclatures);
    }

    public AssistantReportRequest period(LocalDate newFrom, LocalDate newTo) {
        return new AssistantReportRequest(kind, newFrom, newTo, nomenclatures, measure, limit, breakdown, protocol,
                supplier, anomaly, view, compare, store, query);
    }

    /** Parametr tekstowy bez pustych wartości: {@code ""} zamiast {@code null}, do {@code switch}. */
    public static String text(String value) {
        return value == null ? "" : value.strip();
    }
}
