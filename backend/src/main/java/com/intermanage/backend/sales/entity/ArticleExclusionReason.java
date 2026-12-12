package com.intermanage.backend.sales.entity;

/** Dlaczego artykuł zniknął z raportu. Nazwa stałej trafia do bazy. */
public enum ArticleExclusionReason {
    /** Ujemne stany: stan poprawiony. */
    DONE(ArticleExclusionReport.NEGATIVE_STOCK),
    /** Ujemne stany: tego stanu nie poprawiamy (np. towar ważony, produkcja). */
    NOT_FIXED(ArticleExclusionReport.NEGATIVE_STOCK),
    /** Raport zerówek: artykuł zablokowany, nie ma do niego trafiać. */
    BLOCKED(ArticleExclusionReport.ZERO_STOCK);

    private final ArticleExclusionReport report;

    ArticleExclusionReason(ArticleExclusionReport report) {
        this.report = report;
    }

    public boolean appliesTo(ArticleExclusionReport report) {
        return this.report == report;
    }
}
