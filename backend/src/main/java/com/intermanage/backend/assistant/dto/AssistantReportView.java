package com.intermanage.backend.assistant.dto;

/**
 * Raport do pokazania w aplikacji mobilnej, policzony na nowo z bieżących danych. {@code rowCount}: ile wierszy ma cały
 * raport ({@code table} jest ucięta przy długich).
 */
public record AssistantReportView(String title, String details, String path, AssistantTable table, int rowCount) {
}
