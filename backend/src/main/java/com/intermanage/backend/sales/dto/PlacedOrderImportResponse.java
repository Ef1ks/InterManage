package com.intermanage.backend.sales.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

public record PlacedOrderImportResponse(
        UUID id,
        String fileName,
        LocalDateTime reportGeneratedAt,
        LocalDate periodFrom,
        LocalDate periodTo,
        int lineCount,
        String importedBy,
        Instant importedAt) {
}
