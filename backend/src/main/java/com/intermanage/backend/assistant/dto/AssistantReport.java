package com.intermanage.backend.assistant.dto;

/**
 * Raport aplikacji do otwarcia przy odpowiedzi: {@code path} = adres w aplikacji z filtrami, {@code details} = filtry
 * słowami (dział, okres).
 */
public record AssistantReport(String path, String title, String details) {
}
