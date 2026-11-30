package com.intermanage.backend.shelf.entity;

/** Rodzaje elementów mapy sklepu; nazwa stałej trafia do bazy. */
public enum MapElementKind {
    /** Alejka: wyznacza kolejność obchodu i grupuje regały oraz palety. */
    AISLE,
    /** Strefa (chłodnia, nabiał, pieczywo): opis na mapie, bez produktów. */
    ZONE,
    /** Regał z półkami. */
    RACK,
    /** Paleta z jednym towarem (jedna część). */
    PALLET,
    /** Paleta podzielona na części z kilkoma towarami. */
    SPLIT_PALLET;

    /** Element, na którym stoją produkty. */
    public boolean holdsProducts() {
        return this == RACK || this == PALLET || this == SPLIT_PALLET;
    }
}
