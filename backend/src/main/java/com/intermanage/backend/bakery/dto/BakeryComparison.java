package com.intermanage.backend.bakery.dto;

import java.math.BigDecimal;
import java.util.List;


/**
 * Podsumowanie całej weryfikacji, wiersz na artykuł: zakup z WZ, zakup z bonu (faktura wprowadzona do systemu sklepu,
 * bez korekt), zakup z faktury KSeF (bez korekt), zwrot dopisany na WZ i korekta od dostawcy. Korekt nic tu nie
 * odlicza: zwrot z WZ porównuje się z korektą. {@code unavailable}: faktury, których XML nie udało się teraz pobrać;
 * {@code pendingCorrections}: korekty dostawcy bez odczytanego XML (mogą dotyczyć tej faktury). {@code hasBon}: czy
 * jest przypięte przyjęcie. Rozliczanie zwrotów jest ustawione przy dostawcy dla każdego dnia: {@code settledReturns}
 * = któryś zwrot odlicza faktura albo WZ (odlicza się go od zakupu z WZ), {@code correctionReturns} = któryś WZ czeka
 * na korektę (zwrot porównuje się z korektą).
 */
public record BakeryComparison(List<Row> rows, Totals totals, List<Unavailable> unavailable, long pendingCorrections,
        boolean hasBon, String sellerNip, String sellerName, boolean settledReturns, boolean correctionReturns) {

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
     * przypięcia i jednostkę z faktury. {@code settledReturn} = zwrot odliczony na tej fakturze (z jej WZ rozliczanych
     * bieżąco i {@code previousReturn} z poprzedniej faktury), {@code nextReturn} = zwrot z tych WZ, który odliczy
     * następna faktura (wszystkie trzy puste, gdy nic nie jest odliczane), {@code wzPurchase} = WZ −
     * {@code settledReturn}. {@code correctionReturn}: zwrot z WZ rozliczanych korektą (pusty, gdy takich WZ nie ma),
     * tylko on wchodzi do {@code returnDifference}.
     */
    public record Row(String key, String itm8, String ean, String name, BigDecimal wzQuantity,
            BigDecimal returnQuantity, BigDecimal correctionReturn, BigDecimal settledReturn, BigDecimal previousReturn, BigDecimal nextReturn,
            BigDecimal wzPurchase, BigDecimal bonQuantity, BigDecimal bonValue, BigDecimal invoiceQuantity,
            BigDecimal invoiceValue, BigDecimal correctionQuantity, BigDecimal price, BigDecimal difference,
            BigDecimal differenceValue, BigDecimal returnDifference, BigDecimal returnDifferenceValue, Status status,
            String linkCode, String invoiceUnit) {
    }

    /**
     * Wartości netto; {@code wzValue} (zakup z WZ porównywany z bonem, po odliczonych zwrotach) i zwroty w cenach
     * z wierszy. {@code returnValue}: zwrot z WZ rozliczanych korektą, {@code settledReturnValue}: zwrot odliczony
     * na tej fakturze (w tym {@code previousReturnValue} z poprzedniej).
     */
    public record Totals(BigDecimal wzValue, BigDecimal returnValue, BigDecimal settledReturnValue,
            BigDecimal previousReturnValue,
            BigDecimal nextReturnValue, BigDecimal bonValue, BigDecimal invoiceValue,
            BigDecimal correctionValue, BigDecimal differenceValue, BigDecimal returnDifferenceValue,
            int differences) {
    }

    public record Unavailable(String invoiceNumber, String reason) {
    }
}
