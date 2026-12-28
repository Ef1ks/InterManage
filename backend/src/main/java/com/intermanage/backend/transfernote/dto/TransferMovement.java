package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * MM między dwoma sklepami z tym, co wydano i co przyjęto. Wskazuje ją jedno z: {@code noteId} (MM z aplikacji),
 * {@code documentId} (MM z raportu dokumentów), {@code receiptId} (przyjęcie, do którego nie ma wydania).
 * {@code transferId}: wpis „Do wprowadzenia” w Dokumentach sklepu przyjmującego. {@code openReceiptId}: przyjęcie, które
 * jest w kolejce, na komputerze albo stanęło.
 */
public record TransferMovement(UUID noteId, UUID documentId, UUID receiptId, UUID transferId, String number,
        LocalDate date, UUID fromStoreId, String fromStore, UUID toStoreId, String toStore, Status status,
        List<Receipt> receipts, UUID openReceiptId, Explanation explanation, List<Line> lines) {

    public enum Status {
        /** Nikt jeszcze nie przyjął. */
        WAITING,
        /** Przyjęcie jest w kolejce, na komputerze sklepu albo stanęło. */
        UNDERWAY,
        /** Przyjęte dokładnie to, co wydano. */
        RECEIVED,
        /** Przyjęte inaczej, niż wydano. */
        DIFFERENCE,
        /** Przyjęcie bez MM drugiego sklepu. */
        UNISSUED
    }

    public enum LineStatus {
        WAITING, RECEIVED, PARTIAL, MISSING, EXCESS, UNISSUED
    }

    /** Skończone przyjęcie: numer z Mercalys (do czasu raportu tymczasowy) i dzień; ręczne nie ma {@code id}. */
    public record Receipt(UUID id, String number, LocalDate date, String by) {
    }

    /** „Wyjaśnione” z opisem. */
    public record Explanation(UUID id, String description, String by, Instant at) {
    }

    /** {@code received - issued = difference}. ITM8, EAN i nazwa są ze sklepu wydającego, a bez wydania z przyjęcia. */
    public record Line(String itm8, String ean, String name, String unit, BigDecimal issued, BigDecimal received,
            BigDecimal difference, LineStatus status) {
    }

    /** Coś się nie zgadza i nikt tego nie wyjaśnił. */
    public boolean unresolved() {
        return explanation == null && (status == Status.DIFFERENCE || status == Status.UNISSUED);
    }
}
