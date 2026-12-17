package com.intermanage.backend.staff.entity;

/** Podstawa współpracy. Kodeks pracy obejmuje tylko umowę o pracę. Nazwa stałej trafia do bazy. */
public enum ContractKind {

    EMPLOYMENT,
    MANDATE,
    /** Umowa agencyjna: w programie działa jak zlecenie (ewidencja godzin, grafik „Z”, L4). */
    AGENCY,
    B2B;

    /** Zlecenie albo umowa agencyjna: obie rozliczane jak zlecenie. */
    public boolean isMandateLike() {
        return this == MANDATE || this == AGENCY;
    }
}
