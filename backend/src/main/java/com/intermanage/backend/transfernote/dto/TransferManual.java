package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** MM, które są w Mercalys, a nie wprowadziło ich makro z aplikacji. */
public final class TransferManual {

    private TransferManual() {
    }

    /**
     * Dokument przyjęcia, którym MM drugiego sklepu mogła już wejść do Mercalys. {@code common}: ile artykułów z tej MM
     * jest na dokumencie, {@code same}: zgadzają się wszystkie artykuły i ilości.
     */
    public record ReceiptDocument(UUID id, String number, LocalDate date, int positions, int common, boolean same) {
    }

    /** Wydania z raportu dokumentów bez wskazanego sklepu i odrzucone jako „nie dla sklepu”. */
    public record Unassigned(List<IssuedDocument> documents, List<IssuedDocument> dismissed) {
    }

    /**
     * {@code suggestedStoreId}: sklep tej samej firmy, który ma przyjęcie z tym samym towarem
     * ({@code suggestedNumber}).
     */
    public record IssuedDocument(UUID id, String number, LocalDate date, List<Line> lines, UUID suggestedStoreId,
            String suggestedStore, String suggestedNumber, String dismissedBy) {
    }

    public record Line(String itm8, String ean, String name, String unit, BigDecimal quantity) {
    }
}
