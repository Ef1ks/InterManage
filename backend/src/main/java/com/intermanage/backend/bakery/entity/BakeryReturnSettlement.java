package com.intermanage.backend.bakery.entity;

/**
 * Jak dostawca rozlicza zwrot dopisany na WZ: {@code CORRECTION} osobną korektą faktury, {@code CURRENT} odlicza go
 * faktura z tym WZ (albo sam WZ) bez korekty, {@code NEXT} odlicza go dopiero następna faktura.
 */
public enum BakeryReturnSettlement {
    CORRECTION, CURRENT, NEXT
}
