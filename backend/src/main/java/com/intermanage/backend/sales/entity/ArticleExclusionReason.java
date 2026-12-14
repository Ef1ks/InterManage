package com.intermanage.backend.sales.entity;

import java.util.Set;

/** Dlaczego artykuł zniknął z raportu. Nazwa stałej trafia do bazy. */
public enum ArticleExclusionReason {
    /** Ujemne stany: stan poprawiony; Ceny na półce: cena poprawiona. */
    DONE(ArticleExclusionReport.NEGATIVE_STOCK, ArticleExclusionReport.SHELF_PRICE),
    /** Ujemne stany: tego stanu nie poprawiamy (np. towar ważony, produkcja); Ceny na półce: ta cena zostaje. */
    NOT_FIXED(ArticleExclusionReport.NEGATIVE_STOCK, ArticleExclusionReport.SHELF_PRICE),
    /** Raport zerówek: artykuł zablokowany, nie ma do niego trafiać. */
    BLOCKED(ArticleExclusionReport.ZERO_STOCK);

    private final Set<ArticleExclusionReport> reports;

    ArticleExclusionReason(ArticleExclusionReport... reports) {
        this.reports = Set.of(reports);
    }

    public boolean appliesTo(ArticleExclusionReport report) {
        return reports.contains(report);
    }
}
