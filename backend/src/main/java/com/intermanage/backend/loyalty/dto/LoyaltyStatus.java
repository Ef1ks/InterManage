package com.intermanage.backend.loyalty.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Wierność sklepu liczona u nas, na bieżąco: dla każdego rejonu i departamentu z układu raportu portalu obrót z bazą,
 * obrót z dostawcami DDD w dwóch wersjach, obrót wg FIFO i wskaźnik = (baza + DDD) / FIFO.
 * <ul>
 * <li>{@code dddPurchase} / {@code index}: DDD po nomenklaturze linii dokumentu,</li>
 * <li>{@code dddByCategory} / {@code indexByCategory}: DDD po kategoriach pliku obrotów, jak liczy portal (kolumna
 * dostawcy → wiersz wierności); bez rozstrzygnięcia ({@code questions}, {@code categories} z
 * {@code needsSetting}) ta część zakupu się nie liczy.</li>
 * </ul>
 * {@code dddSuppliers}: ile NIP-ów DDD znamy (0 = brak szablonu obrotów), {@code dddMonth}: miesiąc najnowszego
 * szablonu. {@code officialTo}: raport wierności z portalu za ten sam okres ({@code Line.officialIndex}).
 */
public record LoyaltyStatus(String storeNumber, LocalDate from, LocalDate to, LocalDate lastSaleDate,
        LocalDate documentsCoveredUntil, LocalDateTime salesReportGeneratedAt,
        LocalDateTime documentsReportGeneratedAt, int dddSuppliers, boolean dddFromOtherStores, LocalDate dddMonth,
        LocalDate officialTo, List<Line> lines, List<Category> categories, List<Question> questions,
        BigDecimal uncategorized, List<Target> targets) {

    public enum Kind {
        REGION,
        DEPARTMENT,
        TOTAL
    }

    /** Wskaźniki jako ułamek (0,83 = 83%); puste, gdy nie ma sprzedaży. */
    public record Line(Kind kind, String code, String name, String department, BigDecimal basePurchase,
            BigDecimal dddPurchase, BigDecimal dddByCategory, BigDecimal fifoSales, BigDecimal index,
            BigDecimal indexByCategory, BigDecimal officialIndex) {
    }

    /**
     * Kategoria pliku obrotów z zakupem od DDD w okresie: wiersz wierności, do którego idzie ({@code regionCode},
     * puste = nie liczy się), czy wybrał go sklep ({@code chosen}) i czy trzeba go wybrać ({@code needsSetting}:
     * kody kategorii obejmują kilka wierszy wierności albo żaden).
     */
    public record Category(UUID id, String name, BigDecimal amount, String regionCode, boolean chosen,
            boolean needsSetting, List<String> suggestions) {
    }

    /**
     * Zakup dostawcy DDD w kodzie nomenklatury, który pasuje do kilku kategorii, bez zapamiętanej odpowiedzi
     * (ta sama odpowiedź co w „Uzupełnij plik obrotów”, wspólna dla sklepów).
     */
    public record Question(String nip, String supplierName, String code, BigDecimal amount,
            List<Option> categories) {
    }

    public record Option(UUID id, String name) {
    }

    /** Wiersz wierności do wyboru dla kategorii. */
    public record Target(String code, String name) {
    }
}
