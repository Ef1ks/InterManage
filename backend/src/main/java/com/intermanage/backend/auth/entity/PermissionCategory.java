package com.intermanage.backend.auth.entity;

import static com.intermanage.backend.auth.entity.PermissionGroup.*;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Moduły aplikacji, do których rangi dostają dostęp: każda pozycja menu i każdy raport osobno. Nowy moduł = nowa stała
 * tutaj (widzi go od razu tylko właściciel i Aderon, a właściciel dostaje w Ustawieniach powiadomienie, że moduł czeka
 * na uprawnienia). Nazwa stałej trafia do bazy, więc nie zmieniamy istniejących.
 *
 * <p>{@code manageable}: moduł ma ustawienia albo wspólne dane do zmiany, więc oprócz Użytkowania ({@code VIEW}) ma też
 * Zarządzanie ({@code EDIT}).
 *
 * <p>{@link #SALES} i {@link #DATA_TOOLS} to uprawnienia zbiorcze: wynikają z dowolnego modułu rodziny, chronią dane
 * wspólne dla wielu ekranów i nigdy nie są zapisywane w randze.
 */
public enum PermissionCategory {

    DASHBOARD(RESULTS, false, "Pełny pulpit", "Wyniki sklepu na pulpicie: sprzedaż ostatnich 7 dni wobec roku wcześniej i trend tygodni"),
    STORE_RESULTS(RESULTS, false, "Wyniki sklepów", "Szybki podgląd wszystkich sklepów: sprzedaż tygodnia wobec roku wcześniej, cel marży i wynik ostatniego dnia"),

    ASSISTANT(PermissionGroup.ASSISTANT, false, "Asystent AI", "Czat z asystentem. Dane i raporty pokazuje tylko z modułów, do których osoba ma dostęp"),

    CHAT(PermissionGroup.CHAT, true, "Zarządzanie czatem", "Pisze każdy. Zarządzanie: zakładanie grup, członkowie i podgląd cofniętych wiadomości"),

    DOCUMENTS(PermissionGroup.DOCUMENTS, true, "Dokumenty", "Dokumenty magazynowe z systemu sklepu: przyjęcia PZ i kolejne typy. Zarządzanie: poprawki, przypinanie faktur, sklepy zaprzyjaźnione"),

    ORDERS(PURCHASING, true, "Zamówienie warzyw", "Propozycja zamówienia i gazetki dostawcy. Zarządzanie: kalendarz sezonowości i ustawienia"),
    DELIVERY_INTAKE(PURCHASING, true, "Przyjęcie dostaw", "Zgłaszanie dostaw telefonem, lista i rejestr temperatur. Zarządzanie: potwierdzanie i anulowanie w Nowych dostawach"),
    TRANSFERS(PURCHASING, true, "MM między sklepami", "Przeliczanie towaru z innych sklepów. Zarządzanie: tworzenie MM, przyjmowanie na komputerze i poprawianie różnic"),
    DATA_ENTRY(PURCHASING, true, "Wprowadzanie danych", "Faktury KSeF i pliki XML w tabeli jak w Excelu. Zarządzanie: podpowiedzi AI, makra na komputerze sklepu i ceny dostawców"),
    BASE_DELIVERY(PURCHASING, true, "Dostawa z bazy", "Dostawy z bazy z cenami i nowymi artykułami. Zarządzanie: pobieranie i zamykanie dostawy na komputerze sklepu"),
    PRODUCE_PRICES(PURCHASING, true, "Kontrola cen zakupów świeżych", "Ceny warzyw i mięsa z lady od ceny zakupu. Zarządzanie: łączenie artykułów ze sklepami"),
    BAKERY_CHECK(PURCHASING, false, "Weryfikacja piekarni", "Porównanie WZ, przyjęć i faktur piekarni ze zwrotami"),
    CAD_PRIORITY(PURCHASING, true, "ITM8 z cadencier", "Kody priorytetowe z cadencier. Zarządzanie: wpisywanie makrem i automat"),
    PLU_PRIORITY(PURCHASING, true, "PLU na kodach priorytetowych", "Karty PLU na właściwych kodach. Zarządzanie: wpisywanie makrem i automat"),
    SUPPLIER_RETURNS(PURCHASING, false, "Zwroty do dostawcy", "Zwroty towaru i ich rozliczenie z korektami"),
    KSEF_INVOICES(PURCHASING, true, "Faktury KSeF", "Faktury zakupowe z Krajowego Systemu e-Faktur. Zarządzanie: oznaczanie faktur i połączenie sklepu z KSeF"),
    MEAT_PURCHASES(PURCHASING, true, "Zakup mięsa", "Ceny zakupu mięsa i porównanie sklepów. Zarządzanie: dokumenty WZ i odczyt zdjęć"),
    SUPPLIERS(PURCHASING, true, "Dostawcy", "Kartoteka dostawców: strona, przedstawiciele i kontakty. Zarządzanie: zmiany w kartotece"),
    SUPPLIER_OFFERS(PURCHASING, true, "Oferty hurtowni", "Oferty z maili ze zdjęciami i cenami. Zarządzanie: pobranie poczty od razu"),

    LEAFLET(PROMOTIONS, true, "Opracowanie gazetki", "Gazetka promocyjna z cenami i etykietami. Zarządzanie: wgrywanie plików promocji na komputerze sklepu"),
    PROMO_SETUP(PROMOTIONS, true, "Ustaw promocje", "Lista promocji do ustawienia. Zarządzanie: zakładanie ich na komputerze sklepu"),
    LEAFLET_LABELS(PROMOTIONS, false, "Etykieta z gazetki", "Czy etykieta przy towarze ma cenę z gazetki"),
    MEA_CODES(PROMOTIONS, true, "Kody MEA", "Kody MEA do założenia. Zarządzanie: zakładanie ich na komputerze sklepu"),
    MEA_ONLINE(PROMOTIONS, true, "Moduł MEA", "Dokumenty i zamówienia MEA. Zarządzanie: pobieranie z eMEA i ustawienia"),

    REPORT_PERIOD_SUMMARY(REPORTS_SALES, true, "Podsumowanie sprzedaży i strat", "Sprzedaż, marża i straty rejonów. Zarządzanie: budżet rejonów i cele marży"),
    REPORT_PERIOD_SALES(REPORTS_SALES, true, "Sprzedaż za okres", "Sprzedaż artykułów w wybranym okresie. Zarządzanie: łączenie artykułów ze sklepami"),
    REPORT_DAILY_SALES(REPORTS_SALES, false, "Sprzedaż dzienna", "Sprzedaż dzień po dniu"),
    REPORT_TODAY_SALES(REPORTS_SALES, false, "Sprzedaż dzisiaj", "Sprzedaż w trakcie dnia"),
    REPORT_HOURLY_SALES(REPORTS_SALES, false, "Sprzedaż godzinowa", "Sprzedaż i paragony godzina po godzinie"),
    REPORT_COMPARISON(REPORTS_SALES, true, "Porównanie sprzedaży", "Dwa okresy albo dwa sklepy obok siebie. Zarządzanie: łączenie artykułów ze sklepami"),
    REPORT_DEPARTMENT_GROWTH(REPORTS_SALES, true, "Działy na tle sklepu", "Działy, które rosną inaczej niż sklep. Zarządzanie: łączenie artykułów ze sklepami"),
    REPORT_TOP_SALES(REPORTS_SALES, true, "Topy sprzedażowe", "Najlepiej sprzedające się artykuły. Zarządzanie: łączenie artykułów ze sklepami"),
    REPORT_PRICE_OPPORTUNITIES(REPORTS_SALES, true, "Okazje cenowe", "Gdzie podnieść cenę albo kupić taniej. Zarządzanie: łączenie artykułów ze sklepami"),

    REPORT_TILL_PRICES(REPORTS_PURCHASES, false, "Zmiany cen na kasie", "Ceny zmienione ręcznie na kasie"),
    REPORT_RECEIPTS(REPORTS_PURCHASES, true, "Weryfikacja przyjęć", "Przyjęcia z marżą inną niż wymagana. Zarządzanie: wyjaśnianie, marże wymagane i zaokrąglanie cen"),
    REPORT_BASE_PURCHASES(REPORTS_PURCHASES, true, "Zakup bazowy poza bazą", "Artykuły z bazy kupione u innych. Zarządzanie: wyjaśnianie i kontrolowane kategorie"),
    REPORT_OVERPAYMENTS(REPORTS_PURCHASES, true, "Przepłacone artykuły", "Towar kupiony drożej niż zwykle. Zarządzanie: wyjaśnianie i pomijani dostawcy"),
    REPORT_STORE_ARTICLES(REPORTS_PURCHASES, true, "Artykuły w sklepach", "Ceny zakupu tego samego towaru w sklepach. Zarządzanie: łączenie artykułów"),
    REPORT_LOW_MARGINS(REPORTS_PURCHASES, true, "Artykuły z za niską marżą", "Artykuły poniżej wymaganej marży. Zarządzanie: oznaczanie sprawdzonych i pomijane"),
    REPORT_SHELF_PRICES(REPORTS_PURCHASES, true, "Ceny na półce", "Ceny na półce inne niż powinny. Zarządzanie: pomijani dostawcy i nomenklatury"),
    REPORT_SUPPLIER_TURNOVER(REPORTS_PURCHASES, true, "Obroty z dostawcami", "Obroty i pliki dla dostawców. Zarządzanie: zapamiętywanie reguł"),
    REPORT_LOYALTY(REPORTS_PURCHASES, true, "Wierność", "Udział zakupów w bazie. Zarządzanie: kategorie dostawców"),
    REPORT_MISSING_ASSORTMENT(REPORTS_PURCHASES, true, "Brakujący asortyment", "Towar z innych sklepów, którego nie mamy. Zarządzanie: własne kategorie"),

    REPORT_CURRENT_PROMOTIONS(REPORTS_PROMOTIONS, true, "Aktualne promocje", "Trwające promocje z marżą. Zarządzanie: oznaczanie sprawdzonych"),
    REPORT_PROMOTIONS(REPORTS_PROMOTIONS, false, "Skuteczność promocji", "Wyniki zakończonych promocji"),
    REPORT_GRATIS(REPORTS_PROMOTIONS, false, "Przyjęte gratisy", "Gratisy z przyjęć i ich wartość"),
    REPORT_PROTOCOLS(REPORTS_PROMOTIONS, true, "Raport protokołów", "Straty i protokoły. Zarządzanie: grupy kontrolne"),

    REPORT_ZERO_STOCK(REPORTS_STOCK, false, "Raport zerówek", "Artykuły bez stanu i złożone zamówienia"),
    REPORT_SLOW_MOVING(REPORTS_STOCK, true, "Niesprzedające się artykuły", "Towar, który leży. Zarządzanie: pomijane artykuły"),
    REPORT_STOCK_GAPS(REPORTS_STOCK, false, "Braki towaru", "Towar, który dobrze się sprzedawał i przestał"),
    REPORT_NEGATIVE_STOCK(REPORTS_STOCK, false, "Ujemne stany", "Artykuły ze stanem poniżej zera"),
    REPORT_ARTICLE_LIST(REPORTS_STOCK, false, "Lista artykułów", "Artykuły z kartoteki do wydruku i Excela"),

    DELI_ORDERS(PRODUCTION, true, "Zamówienia działów", "Formularz zamówień: rzeźnia, garmaż i inne. Zarządzanie: układ formularza i realizacja"),
    DELI_PRICES(PRODUCTION, true, "Receptury kuchni", "Przepisy garmażu z ceną sprzedaży. Zarządzanie: zmiany receptur i cen"),
    DELI_PRODUCTION(PRODUCTION, true, "Karty produkcji", "Karty produkcji garmażu (CCP1). Zarządzanie: wypełnianie kart i baza artykułów"),
    SMOKEHOUSE_RECIPES(PRODUCTION, true, "Receptury wędzarni", "Przepisy wędzarni ze składnikami. Zarządzanie: zmiany receptur"),
    BUTCHER_PRODUCTION(PRODUCTION, true, "Karty HACCP rzeźni", "Karty produkcji wędlin z partiami surowca. Zarządzanie: wypełnianie kart"),
    REPORT_COUNTER(PRODUCTION, true, "Raport lady", "Sprzedaż i marża lady: mięso, garmaż, drób. Zarządzanie: łączenie artykułów ze sklepami"),
    REPORT_DELI_COSTS(PRODUCTION, true, "Koszty garmażu", "Koszty i marża garmażu. Zarządzanie: łączenie artykułów ze sklepami"),

    INVENTORY(STOCK, true, "Kartoteka towarów", "Stany, rotacja, ceny i dostawy artykułu. Zarządzanie: przeceny i cenówki"),
    INVENTORY_COUNT(STOCK, true, "Inwentaryzacja", "Trwająca inwentaryzacja i jej postęp. Zarządzanie: otwieranie, zamykanie i zmiana ilości"),
    STOCKTAKE(STOCK, true, "Weryfikacja inwentury", "Wyniki inwentury i nieprawidłowości. Zarządzanie: wgrywanie i sprawdzanie"),
    PROTOCOL_ENTRY(STOCK, false, "Protokoły", "Protokoły strat i zużycia do programu sklepu"),
    IMPORTS(STOCK, true, "Import danych", "Codzienne raporty z systemu sklepu. Zarządzanie: wgrywanie i cofanie"),
    ARTICLE_CHANGES(STOCK, false, "Zmiany artykułów w Mercalys", "Zmiana ceny i PLU, naprawa karty, usunięcie artykułu, dopięcie i przeniesienie kodu albo stanu: z asystenta i z karty artykułu"),

    SHELF_MAP(SHELVES, true, "Mapa sklepu", "Mapa z półkami i produktami. Zarządzanie: układ mapy i dni alertu"),
    SHELF_EXPIRY(SHELVES, false, "Daty ważności", "Partie towaru z datami ważności"),
    SHELF_ROUNDS(SHELVES, false, "Obchody", "Poranny obchód na kolektorze"),

    COLLECTOR_LISTS(COLLECTORS, false, "Dane z kolektorów", "Listy zeskanowane kolektorem"),
    COLLECTOR_INVENTORIES(COLLECTORS, false, "Inwentaryzacje z kolektorów", "Pliki inwentaryzacji do wczytania"),
    COLLECTOR_ORDERS(COLLECTORS, false, "Zamówienia z kolektorów", "Pliki zamówień do wczytania"),
    COLLECTOR_PROMOTIONS(COLLECTORS, true, "Promocje z kolektorów", "Promocje zeskanowane kolektorem. Zarządzanie: zakładanie ich na komputerze sklepu"),
    COLLECTOR_DEVICES(COLLECTORS, false, "Kolektory i drukarki", "Dodawanie i usuwanie kolektorów i drukarek sklepu"),

    STAFF(TEAM, true, "Pracownicy", "Pracownicy, działy i stanowiska. Zarządzanie: zmiany w zespole"),
    STAFF_SCHEDULE(TEAM, true, "Grafik", "Miesięczne grafiki działów. Zarządzanie: układanie i publikacja"),
    STAFF_TIME(TEAM, true, "Czas pracy", "Karty czasu pracy z odbić. Zarządzanie: akceptacja nadgodzin i spóźnień"),
    STAFF_RECORDS(TEAM, true, "Kadry", "Umowy, staż, urlopy, orzeczenia. Tylko dla osób upoważnionych. Zarządzanie: zmiany w aktach"),

    CASH_REPORT(CASH, true, "Raport kasowy", "Dokumenty KP i KW i raport kasowy za okres. Zarządzanie: wystawianie dokumentów"),

    HIERARCHY(SETTINGS, true, "Hierarchia i rangi", "Rangi sklepu i ich uprawnienia. Zarządzanie: zmiana rang poniżej swojej"),
    ACCOUNTS(SETTINGS, true, "Użytkownicy", "Lista kont z dostępem do sklepu. Zarządzanie: zakładanie kont i ponowne linki aktywacyjne"),
    STORE_LOG(SETTINGS, false, "Dziennik sklepu", "Kto, kiedy i co zmienił w sklepie, odrzucone próby i problemy systemu"),
    STORE_AGENT(SETTINGS, true, "Agent sklepu", "Lista komputerów z agentem i wybór preferowanego. Zarządzanie: dodawanie i usuwanie agentów, praca przez agenta"),

    /** Dowolny raport: dane wspólne raportów (zakres sprzedaży, łączenie artykułów, pliki koszyka). */
    SALES(DERIVED, true, "Raporty", "Dowolny raport"),
    /** Dowolny moduł wydzielony z Wprowadzania danych: wspólne podpowiedzi, makra i pliki dla programu sklepu. */
    DATA_TOOLS(DERIVED, true, "Dane dla programu sklepu", "Dowolne narzędzie danych sklepu");

    private static final List<PermissionCategory> DATA_FAMILY = List.of(DATA_ENTRY, BASE_DELIVERY, PRODUCE_PRICES,
            BAKERY_CHECK, CAD_PRIORITY, PLU_PRIORITY, SUPPLIER_RETURNS, LEAFLET, PROMO_SETUP, MEA_CODES, MEA_ONLINE,
            PROTOCOL_ENTRY, ARTICLE_CHANGES, COLLECTOR_LISTS, COLLECTOR_INVENTORIES, COLLECTOR_ORDERS,
            COLLECTOR_PROMOTIONS);

    private final PermissionGroup group;
    private final boolean manageable;
    private final String label;
    private final String description;

    PermissionCategory(PermissionGroup group, boolean manageable, String label, String description) {
        this.group = group;
        this.manageable = manageable;
        this.label = label;
        this.description = description;
    }

    public PermissionGroup group() {
        return group;
    }

    /** Moduł ma Zarządzanie; bez niego jest tylko Brak i Użytkowanie. */
    public boolean manageable() {
        return manageable;
    }

    /** Uprawnienie do nadania w randze (zbiorcze wynikają z modułów). */
    public boolean assignable() {
        return group != DERIVED;
    }

    public boolean report() {
        return name().startsWith("REPORT_");
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    /** Najwyższy poziom, jaki ma ten moduł. */
    public PermissionLevel highest() {
        return manageable ? PermissionLevel.EDIT : PermissionLevel.VIEW;
    }

    public static List<PermissionCategory> modules() {
        return Arrays.stream(values()).filter(PermissionCategory::assignable).toList();
    }

    /** Wszystko, co jest do nadania, na najwyższym poziomie, razem ze zbiorczymi: właściciel i Aderon. */
    public static Map<PermissionCategory, PermissionLevel> everything() {
        Map<PermissionCategory, PermissionLevel> result = new EnumMap<>(PermissionCategory.class);
        for (PermissionCategory category : values()) {
            result.put(category, PermissionLevel.EDIT);
        }
        return result;
    }

    /** Uprawnienia rangi razem ze zbiorczymi, które z nich wynikają. */
    public static Map<PermissionCategory, PermissionLevel> withDerived(
            Map<PermissionCategory, PermissionLevel> granted) {
        Map<PermissionCategory, PermissionLevel> result = new EnumMap<>(PermissionCategory.class);
        granted.forEach((category, level) -> {
            if (!category.assignable()) {
                return;
            }
            result.put(category, level);
            if (category.report()) {
                result.merge(SALES, level, PermissionLevel::higher);
            }
            if (DATA_FAMILY.contains(category)) {
                // Zmiany artykułów nie mają Zarządzania, ale ich zadania makr prowadzi się jak pozostałe.
                result.merge(DATA_TOOLS, category == ARTICLE_CHANGES ? PermissionLevel.EDIT : level,
                        PermissionLevel::higher);
            }
        });
        return result;
    }
}
