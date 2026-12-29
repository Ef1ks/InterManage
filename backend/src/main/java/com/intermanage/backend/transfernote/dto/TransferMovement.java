package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.transfernote.entity.TransferDispute;

/**
 * MM między dwoma sklepami z tym, co wydano i co przyjęto. Wskazuje ją jedno z: {@code noteId} (MM z aplikacji),
 * {@code documentId} (MM z raportu dokumentów), {@code receiptId} (przyjęcie, do którego nie ma wydania).
 * {@code transferId}: wpis w Dokumentach sklepu przyjmującego. {@code openReceiptId}: przyjęcie przeliczone, w kolejce,
 * na komputerze albo takie, które stanęło. {@code correctionId}: poprawka sklepu wydającego, która nie jest jeszcze w
 * Mercalys. {@code since}: od kiedy MM jest w tym stanie. {@code outside}: przyjęta w Mercalys bez przeliczenia w
 * aplikacji. {@code legacy}: czeka, ale jest sprzed kontroli ilości, więc nie trzeba jej liczyć.
 * {@code corrections}: tylko w szczegółach jednej MM, na listach puste.
 */
public record TransferMovement(UUID noteId, UUID documentId, UUID receiptId, UUID transferId, String number,
        LocalDate date, UUID fromStoreId, String fromStore, UUID toStoreId, String toStore, Status status, Instant since,
        Issue issue, Count count, Dispute dispute, List<Receipt> receipts, List<Correction> corrections,
        UUID openReceiptId, UUID correctionId, boolean outside, boolean legacy, Explanation explanation,
        List<Line> lines) {

    public enum Status {
        /** Magazynier jeszcze nie przeliczył towaru. */
        WAITING,
        /** Sklep wydający wycofał całą MM, zanim ktoś ją przeliczył. */
        WITHDRAWN,
        /** Przeliczona przez magazyniera, czeka na „Przyjmij MM” na komputerze. */
        COUNTED,
        /** Przyjęcie jest w kolejce, na komputerze sklepu albo stanęło. */
        UNDERWAY,
        /** Któryś sklep nie zgadza się z różnicą: towar trzeba przeliczyć jeszcze raz. */
        RECOUNT,
        /** Zakończona: przyjęte dokładnie to, co wydano. */
        RECEIVED,
        /** Zakończona z różnicą, którą ma wprowadzić sklep wydający. */
        DIFFERENCE,
        /** Przyjęcie bez MM drugiego sklepu (tylko sprzed kontroli ilości). */
        UNISSUED
    }

    public enum LineStatus {
        WAITING, RECEIVED, PARTIAL, MISSING, EXCESS, UNISSUED
    }

    /** Wydanie z aplikacji: stan makra (WAITING, RUNNING, DONE, FAILED), powód, kto zrobił i czy weszło bez makra. */
    public record Issue(String status, String failure, String by, boolean manual) {
    }

    /** Kto i kiedy policzył towar w przyjęciu, które czeka albo jest w toku. */
    public record Count(UUID receiptId, UUID byId, String by, Instant at) {
    }

    /** Ostatni spór o ilość; {@code outcome} puste = czeka na przeliczenie. */
    public record Dispute(UUID id, UUID storeId, String description, String by, Instant at,
            TransferDispute.Outcome outcome, String resolvedBy, Instant resolvedAt) {
    }

    /**
     * Skończone przyjęcie: numer z Mercalys (do czasu raportu tymczasowy) i dzień; z Dokumentów nie ma {@code id}.
     * {@code manual}: potwierdzone bez makra, {@code note}: opis zamiast dokumentu.
     */
    public record Receipt(UUID id, String number, LocalDate date, String by, String countedBy, boolean manual,
            String note) {
    }

    /**
     * Poprawka sklepu wydającego po różnicy ({@code quantity}: minus wraca na jego stan, plus dodatkowo schodzi).
     * {@code entered}: jest już w Mercalys.
     */
    public record Correction(UUID id, String number, String by, Instant at, boolean entered,
            List<CorrectionLine> lines) {
    }

    public record CorrectionLine(String name, String unit, BigDecimal quantity) {
    }

    /** „Wyjaśnione” z opisem. */
    public record Explanation(UUID id, String description, String by, Instant at) {
    }

    /**
     * {@code received - issued = difference}. ITM8, EAN i nazwa są ze sklepu wydającego, a bez wydania z przyjęcia.
     * {@code counted}: ilość z przyjęcia, które jest w toku (czeka na komputer albo na makro). Ilości puste = ukryte
     * przed sklepem, który ma ten towar dopiero policzyć.
     */
    public record Line(String key, String itm8, String ean, String name, String brand, String unit, BigDecimal issued,
            BigDecimal counted, BigDecimal received, BigDecimal difference, LineStatus status) {
    }

    /** Coś się nie zgadza i nikt tego nie wyjaśnił. */
    public boolean unresolved() {
        return explanation == null && (status == Status.DIFFERENCE || status == Status.UNISSUED);
    }

    /**
     * Sklep, który ma dopiero policzyć towar, nie widzi, ile wydano. {@code office}: osoba, która przyjmuje MM na
     * komputerze; przy ponownym liczeniu i w zaległej MM ilości są ukryte tylko przed magazynierem.
     */
    public boolean hiddenFrom(UUID storeId, boolean office) {
        return storeId.equals(toStoreId) && (status == Status.WAITING && !(legacy && office)
                || status == Status.RECOUNT && !office);
    }

    public TransferMovement withoutLines() {
        return new TransferMovement(noteId, documentId, receiptId, transferId, number, date, fromStoreId, fromStore,
                toStoreId, toStore, status, since, issue, count, dispute, receipts, corrections, openReceiptId,
                correctionId, outside, legacy, explanation, List.of());
    }

    public TransferMovement withCorrections(List<Correction> found) {
        return new TransferMovement(noteId, documentId, receiptId, transferId, number, date, fromStoreId, fromStore,
                toStoreId, toStore, status, since, issue, count, dispute, receipts, found, openReceiptId, correctionId,
                outside, legacy, explanation, lines);
    }

    public TransferMovement seenBy(UUID storeId, boolean office) {
        return !hiddenFrom(storeId, office) ? this : new TransferMovement(noteId, documentId, receiptId, transferId, number,
                date, fromStoreId, fromStore, toStoreId, toStore, status, since, null, count, dispute, receipts,
                List.of(), openReceiptId, correctionId, outside, legacy, explanation, lines.stream()
                        .map(line -> new Line(line.key(), line.itm8(), line.ean(), line.name(), line.brand(),
                                line.unit(), null, null, null, null, line.status())).toList());
    }
}
