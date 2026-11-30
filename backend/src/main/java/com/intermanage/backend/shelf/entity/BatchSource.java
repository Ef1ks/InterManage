package com.intermanage.backend.shelf.entity;

/** Skąd jest partia; nazwa stałej trafia do bazy. */
public enum BatchSource {
    /** Z dostawy z bazy (data Data_DLV); bez potwierdzenia ani zaprzeczenia przyjęta jako fakt. */
    BASE_DELIVERY,
    /** Wyłożona z kolektora (data wpisana przez pracownika). */
    COLLECTOR,
    /** Dopisana w przeglądarce. */
    WEB
}
