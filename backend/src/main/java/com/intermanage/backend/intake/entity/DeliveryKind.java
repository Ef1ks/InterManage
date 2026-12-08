package com.intermanage.backend.intake.entity;

/** Rodzaj zgłoszonej dostawy. Nazwa stałej trafia do bazy ({@code deliveries.kind}). */
public enum DeliveryKind {
    /** Towar przyjechał z dokumentem (WZ, faktura). */
    DOCUMENT,
    /** Paczka od kuriera bez dokumentu: zdjęcie zawartości i opis. */
    COURIER
}
