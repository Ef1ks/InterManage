package com.intermanage.backend.portal.entity;

/**
 * Raport ze stron WWW portalu Grupy Muszkieterów i strona, od której agent zaczyna. Nazwa stałej trafia do bazy.
 * Strony mają stałe adresy w menu portalu (sprawdzone 10.12.2026 na nagraniach z przeglądarki sklepu 10023).
 */
public enum PortalTaskKind {
    /** Wykaz incydentów: pliki {@code <nr>_RRMMDD_RRMMDD_W_NS_INCYDENTY.xlsx} sklepu, po jednym na dzień. */
    INCIDENTS("https://www.grupamuszkieterow.pl/PL-H5656/wykaz-incydentow-test.html", false),
    /** Wierność: {@code <nr>_260101_RRMMDD_W_Wiernosc.xls} sklepu narastająco od początku roku, co tydzień. */
    LOYALTY("https://www.grupamuszkieterow.pl/PL-H114/zarzadzanie-sklepem/raporty/wiernosc.html", false),
    /**
     * Utrzymywanie cen: plik „UTRZYMYWANIE CEN Gazetka nr …xlsx” na stronie każdej gazetki, jeden na całą sieć. Agent
     * zaczyna od listy gazetek i dostaje strony gazetek z menu.
     */
    PRICE_MAINTENANCE("https://www.grupamuszkieterow.pl/PL-H1277/gazetki-promocyjne-dla-klienta.html", true),
    /**
     * Zapowiedzi gazetki warzyw: lista zamówień promocyjnych IMC w SOWA (osobne logowanie sklepu) i PDF każdego
     * formularza, wspólne dla sieci. Agent od 1.21.0.
     */
    PRODUCE_LEAFLETS("https://www.grupamuszkieterow.pl/PL-H3408/imc.html", true);

    private final String startUrl;
    private final boolean network;

    PortalTaskKind(String startUrl, boolean network) {
        this.startUrl = startUrl;
        this.network = network;
    }

    public String startUrl() {
        return startUrl;
    }

    /** Plik wspólny dla całej sieci: pobiera go jeden sklep, a wczytują wszystkie z logowaniem do portalu. */
    public boolean network() {
        return network;
    }
}
