package com.intermanage.backend.chat.entity;

import java.util.Map;

import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;

/**
 * Rodzaj sprawy, o której aplikacja pisze na czacie: kogo w sklepie dotyczy (uprawnienie), gdzie się ją załatwia i jak
 * o niej napisać (jedna, kilka, wiele). Nazwa stałej trafia do bazy.
 */
public enum ChatNoticeKind {
    DELIVERY_MANUAL(PermissionCategory.DELIVERY_INTAKE, "/nowe-dostawy", "/delivery-intake", true,
            "Dostawa do wprowadzenia ręcznie", "dostawy do wprowadzenia ręcznie", "dostaw do wprowadzenia ręcznie"),
    DELIVERY_FAILED(PermissionCategory.DELIVERY_INTAKE, "/nowe-dostawy", "/delivery-intake", true,
            "Dostawa stanęła przy wprowadzaniu", "dostawy stanęły przy wprowadzaniu",
            "dostaw stanęło przy wprowadzaniu"),
    /** Podgląd zmian z pytaniami, na które automat sam nie odpowie. */
    DELIVERY_CHECK(PermissionCategory.DELIVERY_INTAKE, "/nowe-dostawy", "/delivery-intake", true,
            "Dostawa czeka na sprawdzenie", "dostawy czekają na sprawdzenie", "dostaw czeka na sprawdzenie"),
    DELIVERY_OVERDUE(PermissionCategory.DELIVERY_INTAKE, "/nowe-dostawy", "/delivery-intake", true,
            "Dostawa czeka za długo", "dostawy czekają za długo", "dostaw czeka za długo"),
    /** Makra danych sklepu: ceny, nowe artykuły, kody MEA, protokoły, korekty, dostawa z bazy. */
    MACRO_DATA(PermissionCategory.DATA_TOOLS, "/wprowadzanie-danych?makra=tak", null, true,
            "Makro się zatrzymało", "makra się zatrzymały", "makr się zatrzymało"),
    /** Makra, które serwer zleca co godzinę: etykiety, sprzedaż, raporty z kasy. */
    MACRO_STORE(PermissionCategory.STORE_AGENT, "/ustawienia-sklepu/agent", null, true,
            "Automat się zatrzymał", "automaty się zatrzymały", "automatów się zatrzymało"),
    TRANSFER_COUNT(PermissionCategory.TRANSFERS, "/zakupy/mm", "/transfer-count", false,
            "Nowa MM do przeliczenia", "nowe MM do przeliczenia", "nowych MM do przeliczenia"),
    TRANSFER_RECOUNT(PermissionCategory.TRANSFERS, "/zakupy/mm", "/transfer-count", false,
            "MM do ponownego przeliczenia", "MM do ponownego przeliczenia", "MM do ponownego przeliczenia"),
    TRANSFER_ENTER(PermissionCategory.TRANSFERS, "/zakupy/mm", "/transfers", false,
            "MM do przyjęcia na komputerze", "MM do przyjęcia na komputerze", "MM do przyjęcia na komputerze"),
    TRANSFER_DIFFERENCE(PermissionCategory.TRANSFERS, "/zakupy/mm?widok=wydane", "/transfers", false,
            "MM z różnicą", "MM z różnicą", "MM z różnicą"),
    TRANSFER_PAIR(PermissionCategory.TRANSFERS, "/zakupy/mm", "/transfers", false,
            "Przyjęcie MM bez wydania", "przyjęcia MM bez wydania", "przyjęć MM bez wydania"),
    TRANSFER_STORE(PermissionCategory.TRANSFERS, "/zakupy/mm", "/transfers", false,
            "MM bez wskazanego sklepu", "MM bez wskazanego sklepu", "MM bez wskazanego sklepu"),
    LEAFLET(PermissionCategory.LEAFLET, "/gazetka", null, true,
            "Nowa gazetka z portalu", "nowe gazetki z portalu", "nowych gazetek z portalu"),
    COLLECTOR_LIST(PermissionCategory.COLLECTOR_LISTS, "/kolektory/dane", null, true,
            "Nowa lista z kolektora", "nowe listy z kolektora", "nowych list z kolektora"),
    COLLECTOR_INVENTORY(PermissionCategory.COLLECTOR_INVENTORIES, "/kolektory/inwentaryzacje?pokaz=czeka", null, true,
            "Inwentaryzacja czeka na wczytanie", "inwentaryzacje czekają na wczytanie",
            "inwentaryzacji czeka na wczytanie"),
    COLLECTOR_ORDER(PermissionCategory.COLLECTOR_ORDERS, "/kolektory/zamowienia?pokaz=czeka", null, true,
            "Zamówienie czeka na wczytanie", "zamówienia czekają na wczytanie", "zamówień czeka na wczytanie");

    private final PermissionCategory category;
    private final String url;
    private final String mobileUrl;
    private final boolean computerOnly;
    private final String one;
    private final String few;
    private final String many;

    ChatNoticeKind(PermissionCategory category, String url, String mobileUrl, boolean computerOnly, String one,
            String few, String many) {
        this.category = category;
        this.url = url;
        this.mobileUrl = mobileUrl;
        this.computerOnly = computerOnly;
        this.one = one;
        this.few = few;
        this.many = many;
    }

    public PermissionCategory category() {
        return category;
    }

    /**
     * Czy osoba z tymi uprawnieniami dostaje powiadomienie. Towar z MM liczą telefonem też osoby z samym podglądem;
     * resztą zajmuje się ten, kto prowadzi moduł, a pliki z kolektora wczytuje ten, kto zleca makra.
     */
    public boolean reaches(Map<PermissionCategory, PermissionLevel> permissions) {
        boolean counting = this == TRANSFER_COUNT || this == TRANSFER_RECOUNT;
        PermissionLevel level = permissions.get(category);
        if (level == null || !level.includes(counting ? PermissionLevel.VIEW : category.highest())) {
            return false;
        }
        return category.manageable() || permissions.get(PermissionCategory.DATA_TOOLS) == PermissionLevel.EDIT;
    }

    /** O makrach, które stanęły, wie też właściciel aplikacji. */
    public boolean owners() {
        return this == MACRO_DATA || this == MACRO_STORE;
    }

    /** Strona z listą takich spraw. */
    public String url() {
        return url;
    }

    /** Ekran w telefonie; {@code null} = tylko na stronie. */
    public String mobileUrl() {
        return mobileUrl;
    }

    /** Sprawę załatwia się na komputerze (telefon najwyżej ją pokaże). */
    public boolean computerOnly() {
        return computerOnly;
    }

    /** Aplikacja nie wie, czy ktoś poprawił to w Mercalys, więc osoba może sama oznaczyć sprawę jako zrobioną. */
    public boolean closedByHand() {
        return this == MACRO_DATA || this == MACRO_STORE;
    }

    /** O MM przypomina {@code TransferReminderService} (z kierownikami obu sklepów). */
    public boolean remindsItself() {
        return category == PermissionCategory.TRANSFERS;
    }

    /** „Nowa MM do przeliczenia”, „3 nowe MM do przeliczenia”, „5 nowych MM do przeliczenia”. */
    public String title(int count) {
        if (count == 1) {
            return one;
        }
        int last = count % 10;
        int lastTwo = count % 100;
        return count + " " + (last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? few : many);
    }
}
