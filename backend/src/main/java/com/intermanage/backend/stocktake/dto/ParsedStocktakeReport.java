package com.intermanage.backend.stocktake.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Odczytany raport. {@code wholeStore}: wydruk obejmuje cały sklep, więc artykuł, którego w raporcie nie ma, nie ma już
 * różnicy. Wydruk działu tego nie mówi. {@code regions}: rejony z tabeli wyceny, puste, gdy jej nie odczytano.
 */
public record ParsedStocktakeReport(
        String storeNumber,
        LocalDateTime generatedAt,
        String stocktakeName,
        String stocktakeNumber,
        LocalDate stocktakeDate,
        String selection,
        boolean wholeStore,
        List<String> regions,
        int pageCount,
        BigDecimal differenceValue,
        List<StocktakeReportRow> rows) {
}
