package com.intermanage.backend.basedelivery.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Wgrany dokument dostawy z bazy na liście do otwarcia. */
public record BaseDeliverySummary(
        UUID id,
        String number,
        LocalDate deliveryDate,
        String fileName,
        int lineCount,
        Instant uploadedAt,
        String uploadedBy,
        /** Pobrany w tle z portalu. */
        boolean autoFetched,
        /** Pierwsze wczytanie do tabeli; pobrany w tle bez niego czeka na pracownika. */
        Instant openedAt,
        Instant completedAt,
        /** Kto oznaczył jako zakończony ({@code null} przy {@code completedAt} = makro zamknęło zamówienia). */
        String completedBy) {
}
