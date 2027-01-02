package com.intermanage.backend.assistant.dto;

import static com.intermanage.backend.auth.entity.PermissionCategory.*;

import com.intermanage.backend.auth.entity.PermissionCategory;

/**
 * Raporty, które otwiera asystent; małymi literami są wartościami parametru narzędzia. Nazwa zapisuje się w wiadomości,
 * więc istniejących nie zmieniamy.
 */
public enum AssistantReportKind {
    TOP_SALES(REPORT_TOP_SALES),
    PERIOD_SALES(REPORT_PERIOD_SALES),
    ZERO_STOCK(REPORT_ZERO_STOCK),
    NEGATIVE_STOCK(REPORT_NEGATIVE_STOCK),
    SLOW_MOVING(REPORT_SLOW_MOVING),
    DELIVERY_CHECK(REPORT_RECEIPTS),
    PROTOCOLS(REPORT_PROTOCOLS),
    SUPPLIER_TURNOVER(REPORT_SUPPLIER_TURNOVER),
    PRICE_OPPORTUNITIES(REPORT_PRICE_OPPORTUNITIES),
    DEPARTMENT_GROWTH(REPORT_DEPARTMENT_GROWTH),
    /** Podsumowanie sprzedaży i strat po rejonach. */
    PERIOD_SUMMARY(REPORT_PERIOD_SUMMARY),
    DAILY_SALES(REPORT_DAILY_SALES),
    SALES_COMPARISON(REPORT_COMPARISON),
    DELI_COSTS(REPORT_DELI_COSTS),
    /** Raport lady (mięso, garmaż, drób). */
    COUNTER(REPORT_COUNTER),
    GRATIS(REPORT_GRATIS),
    LOYALTY(REPORT_LOYALTY),
    /** Braki towaru: dobrze się sprzedawał i przestał. */
    STOCK_GAPS(REPORT_STOCK_GAPS),
    MISSING_ASSORTMENT(REPORT_MISSING_ASSORTMENT),
    ARTICLE_LIST(REPORT_ARTICLE_LIST),
    CURRENT_PROMOTIONS(REPORT_CURRENT_PROMOTIONS),
    /** Skuteczność zakończonych promocji. */
    PROMOTION_RESULTS(REPORT_PROMOTIONS),
    ARTICLE_MARGINS(REPORT_LOW_MARGINS),
    SHELF_PRICES(REPORT_SHELF_PRICES),
    /** Artykuły z cadencier kupione poza bazą. */
    PURCHASES_OUTSIDE_BASE(REPORT_BASE_PURCHASES),
    OVERPAYMENTS(REPORT_OVERPAYMENTS),
    /** Ceny zakupu tego samego towaru w sklepach. */
    PURCHASE_PRICES(REPORT_STORE_ARTICLES);

    private final PermissionCategory module;

    AssistantReportKind(PermissionCategory module) {
        this.module = module;
    }

    /** Moduł, którego uprawnienie chroni ten raport. */
    public PermissionCategory module() {
        return module;
    }
}
