package com.intermanage.backend.plucard.entity;

/**
 * Rodzaj towaru z etykiety; decyduje o terminie spożycia na Karcie PLU (ustalenie z 4.12.2026: bez względu na to, co
 * podaje etykieta). Nazwa stałej trafia do bazy.
 */
public enum PluProductType {
    CHEESE(10),
    COLD_CUT(4),
    /** Pozostałe (sałatki, ryby, garmaż): termin na Karcie PLU zostaje bez zmian. */
    OTHER(null);

    private final Integer shelfLifeDays;

    PluProductType(Integer shelfLifeDays) {
        this.shelfLifeDays = shelfLifeDays;
    }

    public Integer shelfLifeDays() {
        return shelfLifeDays;
    }
}
