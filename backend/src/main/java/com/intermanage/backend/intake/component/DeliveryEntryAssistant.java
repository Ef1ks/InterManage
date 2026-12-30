package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Model językowy przy wprowadzaniu dostawy przez serwer: ile sztuk jest w opakowaniu z faktury (display, karton) i
 * który artykuł z kartoteki to pozycja faktury bez EAN-u. Oba pytania zbiorczo, jedno zapytanie na fakturę.
 */
public interface DeliveryEntryAssistant {

    boolean available();

    /**
     * Pozycja w jednostce innej niż szt i kg. {@code quantity}: ilość opakowań z faktury (liczba w nazwie równa jej
     * to nie sztuki w opakowaniu). {@code catalogPurchase}: ostatnia cena zakupu sztuki z kartoteki (pusta przy nowym
     * artykule).
     */
    record PackQuestion(int no, String invoiceName, String invoiceUnit, BigDecimal quantity, BigDecimal unitNet,
            String catalogName, BigDecimal catalogPurchase) {
    }

    /** Pozycja → sztuk w opakowaniu (1 = cena już za sztukę); brak klucza = model nie wie. */
    Map<Integer, Integer> packSizes(List<PackQuestion> questions);

    /**
     * Artykuł z kartoteki do wyboru. {@code source}: skąd się wziął (podobna nazwa, asortyment tego dostawcy, ten kod
     * przypięty w innym sklepie firmy), pusty, gdy nieznany.
     */
    record Candidate(String itm8, String name, String brand, BigDecimal purchasePrice, String source) {

        public Candidate(String itm8, String name, String brand, BigDecimal purchasePrice) {
            this(itm8, name, brand, purchasePrice, null);
        }
    }

    /**
     * {@code pack}: ile jednakowych opakowań jest w jednostce z faktury (zestaw, karton), gdy wiadomo; {@code unitNet}
     * to wtedy cena jednego.
     */
    record LinkQuestion(int no, String invoiceName, String code, BigDecimal unitNet, Integer pack,
            List<Candidate> candidates) {
    }

    /** Pozycja → ITM8 wybranego kandydata; brak klucza = żaden nie pasuje na pewno. */
    Map<Integer, String> pickProducts(List<LinkQuestion> questions);

    /**
     * Pozycja z EAN-em spoza kartoteki ({@code code} = ten EAN): czy to towar, który jest już w kartotece pod innym
     * kodem (producent zmienił kod, inny kod opakowania). Pozycja → ITM8 tego artykułu; brak klucza = nowy towar.
     */
    Map<Integer, String> sameProducts(List<LinkQuestion> questions);

    /**
     * Pozycja z artykułem z kartoteki znalezionym po kodzie z faktury ({@code code}: EAN, kod wagi z nazwy albo kod
     * przypięty do artykułu). {@code catalogGroup}: nazwa podrodziny artykułu z nomenklatury sklepu.
     */
    record CheckQuestion(int no, String invoiceName, String code, String catalogName, String catalogBrand,
            String catalogGroup) {
    }

    /**
     * Anomalie: pozycje, których artykuł z kartoteki to wyraźnie inny rodzaj towaru niż na fakturze albo towar spoza
     * asortymentu dostawcy {@code supplierName} (np. kod wagi dostawcy mięsa trafił w kartotece w przekąski rybne).
     * Pozycja → krótki powód; brak klucza = artykuł pasuje albo model nie jest pewny.
     */
    Map<Integer, String> mismatches(String supplierName, List<CheckQuestion> questions);

    /**
     * Propozycja podrodziny nowego artykułu: kod, ścieżka nomenklatury („01 DELIKATESY > 0101 … > 010101 …”), skąd
     * propozycja (MODEL, NAMES, PRODUCER), ile artykułów tego dostawcy w niej jest i przykładowe artykuły z ceną.
     */
    record SubfamilyOption(String code, String path, List<String> sources, int supplierArticles,
            List<String> examples) {
    }

    /**
     * Nowy artykuł, dla którego pierwsze zapytanie dało kilka podrodzin bez pewnej. {@code unitNet}: cena zakupu
     * sztuki (po opakowaniu zbiorczym), {@code name} i {@code brand}: propozycja nazwy i marki.
     */
    record SubfamilyQuestion(int no, String invoiceName, String ean, String invoiceUnit, BigDecimal unitNet,
            String name, String brand, List<SubfamilyOption> options) {
    }

    record SubfamilyChoice(String code, String reason) {
    }

    /**
     * Drugie zapytanie: wybór jednej z {@code options} z pełnym kontekstem. Pozycja → wybrana podrodzina (tylko kod
     * z opcji) z krótkim powodem; brak klucza = model nie jest pewny.
     */
    default Map<Integer, SubfamilyChoice> subfamilies(String supplierName, List<SubfamilyQuestion> questions) {
        return Map.of();
    }

    /** Nowy artykuł z faktury do pytania, czy to produkt na kuchnię. */
    record KitchenQuestion(int no, String invoiceName, String name, String invoiceUnit, BigDecimal unitNet) {
    }

    /**
     * Które nowe artykuły kupiono na kuchnię sklepu, a nie na sprzedaż: pozycja → krótki powód. {@code examples}: co
     * sklep kupuje na kuchnię od tego dostawcy. Brak klucza = towar na sprzedaż albo model nie jest pewny.
     */
    default Map<Integer, String> kitchen(String supplierName, List<String> examples,
            List<KitchenQuestion> questions) {
        return Map.of();
    }
}
