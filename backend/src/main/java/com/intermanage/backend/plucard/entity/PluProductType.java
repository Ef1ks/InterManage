package com.intermanage.backend.plucard.entity;

/**
 * Rodzaj towaru z etykiety; decyduje o terminie spożycia na Karcie PLU (ustalenie z 4.12.2026: bez względu na to, co
 * podaje etykieta; od 10.12.2026 wędliny 10 dni, sery 4). Nazwa stałej trafia do bazy.
 */
public enum PluProductType {
    CHEESE(4),
    COLD_CUT(10),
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
