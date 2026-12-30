package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** Przyjęte gratisy sklepów użytkownika obok siebie; szczegóły sklepu ma {@link GratisReportResponse}. */
public record GratisStoresResponse(YearMonth from, YearMonth to, List<StoreRow> stores, Figures total) {

    /** {@code documentsCoveredUntil}: do kiedy sięgają wgrane dokumenty sklepu (puste = brak dokumentów). */
    public record StoreRow(UUID storeId, String storeNumber, String storeName, long documentCount, Figures figures,
            LocalDate documentsCoveredUntil) {
    }

    /**
     * Gratisy za handel / ekspozycję i za pokrycie strat, straty (likwidacje w cenach sprzedaży brutto) i ile % z nich
     * pokrywają gratisy za pokrycie strat (puste bez likwidacji).
     */
    public record Figures(BigDecimal tradeValue, BigDecimal lossValue, BigDecimal liquidationValue,
            BigDecimal lossCoverPercent) {
    }
}
