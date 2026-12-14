package com.intermanage.backend.intake.entity;

/** Rodzaj zgłoszonej dostawy. Nazwa stałej trafia do bazy ({@code deliveries.kind}). */
public enum DeliveryKind {
    /** Towar przyjechał z dokumentem (WZ, faktura). */
    DOCUMENT,
    /** Paczka od kuriera bez dokumentu: zdjęcie zawartości i opis. */
    COURIER,
    /**
     * Bez zgłoszenia z telefonu: dostawę utworzyła sama faktura KSeF dostawcy „z faktur” (piekarnia: WZ codziennie,
     * faktura za całość później), patrz {@code DeliveryFromInvoiceService}. Telefon jej nie wysyła.
     */
    INVOICE
}
