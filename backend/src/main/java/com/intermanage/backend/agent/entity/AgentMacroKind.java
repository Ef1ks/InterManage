package com.intermanage.backend.agent.entity;

/** Makro, które można zlecić na komputerze sklepu (nazwy trafiają do bazy). Tylko makra składane przez serwer. */
public enum AgentMacroKind {
    /** Dostawa z bazy: kody ITM8 z błędem „ITM nie istnieje” z Obsługi BL bazy (wynik = lista kodów). */
    ITM8_COLLECT,
    /** Dostawa z bazy: nowe kody ITM8 na kartach artykułów. */
    ITM8_APPLY,
    /** Kody MEA: integracja plików cadencier z tymi kodami. */
    MEA_CODES,
    /** Dostawa z bazy: pliki bonu z Obsługi BL do zamówień i bony Excel do „Znajdź różnice”. */
    BASE_RECEIVE,
    /** Dostawa z bazy: Nr BL w nagłówkach zamówień i zakończenie dostaw. */
    BASE_CLOSE,
    /** Pliki nowych i zmienionych artykułów, które agent właśnie zapisał w folderze sklepu (zleca je serwer). */
    PRODUCT_FILES,
    /** Zmiany cen, które pojawiły się w folderze sklepu (zleca je serwer, na preferowanym komputerze). */
    PRICE_CONTROL,
    /** ITM8 z cadencier jako priorytetowe i aktywne; zleca je osoba albo serwer po aktualizacji danych. */
    CAD_PRIORITY,
    /** Promocje z kolektora: operacja w Wprowadzaniu promocji; zleca je kolektor albo osoba z przeglądarki. */
    PROMO_ENTRY,
    /** Zamknięcie faktur z kolejki wprowadzania danych: integracja PZ, kody, Nr BL i zamknięcie dostaw. */
    INVOICE_CLOSE,
    /**
     * Aktualizacja danych z Mercalys zlecona ze strony: to samo makro co „Zaktualizuj wszystkie pliki” w Imporcie
     * danych; zapisane raporty wgrywa agent z pilnowanych folderów.
     */
    DATA_UPDATE,
    /** Oczekujące etykiety (Artykuł → Etykietki → Oczekuje) wydrukowane co godzinę; zleca je serwer. */
    PENDING_LABELS,
    /** Karta PLU ze zdjęcia etykiety (skład, producent, przechowywanie, termin); zleca ją osoba z telefonu. */
    PLU_CARD,
    /**
     * Korekta bonu z faktury korygującej (protokół korekty dostawy do zakończenia): zleca ją osoba z okna makra korekty
     * albo automat korekt, gdy wszystko się zgadza ({@code reference} = id faktury z KSeF, przy korekcie bonu pusty).
     */
    CORRECTION,
    /**
     * Kaucje na kartach artykułów dostawy wprowadzanej przez serwer (Przyjęcie dostaw): nowe artykuły z kaucją po
     * wczytaniu pliku CADBEZP i artykuły z kartoteki bez kodu kaucji ({@code reference} = id dostawy).
     */
    DEPOSIT,
    /**
     * Kod PLU na EAN-ie priorytetowym w rejonach 32 i 33 (stare PLU z innego kodu usunięte, nowe założone); zleca je
     * osoba albo serwer po aktualizacji danych.
     */
    PLU_PRIORITY,
    /** Ceny promocji z plików .PRO (Opracowanie gazetki, Ustaw promocje); zleca je osoba z przeglądarki. */
    PRO_IMPORT,
    /** Kody PLU dla nowych kodów 24 z Wprowadzania danych (z kaucją i terminem spożycia); zleca je osoba. */
    PLU_CODES,
    /**
     * Cena zwykła artykułów w trwającej promocji (taryfa od dziś bez Promo i bez daty końca), bo plik zmiany cen ich
     * nie obejmuje: Kontrola cen zakupów świeżych i mięso z dostawy z bazy; zleca je osoba albo „Wprowadź całą dostawę”.
     * Tym samym makrem idzie zmiana ceny z asystenta AI („zmień cenę”).
     */
    REGULAR_PRICE,
    /**
     * Protokół (likwidacje, potrzeby sklepu, reklama, darowizna, reprezentacja, MM) z zapisanego pliku PROTO: utworzenie
     * w Protokół - obsługa, wczytanie pliku z historii przenośnego, Zakończ i wydruk; zleca je osoba po zapisie
     * protokołu albo kolektor ({@code reference} = nazwa pliku).
     */
    PROTOCOL,
    /**
     * Przecena z karty artykułu (taryfa sprzedaży z okresem i Promo, potem oczekujące etykiety i ceny na kasy);
     * zleca ją osoba z okna „Przeceń” ({@code reference} = ITM8).
     */
    MARKDOWN,
    /**
     * Kody EAN z opakowania dopięte do artykułów (Karta EAN, jednostka i kaucja jak na kodzie priorytetowym), potem
     * oczekujące etykiety i ceny na kasy; zleca je osoba „Tak” w czacie asystenta albo serwer po założeniu artykułu.
     */
    CODE_LINK,
    /**
     * Dostawcy bazy (538, 88110) z powrotem na Pochodz. 1 po makrze nowych artykułów, które stanęło; zleca je serwer
     * albo osoba. Dopóki się nie uda, inne makra sklepu czekają.
     */
    SUPPLIER_ORIGIN,
    /**
     * Naprawa kart artykułów (jednostka miary, Przejście na kasy, VAT 0 w taryfie sprzedaży), potem oczekujące etykiety
     * i ceny na kasy; zleca ją osoba „Tak” w czacie asystenta.
     */
    SALE_FIX,
    /**
     * Przeniesienie stanu między artykułami (Przesunięcie stanu): z czatu asystenta ({@code reference} = zlecenie) albo
     * z Wprowadzania danych. Drugi raz przeniosłoby stan podwójnie, więc nie ma „Spróbuj ponownie”.
     */
    STOCK_TRANSFER,
    /**
     * Usunięcie artykułów (Karta Artykułu, „Usuń”) z czatu asystenta; „Ponów” jest przy zleceniu w rozmowie, bo po
     * usunięciu kody artykułu idą do innego.
     */
    ARTICLE_DELETE,
    /**
     * Dostawa z bazy: kaucja na kartach artykułów, które w bonie mają kaucję, a w Mercalys żadnej, i Przejście na kasy
     * 2 albo 4 zamiast blokady; potem ceny na kasy ({@code reference} = numer bonu).
     */
    BASE_CARDS,
    /**
     * Raporty z programu kasowego Market 3.0: sprzedaż godzinowa co godzinę ({@code reference} = hourly) i zaległe dni
     * razem ze zmianami cen na kasie rano ({@code reference} = days); zleca je serwer albo osoba („Pobierz teraz”).
     */
    MARKET_REPORTS,
    /** Raport sprzedaży z Mercalys za trwający dzień, co godzinę; zleca go serwer albo osoba („Pobierz teraz”). */
    SALES_TODAY,
    /**
     * Plik inwentaryzacji wczytany do trwającej inwentury ({@code reference} = nazwa pliku); zleca je osoba albo
     * kolektor. W sklepie jedno naraz, także na różnych komputerach. Ponawia je tylko {@code InventoryLoadService},
     * bo Mercalys dodaje ilości z każdego wczytania.
     */
    INVENTORY_LOAD
}
