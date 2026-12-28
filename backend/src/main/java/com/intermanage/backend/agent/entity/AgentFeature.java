package com.intermanage.backend.agent.entity;

/** Funkcje agenta do włączenia i wyłączenia w sklepie (nazwa trafia do bazy, kolejność jest kolejnością ekranu). */
public enum AgentFeature {
    /** Zapis plików dla programu sklepu (wyłączony: zapisuje przeglądarka). */
    FILE_SAVING,
    /** Pliki cen z kasy (wyłączone: czyta je przeglądarka). */
    PRICE_FILES,
    /** Potwierdzanie zmian cen wczytanych przez program sklepu. */
    PRICE_CONTROL_FILES,
    /** Dziennik wysyłek ATHOS. */
    ATHOS,
    /** Codzienne czyszczenie folderu nowych artykułów. */
    PRODUCT_FILE_CLEANUP,
    /** Wgrywanie raportów Importu danych. */
    REPORTS,
    /** Usuwanie wgranych raportów z folderu następnego dnia. */
    REPORT_CLEANUP,
    /** Aktualizacja danych z Mercalys przy starcie komputera (ręczna z menu agenta działa dalej). */
    DATA_UPDATE,
    /** Plik nowych artykułów zapisany przez agenta sam wczytuje makro. */
    PRODUCT_FILE_MACRO,
    /** Zmiana cen w folderze sama wchodzi do Mercalys makrem. */
    PRICE_CONTROL_MACRO,
    /** ITM8 z cadencier po aktualizacji danych; przełącznik jest też na swojej stronie, domyślnie wyłączony. */
    CAD_PRIORITY_MACRO,
    /** PLU na kodzie priorytetowym (rejony 32 i 33) po aktualizacji danych; domyślnie wyłączone. */
    PLU_PRIORITY_MACRO,
    /** Oczekujące etykiety co godzinę; domyślnie wyłączone, dopóki sklep go nie włączy. */
    PENDING_LABELS_MACRO,
    /** Korekty z KSeF, w których wszystko się zgadza, wprowadza sam komputer; domyślnie wyłączone. */
    CORRECTION_MACRO,
    /** Wydruk PDF-u korekty wprowadzonej przez automat korekt; domyślnie bez wydruku. */
    CORRECTION_MACRO_PRINT,
    /** Kody MEA z bonu z bazy i gazetki wgranych pierwszy raz wpisuje sam komputer i potwierdza wpisane. */
    MEA_CODES_MACRO,
    /** Dostawa z bazy pobrana w tle wprowadza się sama (po jednej naraz); domyślnie wyłączone. */
    BASE_DELIVERY_MACRO,
    /** Sprzedaż godzinowa i zmiany cen na kasie z programu Market; domyślnie wyłączone (wymaga logowania sklepu). */
    MARKET_REPORTS_MACRO,
    /** Sprzedaż po nomenklaturze z Mercalys w trakcie dnia, co godzinę; domyślnie wyłączona (zajmuje Mercalys). */
    SALES_TODAY_MACRO,
    /** Makra zlecane z przeglądarki na komputer sklepu. */
    REMOTE_MACROS
}
