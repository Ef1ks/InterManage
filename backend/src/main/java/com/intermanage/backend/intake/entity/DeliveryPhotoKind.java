package com.intermanage.backend.intake.entity;

/** Co jest na zdjęciu dostawy. Nazwa stałej trafia do bazy ({@code delivery_photos.kind}). */
public enum DeliveryPhotoKind {
    DOCUMENT,
    PALLET,
    /** Otwarta paczka od kuriera. */
    PARCEL
}
