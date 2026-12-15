package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Treść zapytania do modelu. Stała część (zasady i całe drzewo nomenklatury sklepu) idzie w instrukcji systemowej, na
 * początku zapytania, żeby Gemini mógł ją buforować; zmienna część to pozycje z wskazówkami z kartoteki.
 */
public final class SuggestionPrompt {

    private SuggestionPrompt() {
    }

    /** Zasady nazwy i marki: te same w zapytaniu o podrodzinę i w osobnym zapytaniu o nazwę i markę. */
    private static final String NAME_RULES = """
            - name: nazwa artykułu dla klienta, najwyżej 30 znaków razem ze spacjami i miarą (policz je):
              * jak najbardziej czytelna: pełne słowa, skróty tylko wtedy, gdy bez nich nazwa się nie mieści;
                wtedy skracaj słowa opisowe (CZEKOLADOWY -> CZEKOL), a rodzaj towaru i wariant (smak, kolor) zostaw;
              * WIELKIE LITERY, bez kropek (ułamek z przecinkiem);
              * poprawna polska pisownia Z POLSKIMI LITERAMI (Ą Ć Ę Ł Ń Ó Ś Ź Ż), ogonki usuwamy sami;
                nigdy nie zamieniaj liter na inne: Ż to nie RZ, Ó to nie U, H to nie CH;
                słowa z faktury przepisuj litera w literę, nie poprawiaj ich i nie zgaduj innych słów;
              * bez marki i bez producenta: marka idzie tylko do pola brand i nie powtarzaj jej w nazwie,
                nazwa zaczyna się od rodzaju towaru; bez opisu kartonu (np. "/12", "8/");
                wyjątek: papierosy i wyroby tytoniowe (rodzina 3901) mają markę w nazwie, bez słowa PAPIEROSY;
              * bez słowa KAUCJA i wszystkiego o kaucji ("+KAUCJA", "KAUC"): tę informację daje pole deposit;
              * na końcu miara sprzedawanej sztuki: poniżej 1 kg gramy (250G), od 1 kg kilogramy (1KG, 1,5KG),
                poniżej 1 l mililitry (330ML, 900ML), od 1 l litry (1L, 1,5L), wielopak 5X14G;
                towar bez gramatury i pojemności bez miary.
              Przykłady: "Ferrero Ciastka Kinder DUO 150g/12" -> "CIASTKA DUO 150G";
              "Mleko UHT Wypasione o smak.trusk.200ml" -> "MLEKO UHT TRUSKAWKOWE 200ML";
              "WAFI | Krem dla kota - kurczak [5x14g]" -> "KREM DLA KOTA KURCZAK 5X14G";
              "ALE BROWAR TMAVE but 0,5l" -> "PIWO TMAVE 500ML" (marka ALE BROWAR);
              "P.Winston Blue Superline /10/ (25.50) TTT JTI" -> "WINSTON BLUE SUPERLINE" (marka WINSTON);
              "Hortex Napój Jeżyna/Limonka 0.33L Puszka KAUCJA" -> "NAPÓJ JEŻYNA-LIMONKA 330ML" (marka HORTEX);
              "Żurek śląski z chrzanem 500ml" -> "ŻUREK ŚLĄSKI Z CHRZANEM 500ML";
              "ZUREK STAROPOLSKI 450G" -> "ZUREK STAROPOLSKI 450G" (faktura bez ogonków: przepisz, nie zmieniaj liter).
            """;

    private static final String BRAND_RULES = """
            - brand: MARKA produktu, nie producent ani dystrybutor: Milka (nie Mondelez), Kinder (nie Ferrero),
              WIELKIE LITERY. Jeśli marka jest już w kartotece (podobne nazwy, ten sam producent), zapisz ją tak samo.
              Gdy marki nie da się ustalić, pusty tekst.
            """;

    private static final String RULES = """
            Zakładasz nowe artykuły w kartotece supermarketu Intermarché na podstawie pozycji z faktury dostawcy.
            Dla każdej pozycji zwróć:

            - subfamily: 6-cyfrowy kod podrodziny, wyłącznie z drzewa nomenklatury poniżej.
            - alternatives: do 4 innych prawdopodobnych podrodzin, od najbardziej prawdopodobnej (mogą być puste).
            - confidence: 0-1, jak bardzo jesteś pewien podrodziny.
              Wskazówki do podrodziny, od najmocniejszej:
              1. "ten sam producent (prefiks EAN)": inne produkty tego producenta w kartotece i ich podrodziny.
                 Producent zwykle robi jeden rodzaj towaru, ale sprawdź, czy ten produkt pasuje do tej samej grupy.
              2. "podobne nazwy w kartotece": gdzie sklep trzyma produkty o podobnej nazwie.
              Rejon 55 (kultura, rozrywka, sezony), nazwy podrodzin bywają mylące:
              * 550601 ART. BALOWE to artykuły na przyjęcia i urodziny: balony, świeczki urodzinowe, serpentyny,
                konfetti, papierowe talerze i kubki, oraz stroje karnawałowe;
              * towar na Sylwestra i Nowy Rok (rok w nazwie, np. 2027, "NOWY ROK", "HAPPY NEW YEAR", "SYLWESTER",
                seria "CELEBRATE!") idzie do 551110 FAJERWERKI, także balony, czapeczki, gwizdki i girlandy;
              * towar na Wielkanoc do 551106, na Boże Narodzenie do 551107-551109 (choinki, oświetlenie, bombki);
              * 551102 DMUCHAŃCE to tylko towar do wody i na plażę (baseny, koła, materace, piłki plażowe),
                nigdy balony.
            """ + NAME_RULES + BRAND_RULES + """
            - unit i net_content opisują sprzedawaną sztukę, nie jednostkę z faktury:
              gramatura -> unit "kg" i net_content w kg (150 g -> 0.15), pojemność -> "L" (330 ml -> 0.33),
              wielopak -> suma (5x14 g -> 0.07), towar na wagę -> "kg" i 1, bez gramatury i pojemności -> "szt." i 1.
              Opis kartonu ("8/360 g" = karton 8 sztuk po 360 g) nie zmienia sztuki: 0.36 kg.
              Karton napojów i piwa ("12x444 ml", "6x4x0,5 L" = 6 czteropaków puszek 0,5 l): sztukę wskazuje
              ilość i cena z faktury. Ilość równa liczbie wszystkich butelek lub puszek w kartonach (albo jej
              wielokrotność) i cena jednej butelki lub puszki = pojedyncza sztuka, bez wielopaku w nazwie:
              "Piwo Crew Republic Trooper 6x4x0,5 L PUSZKA_DRS", ilość 24, cena 5,44 -> "PIWO TROOPER 500ML",
              unit "L", net_content 0.5; "RC COLA CLASSIC 12x444 ml PET DRS", ilość 12, cena 3,18 ->
              "NAPÓJ COLA CLASSIC 444ML", net_content 0.444. Wielopak w nazwie (4X500ML, net_content 2) tylko wtedy,
              gdy ilość liczy całe opakowania zbiorcze, a cena jest za całe opakowanie.
              Produkt w zalewie (ogórki, grzyby, oliwki, kukurydza, fasola, owoce w syropie, tuńczyk w oleju):
              gdy pozycja podaje kilka mas (masa netto i masa po odsączeniu), bierz NAJMNIEJSZĄ, czyli masę
              po odsączeniu, do net_content i do miary w nazwie, nigdy pojemności słoika ani masy z zalewą:
              "Ogórki konserwowe 900ml/450g" -> "OGÓRKI KONSERWOWE 450G", net_content 0.45.
            - deposit: true, gdy artykuł ma kaucję: pozycja mówi o kaucji ("KAUCJA", "+KAUCJA", "KAUC", "DRS" = system kaucyjny), to butelka
              zwrotna ("BUT ZW") albo napój w systemie kaucyjnym: butelka plastikowa do 3 l, puszka do 1 l.
              false dla reszty, także butelki bezzwrotnej ("BZ", "BEZZW"), "BEZ KAUCJI" i mleka.
            Zwróć wynik dla każdej pozycji, z jej id.

            Drzewo nomenklatury sklepu (rejon > rodzina > podrodzina):
            """;

    /**
     * Instrukcja osobnego zapytania o samą nazwę i markę: bez drzewa nomenklatury (ok. 37 tys. tokenów), więc mocny
     * model kosztuje tu ułamek pełnego zapytania. Pozycje i wskazówki są te same ({@link #prompt}).
     */
    public static final String NAMING_INSTRUCTION = """
            Nazywasz nowe artykuły w kartotece supermarketu Intermarché na podstawie pozycji z faktury dostawcy.
            Przy pozycji są podobne nazwy z kartoteki i inne produkty tego producenta: wzoruj się na pisowni marek,
            ale bierz markę tylko wtedy, gdy to ten sam producent albo marka jest w nazwie z faktury.
            Dla każdej pozycji zwróć:

            """ + NAME_RULES.replace(": tę informację daje pole deposit", "") + BRAND_RULES + """
            Zwróć wynik dla każdej pozycji, z jej id.
            """;

    /** Instrukcja do skracania nazw dłuższych niż limit ({@link #shorten}). */
    public static final String SHORTEN_INSTRUCTION = """
            Skracasz nazwy artykułów w kartotece supermarketu, które przekraczają limit długości.
            Dla każdej pozycji zwróć name: nazwę BEZ MIARY (miarę dopiszemy sami na końcu), która ma najwyżej
            podaną liczbę znaków, licząc spacje. Policz znaki przed odpowiedzią.
            - WIELKIE LITERY, bez kropek, z polskimi literami (ogonki usuwamy sami).
            - Słowa, których nie skracasz, przepisz litera w literę: nie zamieniaj Z na RZ, O na U, H na CH.
            - Zostaw rodzaj towaru i wariant (smak, kolor, odmiana), bo po nich klient rozróżnia artykuły.
            - Najpierw pomiń słowa zbędne, potem skracaj słowa opisowe i nazwy linii produktów
              (CZEKOLADOWY -> CZEKOL, TRUSKAWKOWY -> TRUSK, ATHLETES -> ATHL), bez kropek po skrótach.
            - Bez marki, producenta i słowa KAUCJA; tylko papierosy zachowują markę.
            Przykład: "ROCKY ATHLETES CREATINE MANGO" (limit 25) -> "ROCKY ATHL CREATINE MANGO".
            Zwróć wynik dla każdej pozycji, z jej id.
            """;

    /** Nazwa do skrócenia: obecna nazwa bez miary i limit znaków dla niej. */
    public record ShortenItem(String invoiceName, String name, int limit) {
    }

    /** Pozycje do skrócenia z numerami {@code id} od 0. */
    public static String shorten(List<ShortenItem> items) {
        StringBuilder text = new StringBuilder();
        for (int id = 0; id < items.size(); id++) {
            ShortenItem item = items.get(id);
            text.append("### Pozycja id=").append(id).append('\n')
                    .append("faktura: ").append(item.invoiceName()).append('\n')
                    .append("obecnie: ").append(item.name()).append(" (").append(item.name().length())
                    .append(" znaków)\n")
                    .append("limit: ").append(item.limit()).append(" znaków\n");
        }
        return text.toString();
    }

    /** Instrukcja systemowa: zasady i drzewo nomenklatury ({@code code -> name}, kody 2, 4 i 6 cyfr). */
    public static String systemInstruction(Map<String, String> nomenclature) {
        StringBuilder text = new StringBuilder(RULES);
        nomenclature.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> text
                .append("  ".repeat(entry.getKey().length() / 2 - 1))
                .append(entry.getKey()).append(' ').append(entry.getValue()).append('\n'));
        return text.toString();
    }

    /** Pozycja z wskazówkami z kartoteki; {@code producer} puste, gdy EAN nie wskazuje producenta. */
    /** {@code quantity} i {@code unitNet}: ilość i cena netto za jednostkę z faktury, puste, gdy nieznane. */
    public record Item(String invoiceName, String ean, String invoiceUnit, BigDecimal quantity, BigDecimal unitNet,
            List<ProducerGroup> producer, int producerProducts, List<Similar> similar) {
    }

    public record ProducerGroup(String subfamily, int count, List<String> examples) {
    }

    public record Similar(String name, String brand, String subfamily) {
    }

    public record Example(String invoiceName, String catalogName, String brand) {
    }

    /** Pozycje paczki z numerami {@code id} od 0, poprzedzone przykładami nazw tego dostawcy. */
    public static String prompt(String supplier, List<Example> examples, List<Item> items) {
        StringBuilder text = new StringBuilder();
        if (supplier != null && !supplier.isBlank()) {
            text.append("Dostawca: ").append(supplier.strip()).append('\n');
        }
        if (!examples.isEmpty()) {
            text.append("Jak ten dostawca nazywa artykuły, które sklep już ma (faktura -> kartoteka | marka):\n");
            examples.forEach(example -> text.append("  ").append(example.invoiceName()).append("  ->  ")
                    .append(example.catalogName()).append(" | ").append(orDash(example.brand())).append('\n'));
        }
        for (int id = 0; id < items.size(); id++) {
            Item item = items.get(id);
            text.append("\n### Pozycja id=").append(id).append('\n')
                    .append("faktura: ").append(item.invoiceName())
                    .append(" (EAN ").append(orDash(item.ean()))
                    .append(", jedn. ").append(orDash(item.invoiceUnit()))
                    .append(item.quantity() != null ? ", ilość " + plainNumber(item.quantity()) : "")
                    .append(item.unitNet() != null ? ", cena netto " + plainNumber(item.unitNet()) + " zł" : "")
                    .append(")\n");
            if (!item.producer().isEmpty()) {
                text.append("ten sam producent (prefiks EAN, ").append(item.producerProducts())
                        .append(" produktów w kartotece):\n");
                item.producer().forEach(group -> text.append("  ").append(group.subfamily()).append(" x")
                        .append(group.count())
                        .append(group.examples().isEmpty() ? "" : "  np. " + String.join("; ", group.examples()))
                        .append('\n'));
            }
            if (!item.similar().isEmpty()) {
                text.append("podobne nazwy w kartotece (nazwa | marka | podrodzina):\n");
                item.similar().forEach(similar -> text.append("  ").append(similar.name()).append(" | ")
                        .append(orDash(similar.brand())).append(" | ").append(similar.subfamily()).append('\n'));
            }
        }
        return text.toString();
    }

    private static String plainNumber(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static String orDash(String value) {
        return value == null || value.isBlank() ? "-" : value.strip();
    }
}
