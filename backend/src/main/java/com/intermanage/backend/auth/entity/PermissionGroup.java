package com.intermanage.backend.auth.entity;

/** Kategorie tabeli uprawnień, w kolejności na ekranie. Tylko do pokazania: uprawnienie ma zawsze pojedynczy moduł. */
public enum PermissionGroup {

    RESULTS("Pulpit i wyniki"),
    ASSISTANT("Asystent AI"),
    CHAT("Czat"),
    DOCUMENTS("Dokumenty"),
    PURCHASING("Zakupy"),
    PROMOTIONS("Promocje"),
    REPORTS_SALES("Raporty: sprzedaż i marża"),
    REPORTS_PURCHASES("Raporty: weryfikacja zakupów"),
    REPORTS_PROMOTIONS("Raporty: promocje i protokoły"),
    REPORTS_STOCK("Raporty: stany"),
    PRODUCTION("Produkcja"),
    STOCK("Magazyn i dane"),
    SHELVES("Mapa i daty ważności"),
    COLLECTORS("Kolektory"),
    TEAM("Zespół"),
    CASH("Kasy"),
    SETTINGS("Ustawienia"),
    /** Uprawnienia wyliczane z innych modułów: nie ma ich w tabeli. */
    DERIVED("");

    private final String label;

    PermissionGroup(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
