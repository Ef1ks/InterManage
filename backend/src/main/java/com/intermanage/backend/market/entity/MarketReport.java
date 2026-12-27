package com.intermanage.backend.market.entity;

/** Raport programu kasowego Market (nazwa trafia do bazy). */
public enum MarketReport {
    /** Sprzedaż i klienci w podziale na godziny. */
    HOURLY_SALES("521", "pdf"),
    /** Zmiany cen na kasie: ręczne i z promocji. */
    PRICE_CHANGES("517", "csv");

    private final String number;
    private final String extension;

    MarketReport(String number, String extension) {
        this.number = number;
        this.extension = extension;
    }

    /** Numer pozycji w menu Marketu. */
    public String number() {
        return number;
    }

    public String extension() {
        return extension;
    }
}
