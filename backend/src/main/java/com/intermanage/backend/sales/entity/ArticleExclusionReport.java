package com.intermanage.backend.sales.entity;

/** Raport z własną listą zdjętych artykułów. Nazwa stałej trafia do bazy. */
public enum ArticleExclusionReport {
    /** Ujemne stany. */
    NEGATIVE_STOCK,
    /** Raport zerówek. */
    ZERO_STOCK,
    /** Ceny na półce. */
    SHELF_PRICE
}
