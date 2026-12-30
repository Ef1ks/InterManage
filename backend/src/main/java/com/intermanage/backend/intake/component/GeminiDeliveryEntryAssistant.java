package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * {@link DeliveryEntryAssistant} mocnym modelem ({@code AiModels}), bo dostawa wprowadza się bez człowieka; odpowiedź
 * w JSON-ie ze schematem.
 */
@Component
public class GeminiDeliveryEntryAssistant implements DeliveryEntryAssistant {

    static final String PACK_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę. Pozycje są w jednostce innej niż sztuka i kilogram
            (opakowanie zbiorcze, display, karton, zgrzewka). Dla każdej podaj packSize: ile sztuk sprzedawanych
            klientowi jest w tej jednostce. Wskazówki: liczba w nazwie (np. "12x", "x24", "a'6"), cena faktury
            podzielona przez ostatnią cenę zakupu sztuki z kartoteki (catalogPurchase), nazwa z kartoteki.
            quantity to ilość tych opakowań na fakturze: liczba w nazwie równa quantity to liczba opakowań, nie
            sztuki w opakowaniu, i nie mnożysz przez nią. Zapis "10/8" to zwykle karton 10 opakowań po 8 sztuk
            w środku: klient kupuje całe opakowanie, więc przy jednostce opk packSize 1 (np. petardy, "M33 10/8").
            Gdy jednostka to już sztuka, podaj 1. Gdy nie jesteś pewny, pomiń pozycję. Nie zgaduj.""";
    static final String LINK_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę. Pozycje nie mają kodu EAN (code to kod dostawcy albo
            nazwa). Dla każdej wybierz z listy candidates artykuł z kartoteki sklepu, który jest DOKŁADNIE tym towarem
            (ten sam rodzaj, smak, wariant i gramatura; marka, gdy faktura ją podaje). Kartoteka skraca nazwy
            ("ZUREK DOM. 0,5L" to "Żurek Domowy 500 ml"), a 500 ml = 0,5 L. Pole source mówi, skąd kandydat:
            "elsewhere" = ten sam kod tego dostawcy jest przypięty do tego artykułu w innym sklepie firmy (mocna
            wskazówka), "supplier" = artykuł z asortymentu tego dostawcy (kupowany od niego albo z nim w kartotece),
            "name" = tylko podobna nazwa. Pomocą jest też cena zakupu purchasePrice podobna do unitNet, ale towar
            z dopiskiem "Przecena" albo "Termin <data>" to przecena krótkiego terminu: jego unitNet bywa kilka razy
            niższy, więc wtedy ceny nie porównuj, dopiski pomiń i wybieraj po nazwie. Gdy żaden
            kandydat nie jest na pewno tym towarem, pomiń pozycję: wtedy wybierze człowiek. Pomyłka kosztuje więcej
            niż brak odpowiedzi.""";
    static final String SAME_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę. Pozycje mają kod EAN (code), którego nie ma w kartotece
            sklepu. Zwykle to nowy towar, ale bywa, że producent zmienił kod albo opakowanie ma inny kod, a towar jest już
            w kartotece. Dla każdej pozycji wybierz z listy candidates artykuł, który jest DOKŁADNIE tym samym towarem
            (ta sama marka, rodzaj, smak, wariant i gramatura; podobna cena zakupu purchasePrice do unitNet). Inny smak,
            inna gramatura, inny wariant albo wielopak zamiast sztuki to NIE jest ten sam towar. Inna postać albo
            opakowanie to też INNY towar, nawet przy tej samej marce, smaku, gramaturze i cenie: ser w plastrach,
            w kubku, w kostce, tarty i do smarowania to różne artykuły, tak samo puszka, butelka, słoik i saszetka.
            Postać bywa w skrócie: "PLS", "PL", "PLAST" = plastry, "KUB" = kubek, "KOST" = kostka, "BUT" = butelka,
            "PUSZ" = puszka. Gdy postać podaje tylko jedna z nazw (na fakturze albo w kartotece), a taki towar bywa
            w kilku postaciach, nie masz pewności: pomiń pozycję. Wyjątek: pozycja
            z packOf to zestaw (karton) packOf jednakowych opakowań, a unitNet to cena jednego; gdy jedno takie
            opakowanie to dokładnie artykuł z kartoteki (np. "Zestaw promo (3 op.) Jaja przep. ZŁOTY PTAK" to 3 razy
            "JAJA PRZEPIORCZE 18SZT"), wybierz ten artykuł. Gdy nie masz pewności, pomiń pozycję: wtedy powstanie nowy
            artykuł. Pomyłka kosztuje więcej niż brak odpowiedzi.""";
    static final String CHECK_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę dostawcy (supplier). Każda pozycja ma artykuł z kartoteki
            sklepu znaleziony po kodzie z faktury (code: EAN, kod wagi z nazwy albo kod dostawcy przypięty wcześniej).
            Bywa, że kod wskazuje zupełnie inny towar: kod wagi 2… dostawcy to w sklepie inny artykuł, literówka
            w kodzie, złe przypięcie. Dla każdej pozycji podaj same=false TYLKO, gdy artykuł z kartoteki (catalogName,
            catalogBrand, catalogGroup = podrodzina) to wyraźnie INNY RODZAJ towaru niż invoiceName (np. "OGONY WP"
            kontra "PANIX PIWOSZKI RYBNE", chipsy kontra płyn do naczyń) albo towar, którego ten dostawca na pewno nie
            sprzedaje (zakłady mięsne a kosmetyk). Skróty nazw, inna kolejność słów, inna gramatura, smak, wariant albo
            marka tego samego rodzaju towaru to same=true. Przy same=false w reason krótko po polsku, czym się różnią
            (np. "na fakturze ogony wieprzowe, w kartotece przekąska rybna"). Gdy nie masz pewności, same=true.""";

    static final String SUBFAMILY_INSTRUCTION = """
            Sklep spożywczy Intermarché zakłada nowy artykuł z faktury dostawcy (supplier). Pierwsze rozpoznanie dało
            kilka możliwych podrodzin nomenklatury sklepu (options), żadnej pewnej. Dla każdej pozycji wybierz jedną
            podrodzinę, do której ten towar należy w tym sklepie. Masz: nazwę z faktury (invoiceName), proponowaną
            nazwę i markę, EAN, jednostkę i cenę zakupu sztuki netto (unitNet). Każda opcja ma ścieżkę nomenklatury
            (rejon > rodzina > podrodzina), źródła propozycji (MODEL = pierwsze zapytanie, NAMES = podobne nazwy
            w kartotece, PRODUCER = inne produkty tego producenta po prefiksie EAN), liczbę artykułów tego dostawcy
            w tej podrodzinie i przykładowe artykuły z kartoteki z ceną zakupu i sprzedaży. Decyduje rodzaj towaru
            (czym jest i gdzie stoi w sklepie), potem to, gdzie sklep trzyma podobne artykuły (przykłady) i ten sam
            producent; cena pomaga odróżnić np. wersję premium, ekologiczną czy zestaw. W reason krótko po polsku
            napisz, dlaczego ta podrodzina, a nie pozostałe. Gdy dwie opcje pasują tak samo albo żadna nie pasuje,
            pomiń pozycję: wybierze człowiek. Pomyłka kosztuje więcej niż brak odpowiedzi.""";

    static final String KITCHEN_INSTRUCTION = """
            Supermarket Intermarché kupuje od dostawcy (supplier) towar na półkę, a także produkty na własną kuchnię,
            która robi z nich dania gotowe. Dostajesz listę artykułów, które sklep kupuje od tego dostawcy na kuchnię
            (kitchen), i nowe pozycje z faktury (items). Zwróć tylko te pozycje, które są na kuchnię. Wskazują na to:
            ten sam rodzaj produktu co na liście kitchen, opakowanie gastronomiczne (np. przyprawa, sos, ketchup,
            olej, warzywa mrożone od kilku kilogramów albo litrów), składnik do gotowania w ilości, jakiej klient nie
            kupuje. Duże opakowanie samo nie przesądza, a małe nie wyklucza, gdy taki produkt jest na liście. Towar
            detaliczny (lody, frytki 450 g, pierogi, gotowe dania w opakowaniu dla klienta) pomiń. W reason napisz
            krótko po polsku, co o tym zdecydowało. Gdy nie masz pewności, pomiń pozycję: wybierze człowiek.""";

    private static final Map<String, Object> INTEGER = Map.of("type", "INTEGER");
    private static final Map<String, Object> STRING = Map.of("type", "STRING");

    private final GeminiJsonClient gemini;

    public GeminiDeliveryEntryAssistant(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Map<Integer, Integer> packSizes(List<PackQuestion> questions) {
        if (questions.isEmpty()) {
            return Map.of();
        }
        StringBuilder text = new StringBuilder();
        for (PackQuestion q : questions) {
            text.append("no=").append(q.no()).append("; invoiceName=").append(q.invoiceName())
                    .append("; invoiceUnit=").append(q.invoiceUnit()).append("; quantity=").append(plain(q.quantity()))
                    .append("; unitNet=").append(plain(q.unitNet()))
                    .append("; catalogName=").append(q.catalogName() == null ? "" : q.catalogName())
                    .append("; catalogPurchase=").append(plain(q.catalogPurchase())).append('\n');
        }
        JsonNode node = gemini.generate(AiFeature.DELIVERY_ENTRY, body(PACK_INSTRUCTION, text.toString(),
                Map.of("no", INTEGER, "packSize", INTEGER)));
        Set<Integer> asked = new HashSet<>(questions.stream().map(PackQuestion::no).toList());
        Map<Integer, Integer> result = new HashMap<>();
        for (JsonNode item : node.path("items")) {
            int no = item.path("no").asInt(-1);
            int pack = item.path("packSize").asInt(0);
            if (asked.contains(no) && pack >= 1 && pack <= 1000) {
                result.put(no, pack);
            }
        }
        return result;
    }

    @Override
    public Map<Integer, String> pickProducts(List<LinkQuestion> questions) {
        return choose(LINK_INSTRUCTION, questions);
    }

    private Map<Integer, String> choose(String instruction, List<LinkQuestion> questions) {
        if (questions.isEmpty()) {
            return Map.of();
        }
        StringBuilder text = new StringBuilder();
        for (LinkQuestion q : questions) {
            text.append("no=").append(q.no()).append("; invoiceName=").append(q.invoiceName())
                    .append("; code=").append(q.code() == null ? "" : q.code())
                    .append("; unitNet=").append(plain(q.unitNet()));
            if (q.pack() != null && q.pack() > 1) {
                text.append("; packOf=").append(q.pack());
            }
            text.append("\n  candidates:\n");
            for (Candidate c : q.candidates()) {
                text.append("  - itm8=").append(c.itm8()).append("; name=").append(c.name())
                        .append("; brand=").append(c.brand() == null ? "" : c.brand())
                        .append("; purchasePrice=").append(plain(c.purchasePrice()));
                if (c.source() != null) {
                    text.append("; source=").append(c.source());
                }
                text.append('\n');
            }
        }
        JsonNode node = gemini.generate(AiFeature.DELIVERY_ENTRY, body(instruction, text.toString(),
                Map.of("no", INTEGER, "itm8", STRING)));
        Map<Integer, Set<String>> allowed = new HashMap<>();
        questions.forEach(q -> allowed.put(q.no(),
                new HashSet<>(q.candidates().stream().map(Candidate::itm8).toList())));
        Map<Integer, String> result = new HashMap<>();
        for (JsonNode item : node.path("items")) {
            int no = item.path("no").asInt(-1);
            String itm8 = item.path("itm8").isString() ? item.path("itm8").asString().strip() : "";
            if (allowed.getOrDefault(no, Set.of()).contains(itm8)) {
                result.put(no, itm8);
            }
        }
        return result;
    }

    @Override
    public Map<Integer, String> sameProducts(List<LinkQuestion> questions) {
        return choose(SAME_INSTRUCTION, questions);
    }

    @Override
    public Map<Integer, String> mismatches(String supplierName, List<CheckQuestion> questions) {
        if (questions.isEmpty()) {
            return Map.of();
        }
        StringBuilder text = new StringBuilder("supplier=").append(supplierName == null ? "" : supplierName)
                .append('\n');
        for (CheckQuestion q : questions) {
            text.append("no=").append(q.no()).append("; invoiceName=").append(q.invoiceName())
                    .append("; code=").append(q.code() == null ? "" : q.code())
                    .append("; catalogName=").append(q.catalogName())
                    .append("; catalogBrand=").append(q.catalogBrand() == null ? "" : q.catalogBrand())
                    .append("; catalogGroup=").append(q.catalogGroup() == null ? "" : q.catalogGroup()).append('\n');
        }
        JsonNode node = gemini.generate(AiFeature.DELIVERY_ENTRY, body(CHECK_INSTRUCTION, text.toString(),
                Map.of("no", INTEGER, "same", Map.of("type", "BOOLEAN"), "reason", STRING)));
        Set<Integer> asked = new HashSet<>(questions.stream().map(CheckQuestion::no).toList());
        Map<Integer, String> result = new HashMap<>();
        for (JsonNode item : node.path("items")) {
            int no = item.path("no").asInt(-1);
            if (asked.contains(no) && item.path("same").isBoolean() && !item.path("same").asBoolean()) {
                String reason = item.path("reason").isString() ? item.path("reason").asString().strip() : "";
                result.put(no, reason.length() > 160 ? reason.substring(0, 160) : reason);
            }
        }
        return result;
    }

    @Override
    public Map<Integer, SubfamilyChoice> subfamilies(String supplierName, List<SubfamilyQuestion> questions) {
        if (questions.isEmpty()) {
            return Map.of();
        }
        StringBuilder text = new StringBuilder("supplier=").append(supplierName == null ? "" : supplierName)
                .append('\n');
        for (SubfamilyQuestion q : questions) {
            text.append("no=").append(q.no()).append("; invoiceName=").append(q.invoiceName())
                    .append("; name=").append(q.name() == null ? "" : q.name())
                    .append("; brand=").append(q.brand() == null ? "" : q.brand())
                    .append("; ean=").append(q.ean() == null ? "" : q.ean())
                    .append("; invoiceUnit=").append(q.invoiceUnit() == null ? "" : q.invoiceUnit())
                    .append("; unitNet=").append(plain(q.unitNet())).append("\n  options:\n");
            for (SubfamilyOption o : q.options()) {
                text.append("  - code=").append(o.code()).append("; path=").append(o.path())
                        .append("; sources=").append(String.join(",", o.sources()))
                        .append("; supplierArticles=").append(o.supplierArticles()).append('\n');
                o.examples().forEach(example -> text.append("      * ").append(example).append('\n'));
            }
        }
        JsonNode node = gemini.generate(AiFeature.DELIVERY_ENTRY, body(SUBFAMILY_INSTRUCTION, text.toString(),
                Map.of("no", INTEGER, "code", STRING, "reason", STRING), "high"));
        Map<Integer, Set<String>> allowed = new HashMap<>();
        questions.forEach(q -> allowed.put(q.no(),
                new HashSet<>(q.options().stream().map(SubfamilyOption::code).toList())));
        Map<Integer, SubfamilyChoice> result = new HashMap<>();
        for (JsonNode item : node.path("items")) {
            int no = item.path("no").asInt(-1);
            String code = item.path("code").isString() ? item.path("code").asString().strip() : "";
            if (allowed.getOrDefault(no, Set.of()).contains(code)) {
                String reason = item.path("reason").isString() ? item.path("reason").asString().strip() : "";
                result.put(no, new SubfamilyChoice(code, reason.length() > 200 ? reason.substring(0, 200) : reason));
            }
        }
        return result;
    }

    @Override
    public Map<Integer, String> kitchen(String supplierName, List<String> examples,
            List<KitchenQuestion> questions) {
        if (questions.isEmpty() || examples.isEmpty()) {
            return Map.of();
        }
        StringBuilder text = new StringBuilder("supplier=").append(supplierName == null ? "" : supplierName)
                .append("\nkitchen:\n");
        examples.forEach(example -> text.append("- ").append(example).append('\n'));
        text.append("items:\n");
        for (KitchenQuestion q : questions) {
            text.append("no=").append(q.no()).append("; invoiceName=").append(q.invoiceName())
                    .append("; name=").append(q.name() == null ? "" : q.name())
                    .append("; invoiceUnit=").append(q.invoiceUnit() == null ? "" : q.invoiceUnit())
                    .append("; unitNet=").append(plain(q.unitNet())).append('\n');
        }
        JsonNode node = gemini.generate(AiFeature.DELIVERY_ENTRY, body(KITCHEN_INSTRUCTION, text.toString(),
                Map.of("no", INTEGER, "reason", STRING)));
        Set<Integer> asked = new HashSet<>(questions.stream().map(KitchenQuestion::no).toList());
        Map<Integer, String> result = new HashMap<>();
        for (JsonNode item : node.path("items")) {
            int no = item.path("no").asInt(-1);
            if (asked.contains(no)) {
                String reason = item.path("reason").isString() ? item.path("reason").asString().strip() : "";
                result.put(no, reason.length() > 200 ? reason.substring(0, 200) : reason);
            }
        }
        return result;
    }

    private static Map<String, Object> body(String instruction, String text, Map<String, Object> itemProperties) {
        return body(instruction, text, itemProperties, "low");
    }

    private static Map<String, Object> body(String instruction, String text, Map<String, Object> itemProperties,
            String thinking) {
        Map<String, Object> schema = Map.of("type", "OBJECT", "properties", Map.of("items", Map.of(
                "type", "ARRAY", "items", Map.of("type", "OBJECT", "properties", itemProperties))));
        return Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", instruction))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", text)))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", schema,
                        "thinkingConfig", Map.of("thinkingLevel", thinking)));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }
}
