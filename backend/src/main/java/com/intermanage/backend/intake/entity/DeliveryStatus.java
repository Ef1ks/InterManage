package com.intermanage.backend.intake.entity;

/** Stan zgłoszonej dostawy. Nazwa stałej trafia do bazy ({@code deliveries.status}). */
public enum DeliveryStatus {
    /** Zgłoszona z telefonu, czeka na potwierdzenie drugiej linii. */
    NEW,
    /** Potwierdzona przez drugą linię w „Nowe dostawy”. */
    CONFIRMED
}
