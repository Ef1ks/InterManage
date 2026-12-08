package com.intermanage.backend.intake.entity;

/**
 * Jak dostawca wyrówna rozbieżność ilości, żeby zamknięta dostawa zgadzała się z fakturą. Nazwa stałej trafia do bazy
 * ({@code deliveries.discrepancy_resolution}).
 */
public enum DiscrepancyResolution {
    /** Dostawca wystawi korektę do faktury. */
    CORRECTION,
    /** Dostawca wystawi fakturę na mniejszą ilość. */
    REDUCED_INVOICE
}
