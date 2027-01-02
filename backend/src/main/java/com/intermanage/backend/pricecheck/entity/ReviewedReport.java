package com.intermanage.backend.pricecheck.entity;

import static com.intermanage.backend.auth.entity.PermissionCategory.*;

import com.intermanage.backend.auth.entity.PermissionCategory;

/** Raport, którego dotyczy status wyjaśniania przyjęcia albo lista pomijanych dostawców. Nazwa stałej trafia do bazy. */
public enum ReviewedReport {
    /** Zakup bazowy poza bazą. */
    BASE_PURCHASE(REPORT_BASE_PURCHASES),
    /** Przepłacone artykuły. */
    OVERPAYMENT(REPORT_OVERPAYMENTS),
    /** Za niskie marże. */
    LOW_MARGIN(REPORT_RECEIPTS),
    /** Artykuły z za niską marżą (tylko własna lista pomijanych dostawców, bez wyjaśniania). */
    ARTICLE_MARGIN(REPORT_LOW_MARGINS),
    /** Ceny na półce (tylko własne listy pomijanych nomenklatur i dostawców). */
    SHELF_PRICE(REPORT_SHELF_PRICES);

    private final PermissionCategory module;

    ReviewedReport(PermissionCategory module) {
        this.module = module;
    }

    /** Moduł, którego uprawnienie chroni ten raport. */
    public PermissionCategory module() {
        return module;
    }
}
