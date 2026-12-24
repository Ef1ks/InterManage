package com.intermanage.backend.assistant.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Stan asystenta w sklepie: czy model jest skonfigurowany, do którego dnia jest sprzedaż, rozmowy osoby (od ostatnio
 * używanej) i szybkie polecenia, które ta osoba może zlecić (działają też bez modelu).
 */
public record AssistantStatus(boolean configured, LocalDate lastSaleDate,
        List<AssistantConversationSummary> conversations, List<AssistantQuickCommand> quickCommands) {
}
