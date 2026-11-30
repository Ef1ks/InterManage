package com.intermanage.backend.butcher.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Karta na liście: liczba wyrobów, ilość gotowego razem i ile pozycji rozchodu nie ma partii. */
public record ButcherCardSummary(UUID id, LocalDate productionDate, int lineCount, BigDecimal productQuantity,
        int missingBatches, String createdBy, Instant createdAt) {
}
