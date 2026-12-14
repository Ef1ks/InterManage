package com.intermanage.backend.assistant.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Stan asystenta w sklepie: czy model jest skonfigurowany, do którego dnia jest sprzedaż i rozmowy osoby (od ostatnio
 * używanej).
 */
public record AssistantStatus(boolean configured, LocalDate lastSaleDate,
        List<AssistantConversationSummary> conversations) {
}
