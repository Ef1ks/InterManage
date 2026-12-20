package com.intermanage.backend.pricecheck.entity;

/**
 * Jak pewna jest okazja cenowa: przy podwyżce, że sprzedaż nie spadnie, przy zakupie, że taniej da się kupić. Nazwa
 * stałej trafia do bazy ({@code price_opportunity_notes.confidence}).
 */
public enum PriceOpportunityConfidence {
    HIGH, MEDIUM, LOW
}
