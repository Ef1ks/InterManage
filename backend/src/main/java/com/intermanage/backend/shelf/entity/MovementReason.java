package com.intermanage.backend.shelf.entity;

/** Powód ruchu partii; nazwa stałej trafia do bazy. */
public enum MovementReason {
    /** Partia powstała (dostawa z bazy, wyłożenie). */
    DELIVERY,
    /** Korekta ilości po policzeniu na półce. */
    MANUAL_AUDIT,
    /** Przeceniono. */
    DISCOUNT_APPLIED,
    /** Wycofano, strata. */
    WASTE,
    /** Brak na półce: partia zeszła. */
    CLOSED_EMPTY,
    /** Pracownik potwierdził partię z dostawy (datę i ilość). */
    CONFIRMED,
    /** Cofnięcie poprzedniego ruchu. */
    REVERTED
}
