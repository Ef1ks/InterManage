package com.intermanage.backend.assistant.dto;

/**
 * Raport aplikacji do otwarcia przy odpowiedzi: {@code path} = adres w aplikacji z filtrami, {@code details} = filtry
 * słowami (dział, okres). {@code request}: filtry, z których telefon liczy ten sam raport; puste w starszych rozmowach.
 */
public record AssistantReport(String path, String title, String details, AssistantReportRequest request) {
}
