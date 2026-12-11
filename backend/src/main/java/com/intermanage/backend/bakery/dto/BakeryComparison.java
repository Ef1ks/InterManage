package com.intermanage.backend.bakery.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Podsumowanie całej weryfikacji, wiersz na artykuł: zakup z WZ, zakup z bonu (faktura wprowadzona do systemu sklepu,
 * bez korekt), zakup z faktury KSeF (bez korekt), zwrot dopisany na WZ i korekta od dostawcy. Korekt nic tu nie
 * odlicza: zwrot z WZ porównuje się z korektą. {@code unavailable}: faktury, których XML nie udało się teraz pobrać;
 * {@code pendingCorrections}: korekty dostawcy bez odczytanego XML (mogą dotyczyć tej faktury). {@code hasBon}: czy
 * jest przypięte przyjęcie.
 */
public record BakeryComparison(List<Row> rows, Totals totals, List<Unavailable> unavailable, long pendingCorrections,
        boolean hasBon, String sellerNip, String sellerName) {

    /**
     * Co się nie zgadza: {@code WZ} zakup z WZ inny niż bon (bez bonu: faktura), {@code RETURN} zwrot z WZ inny niż
     * korekta, {@code BON} bon inny niż faktura KSeF.
     */
    public enum Status {
        OK, WZ, RETURN, BON, NO_ARTICLE
    }

    /**
     * {@code key}: ITM8 albo (pozycja bez artykułu) kod z faktury. {@code correctionQuantity}: zmiana z korekt faktury
     * (ze znakiem, zwrot to minus). {@code price}: cena netto z faktury, bez niej z bonu. {@code difference} = WZ - bon
     * (bez bonu: faktura), {@code returnDifference} = zwrot z WZ + korekta, czyli ile zwrotu korekta nie objęła (minus:
     * korekta większa niż zwrot); obie też w zł w cenie {@code price}. Pozycja bez artykułu ma {@code linkCode} do
     * przypięcia i jednostkę z faktury.
     */
    public record Row(String key, String itm8, String ean, String name, BigDecimal wzQuantity,
            BigDecimal returnQuantity, BigDecimal bonQuantity, BigDecimal bonValue, BigDecimal invoiceQuantity,
            BigDecimal invoiceValue, BigDecimal correctionQuantity, BigDecimal price, BigDecimal difference,
            BigDecimal differenceValue, BigDecimal returnDifference, BigDecimal returnDifferenceValue, Status status,
            String linkCode, String invoiceUnit) {
    }

    /** Wartości netto; {@code wzValue} i {@code returnValue} w cenach z wierszy. */
    public record Totals(BigDecimal wzValue, BigDecimal returnValue, BigDecimal bonValue, BigDecimal invoiceValue,
            BigDecimal correctionValue, BigDecimal differenceValue, BigDecimal returnDifferenceValue,
            int differences) {
    }

    public record Unavailable(String invoiceNumber, String reason) {
    }
}
