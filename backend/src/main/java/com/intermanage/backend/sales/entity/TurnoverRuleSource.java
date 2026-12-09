package com.intermanage.backend.sales.entity;

/** Skąd jest odpowiedź pliku obrotów. Nazwa stałej trafia do bazy ({@code supplier_turnover_rules.source}). */
public enum TurnoverRuleSource {
    /** Wybór użytkownika przy uzupełnianiu pliku. */
    ANSWER,
    /** Wyliczona z poprawnego pliku z portalu. */
    PORTAL_FILE
}
