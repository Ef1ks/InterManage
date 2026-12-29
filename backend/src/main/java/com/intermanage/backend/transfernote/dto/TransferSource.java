package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * MM, którą można wycofać albo poprawić: zrobiona w aplikacji ({@code noteId}) albo dokument z raportu
 * ({@code documentId}). {@code lines} tylko w szczegółach: ilości wydane po wcześniejszych poprawkach.
 */
public record TransferSource(UUID noteId, UUID documentId, String number, LocalDate date, String targetName,
        int lineCount, List<Line> lines) {

    public record Line(String itm8, String ean, String name, String brand, String unit, BigDecimal quantity) {
    }
}
