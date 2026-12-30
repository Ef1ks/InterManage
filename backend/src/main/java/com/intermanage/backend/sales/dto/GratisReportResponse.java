package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.document.entity.GratisKind;

/**
 * Raport przyjętych gratisów: kafelek na każdy miesiąc okresu i, przy kilku miesiącach, kafelek podsumowania
 * ({@code summary}, ten sam układ). W kafelku tylko rejony z gratisem; {@code total.saleValueGross} to sprzedaż brutto
 * całego sklepu, nie tylko tych rejonów.
 */
public record GratisReportResponse(
        String storeNumber,
        String storeName,
        YearMonth from,
        YearMonth to,
        LocalDate lastSaleDate,
        LocalDate documentsCoveredUntil,
        List<Tile> months,
        Tile summary) {

    /** Miesiąc albo podsumowanie okresu; {@code documentCount} to liczba dokumentów-gratisów. */
    public record Tile(YearMonth from, YearMonth to, String label, long documentCount, List<Region> regions,
            Figures total) {
    }

    /** Pusty {@code code} = linie bez nomenklatury; {@code suppliers} od największej wartości gratisów. */
    public record Region(String code, String name, Figures figures, List<SupplierGratis> suppliers) {
    }

    /** Gratisy jednego dostawcy w rejonie; {@code code} pusty u dostawcy dodanego ręcznie. */
    public record SupplierGratis(UUID supplierId, String code, String name, BigDecimal tradeValue,
            BigDecimal lossValue, BigDecimal gratisValue, List<Gratis> documents) {
    }

    /** Dokument-gratis; wartość to tylko jego linie z tego rejonu. */
    public record Gratis(UUID documentId, String documentType, String documentNumber, LocalDate documentDate,
            GratisKind kind, BigDecimal saleValueGross) {
    }

    /**
     * Gratisy za handel / ekspozycję i za pokrycie strat (sprzedaż brutto linii), sprzedaż brutto i udział gratisów
     * w sprzedaży w % (pusty bez sprzedaży). {@code liquidationValue}: straty, czyli likwidacje wg daty dokumentu
     * w cenach sprzedaży brutto (jak gratis), a {@code lossCoverPercent} to ile % z nich pokrywają gratisy za
     * pokrycie strat (pusty bez likwidacji).
     */
    public record Figures(BigDecimal tradeValue, BigDecimal lossValue, BigDecimal gratisValue,
            BigDecimal saleValueGross, BigDecimal gratisPercent, BigDecimal liquidationValue,
            BigDecimal lossCoverPercent) {
    }
}
