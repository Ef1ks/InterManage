package com.intermanage.backend.ai.entity;

/** Do czego posłużyło zapytanie do modelu AI. Nazwa stałej trafia do bazy ({@code ai_usage.feature}). */
public enum AiFeature {
    /** Propozycje nazwy, marki i nomenklatury nowych artykułów we wprowadzaniu danych. */
    DATA_ENTRY_SUGGESTIONS,
    /** Nazwa i marka nowych artykułów osobnym zapytaniem do mocnego modelu, bez drzewa nomenklatury. */
    DATA_ENTRY_BRANDS,
    /** Skracanie za długich nazw artykułów. */
    DATA_ENTRY_NAMES,
    /** Odczyt skanu WZ w zakupie mięsa. */
    MEAT_SCAN,
    /** Odczyt skanu WZ w weryfikacji piekarni (ilość i zwrot dopisany długopisem). */
    BAKERY_SCAN,
    /** Odczyt zdjęcia etykiety na Kartę PLU (skład, producent, przechowywanie, artykuł wagowy). */
    PLU_LABEL_SCAN,
    /** Odczyt dostawcy i numeru ze zdjęcia dokumentu dostawy (telefon magazyniera). */
    DELIVERY_DOCUMENT_SCAN,
    /** Wprowadzanie dostawy przez serwer: wielkość opakowania i artykuł dla pozycji bez EAN-u. */
    DELIVERY_ENTRY,
    /** Wybór faktury dostawy ze zdjęcia WZ, gdy dostawca ma kilka faktur z tych samych dni. */
    DELIVERY_INVOICE_PICK,
    /** Opracowanie gazetki: czy artykuł z kartoteki znaleziony po EAN-ie to towar z gazetki (porównanie nazw). */
    LEAFLET_NAME_CHECK,
    /** Asystent AI: odpowiedzi na pytania o sprzedaż, zakupy i marżę przez narzędzia aplikacji. */
    ASSISTANT,
    /** Asystent AI: wyszukiwanie w internecie (Google) i odczyt podanej strony. */
    WEB_SEARCH,
    /** Kalendarz sezonowości warzyw i owoców: rodzaje z całej gamy, ich sezon i trwałość. */
    PRODUCE_CALENDAR,
    /** Odczyt skanu formularza zamówienia garmażu z ilościami wpisanymi długopisem (MM z asystenta). */
    ORDER_FORM_SCAN,
    /** Odczyt dowolnego dokumentu dołączonego do pytania (WZ, faktura, lista): pozycje i ilości. */
    DOCUMENT_SCAN,
    /** Zapowiedzi gazetki warzyw: artykuły z PDF-a formularza IMC i nasze artykuły o tej samej nazwie. */
    PRODUCE_LEAFLET,
    /** Okazje cenowe: uzasadnienie, dlaczego na artykule można podnieść cenę albo kupić go taniej. */
    PRICE_OPPORTUNITIES,
    /** Działy na tle sklepu: dlaczego dział rośnie wyraźnie szybciej albo wolniej niż cały sklep. */
    DEPARTMENT_GROWTH,
    /** Oferty hurtowni: podrodzina towaru, którego nie ma w kartotece żadnego sklepu. */
    OFFER_NOMENCLATURE,
    /** Raport anomalii inwentaryzacji: marki i artykuły z różnicami, co się stało i co sprawdzić. */
    STOCKTAKE_ANOMALIES
}
