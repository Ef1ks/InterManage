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

    /**
     * MM z raportu dokumentów bez wskazanego sklepu: wydania ({@code documents}), przyjęcia ({@code receipts}) i zamknięte
     * jako ruch wewnątrz sklepu ({@code dismissed}).
     */
    public record Unassigned(List<IssuedDocument> documents, List<IssuedDocument> receipts,
            List<IssuedDocument> dismissed) {
    }

    /**
     * Para do połączenia: przyjęcie bez wydania ({@code receiptId}) i MM drugiego sklepu ({@code noteId} albo
     * {@code documentId}). {@code number}, {@code date} i {@code positions} są z tej strony, której szukamy.
     * {@code common}: ile artykułów jest po obu stronach, {@code same}: zgadza się cały towar.
     */
    public record Pair(UUID receiptId, UUID noteId, UUID documentId, String number, LocalDate date, int positions,
            int common, boolean same) {
    }

    /**
     * {@code suggestedStoreId}: sklep tej samej firmy, który ma drugą stronę z tym samym towarem
     * ({@code suggestedNumber}). Ilości zawsze bez znaku kierunku. {@code dismissedNote}: opis ruchu wewnątrz sklepu,
     * {@code receipt}: przyjęcie, a nie wydanie.
     */
    public record IssuedDocument(UUID id, String number, LocalDate date, List<Line> lines, UUID suggestedStoreId,
            String suggestedStore, String suggestedNumber, String dismissedBy,
            String dismissedNote, boolean receipt) {
    }

    public record Line(String itm8, String ean, String name, String unit, BigDecimal quantity) {
    }
}
