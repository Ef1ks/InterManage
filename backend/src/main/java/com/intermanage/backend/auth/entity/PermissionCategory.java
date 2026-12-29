package com.intermanage.backend.auth.entity;

/**
 * Kategorie narzędzi, do których właściciel nadaje dostęp w rolach.
 * Nowy moduł aplikacji = nowa stała tutaj; nazwa stałej trafia do bazy, więc nie zmieniamy istniejących.
 */
public enum PermissionCategory {

    SALES("Raporty", "Sprzedaż, marża i straty, weryfikacja zakupów, promocje, braki i zerówki"),
    INVENTORY("Magazyn i produkty", "Kartoteka towarów: stany, rotacja, ceny, sprzedaż i dostawy artykułu, przeceny i cenówki"),
    ORDERS("Zamówienia i dostawy", "Zamówienia do dostawców, przyjęcia towaru"),
    STAFF("Pracownicy", "Pracownicy, działy i stanowiska, godziny pracy"),
    IMPORTS("Import danych", "Codzienne raporty z systemu sklepu: kartoteka, multikody, promocje, sprzedaż, dokumenty"),
    DELI_ORDERS("Zamówienie garmażu", "Formularz zamówień działów: rzeźnia, garmaż i inne"),
    DOCUMENTS("Dokumenty", "Dokumenty magazynowe z systemu sklepu: przyjęcia PZ i kolejne typy"),
    DELI_PRICES("Receptury kuchni", "Przepisy garmażu z ceną sprzedaży z cen zakupu składników i pracy"),
    KSEF_INVOICES("Faktury KSeF", "Faktury zakupowe z Krajowego Systemu e-Faktur i połączenie sklepu z KSeF"),
    DATA_ENTRY("Wprowadzanie danych", "Faktury KSeF i pliki XML w tabeli jak w Excelu: nowe artykuły, ceny, protokoły i pliki dla programu sklepu"),
    SUPPLIERS("Dostawcy", "Kartoteka dostawców: strona internetowa, przedstawiciele i kontakty"),
    MEAT_PURCHASES("Zakup mięsa", "Ceny zakupu mięsa z dokumentów WZ (skan odczytuje AI) i porównanie sklepów"),
    DELI_PRODUCTION("Karty produkcji", "Karty produkcji garmażu (CCP1): formularz do wydruku, ilości ze skanera, baza artykułów"),
    STAFF_RECORDS("Kadry", "Profile pracowników: umowy, staż, urlopy, orzeczenia o niepełnosprawności. Tylko dla osób upoważnionych"),
    STAFF_SCHEDULE("Grafik", "Miesięczne grafiki działów: układanie, publikacja i wersje przekazane pracownikom"),
    STAFF_TIME("Czas pracy", "Karty czasu pracy z odbić kart NFC: realny czas pracy, akceptacja nadgodzin i spóźnień"),
    DASHBOARD("Pełny pulpit", "Wyniki sklepu na pulpicie: sprzedaż ostatnich 7 dni wobec roku wcześniej i trend tygodni"),
    CASH_REPORT("Raport kasowy", "Dokumenty KP i KW z wydrukiem i pieczątką sklepu, raport kasowy za okres i historia dokumentów"),
    STORE_LOG("Dziennik sklepu", "Kto, kiedy i co zmienił w sklepie, odrzucone próby i problemy systemu. Dla kierowników"),
    STORE_RESULTS("Wyniki sklepów", "Szybki podgląd wszystkich sklepów: sprzedaż tygodnia wobec roku wcześniej, cel marży i wynik ostatniego dnia"),
    CHAT("Czat", "Zarządzanie czatem: zakładanie grup, członkowie i podgląd cofniętych wiadomości (pisze każdy)"),
    STORE_AGENT("Agent sklepu", "Podgląd: lista komputerów z agentem i wybór preferowanego. Edycja: dodawanie i usuwanie agentów, praca przez agenta"),
    SHELF_MAP("Mapa sklepu i daty ważności", "Mapa sklepu 2D z półkami i produktami, partie z datami ważności i poranny obchód na kolektorze. Edycja: układ mapy i dni alertu"),
    BUTCHER_PRODUCTION("Rzeźnia: karty HACCP i receptury wędzarni", "Karty produkcji wędlin z rozchodem surowca i przypraw z numerami partii z przyjęć"),
    ACCOUNTS("Zakładanie kont", "Podgląd: lista kont z dostępem do sklepu. Edycja: zakładanie kont pracownikom (zaproszenie e-mailem, konto zawsze ze stanowiskiem) i ponowne linki aktywacyjne"),
    DELIVERY_INTAKE("Przyjęcie dostaw", "Podgląd: zgłaszanie dostaw telefonem (zdjęcia, dostawca, rozbieżności, temperatura), lista i rejestr temperatur. Edycja: potwierdzanie i anulowanie dostaw w Nowych dostawach"),
    TRANSFERS("MM między sklepami", "Podgląd: przeliczanie towaru z innych sklepów telefonem („Przyjęcie MM”). Edycja: tworzenie MM, przyjmowanie na komputerze i poprawianie różnic"),
    SUPPLIER_OFFERS("Oferty hurtowni", "Podgląd: oferty z maili od hurtowni ze zdjęciami, cenami i porównaniem z kartoteką. Edycja: pobranie poczty od razu"),
    ASSISTANT("Asystent AI", "Czat z asystentem, który odpowiada na pytania o sprzedaż, zakupy i marżę. Dane pokazuje tylko z narzędzi, do których osoba ma dostęp (Raporty, Magazyn, Wprowadzanie danych)");

    private final String label;
    private final String description;

    PermissionCategory(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }
}
