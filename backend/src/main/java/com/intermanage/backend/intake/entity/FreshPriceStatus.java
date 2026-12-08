package com.intermanage.backend.intake.entity;

/** Pozycja przyjęcia warzyw i mięsa. Nazwa stałej trafia do bazy ({@code intake_fresh_prices.status}). */
public enum FreshPriceStatus {
    /** Czeka na decyzję pracownika działu. */
    OPEN,
    /** Pracownik ustawił nową cenę (poszła do zmiany cen i cenówek). */
    CHANGED,
    /** Cena zostaje. */
    KEPT
}
