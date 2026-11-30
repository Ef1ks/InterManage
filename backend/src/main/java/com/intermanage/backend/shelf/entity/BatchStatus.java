package com.intermanage.backend.shelf.entity;

/** Stan partii; nazwa stałej trafia do bazy. System sam niczego nie zamyka. */
public enum BatchStatus {
    ACTIVE,
    /** Przeceniona: alert wraca dopiero w dniu daty ważności. */
    DISCOUNTED,
    /** Brak na półce (zeszło). */
    DEPLETED,
    /** Po dacie ważności (zostawione na przyszłość; dziś to oznaczenie liczone przy odczycie). */
    EXPIRED,
    /** Wycofana, strata. */
    WRITTEN_OFF;

    public boolean isOpen() {
        return this == ACTIVE || this == DISCOUNTED;
    }
}
