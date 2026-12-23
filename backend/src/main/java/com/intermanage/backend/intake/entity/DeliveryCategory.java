package com.intermanage.backend.intake.entity;

/**
 * Co dalej z dostawą. Do wprowadzania (faktura z KSeF, „Wprowadź”, automat, SLA) idzie tylko {@link #STANDARD}, reszta
 * trafia do własnej zakładki. Nazwa stałej trafia do bazy ({@code deliveries.category}).
 */
public enum DeliveryCategory {
    /** Zwykła dostawa towaru. */
    STANDARD,
    /** Kosztowa: towar na potrzeby sklepu, nie do sprzedaży. */
    COST,
    /** Gratis od dostawcy. */
    FREE,
    /** Dostawa z bazy, wprowadzana w Dostawie z bazy. */
    BASE
}
