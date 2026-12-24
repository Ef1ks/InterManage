package com.intermanage.backend.assistant.dto;

/**
 * Raporty, które otwiera asystent; małymi literami są wartościami parametru narzędzia. Nazwa zapisuje się w wiadomości,
 * więc istniejących nie zmieniamy.
 */
public enum AssistantReportKind {
    TOP_SALES, PERIOD_SALES, ZERO_STOCK, NEGATIVE_STOCK, SLOW_MOVING, DELIVERY_CHECK, PROTOCOLS, SUPPLIER_TURNOVER,
    PRICE_OPPORTUNITIES, DEPARTMENT_GROWTH,
    /** Podsumowanie sprzedaży i strat po rejonach. */
    PERIOD_SUMMARY,
    DAILY_SALES, SALES_COMPARISON, DELI_COSTS,
    /** Raport lady (mięso, garmaż, drób). */
    COUNTER,
    GRATIS, LOYALTY,
    /** Braki towaru: dobrze się sprzedawał i przestał. */
    STOCK_GAPS,
    MISSING_ASSORTMENT, ARTICLE_LIST,
    CURRENT_PROMOTIONS,
    /** Skuteczność zakończonych promocji. */
    PROMOTION_RESULTS,
    ARTICLE_MARGINS, SHELF_PRICES,
    /** Artykuły z cadencier kupione poza bazą. */
    PURCHASES_OUTSIDE_BASE,
    OVERPAYMENTS,
    /** Ceny zakupu tego samego towaru w sklepach. */
    PURCHASE_PRICES
}
