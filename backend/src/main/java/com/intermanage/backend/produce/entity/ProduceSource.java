package com.intermanage.backend.produce.entity;

/** Skąd przyszły warzywa w Kontroli cen zakupów świeżych (nazwy trafiają do bazy). */
public enum ProduceSource {
    /** Dostawa z bazy („Wprowadź całą dostawę”): cena sugerowana = cena dla klienta z dokumentu (C_Publi). */
    BASE,
    /** Faktura (PZ) wprowadzona do programu sklepu plikiem XML: cena sugerowana z marży. */
    INVOICE
}
