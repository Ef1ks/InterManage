package com.intermanage.backend.sales.entity;

import static com.intermanage.backend.auth.entity.PermissionCategory.*;

import com.intermanage.backend.auth.entity.PermissionCategory;

/** Raport z własną listą zdjętych artykułów. Nazwa stałej trafia do bazy. */
public enum ArticleExclusionReport {
    /** Ujemne stany. */
    NEGATIVE_STOCK(REPORT_NEGATIVE_STOCK),
    /** Raport zerówek. */
    ZERO_STOCK(REPORT_ZERO_STOCK),
    /** Ceny na półce. */
    SHELF_PRICE(REPORT_SHELF_PRICES);

    private final PermissionCategory module;

    ArticleExclusionReport(PermissionCategory module) {
        this.module = module;
    }

    /** Moduł, którego uprawnienie chroni ten raport. */
    public PermissionCategory module() {
        return module;
    }
}
