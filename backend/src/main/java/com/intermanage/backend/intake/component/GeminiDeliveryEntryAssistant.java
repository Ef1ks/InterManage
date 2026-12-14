package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/** {@link DeliveryEntryAssistant} małym modelem ({@code app.ai.gemini.model}), odpowiedź w JSON-ie ze schematem. */
@Component
public class GeminiDeliveryEntryAssistant implements DeliveryEntryAssistant {

    static final String PACK_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę. Pozycje są w jednostce innej niż sztuka i kilogram
            (opakowanie zbiorcze, display, karton, zgrzewka). Dla każdej podaj packSize: ile sztuk sprzedawanych
            klientowi jest w tej jednostce. Wskazówki: liczba w nazwie (np. "12x", "x24", "a'6"), cena faktury
            podzielona przez ostatnią cenę zakupu sztuki z kartoteki (catalogPurchase), nazwa z kartoteki.
            quantity to ilość tych opakowań na fakturze: liczba w nazwie równa quantity to liczba opakowań, nie
            sztuki w opakowaniu, i nie mnożysz przez nią (np. "M33 10/8" przy quantity=10 to packSize 8, nie 80).
            Gdy jednostka to już sztuka, podaj 1. Gdy nie jesteś pewny, pomiń pozycję. Nie zgaduj.""";
    static final String LINK_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę. Pozycje nie mają kodu EAN (code to kod dostawcy albo
            nazwa). Dla każdej wybierz z listy candidates artykuł z kartoteki sklepu, który jest DOKŁADNIE tym towarem
            (ten sam rodzaj, smak, wariant i gramatura; marka, gdy faktura ją podaje). Kartoteka skraca nazwy
            ("ZUREK DOM. 0,5L" to "Żurek Domowy 500 ml"), a 500 ml = 0,5 L. Pole source mówi, skąd kandydat:
            "elsewhere" = ten sam kod tego dostawcy jest przypięty do tego artykułu w innym sklepie firmy (mocna
            wskazówka), "supplier" = artykuł z asortymentu tego dostawcy (kupowany od niego albo z nim w kartotece),
            "name" = tylko podobna nazwa. Pomocą jest też cena zakupu purchasePrice podobna do unitNet. Gdy żaden
            kandydat nie jest na pewno tym towarem, pomiń pozycję: wtedy wybierze człowiek. Pomyłka kosztuje więcej
            niż brak odpowiedzi.""";
    static final String SAME_INSTRUCTION = """
            Sklep spożywczy Intermarché wprowadza fakturę. Pozycje mają kod EAN (code), którego nie ma w kartotece
            sklepu. Zwykle to nowy towar, ale bywa, że producent zmienił kod albo opakowanie ma inny kod, a towar jest już
            w kartotece. Dla każdej pozycji wybierz z listy candidates artykuł, który jest DOKŁADNIE tym samym towarem
            (ta sama marka, rodzaj, smak, wariant i gramatura; podobna cena zakupu purchasePrice do unitNet). Inny smak,
            inna gramatura, inny wariant albo wielopak zamiast sztuki to NIE jest ten sam towar. Gdy nie masz pewności,
            pomiń pozycję: wtedy powstanie nowy artykuł. Pomyłka kosztuje więcej niż brak odpowiedzi.""";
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

    private static final Map<String, Object> INTEGER = Map.of("type", "INTEGER");
    private static final Map<String, Object> STRING = Map.of("type", "STRING");

    private final GeminiJsonClient gemini;
    private final String model;

    public GeminiDeliveryEntryAssistant(GeminiJsonClient gemini, @Value("${app.ai.gemini.model}") String model) {
        this.gemini = gemini;
        this.model = model;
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
        JsonNode node = gemini.generate(model, AiFeature.DELIVERY_ENTRY, body(PACK_INSTRUCTION, text.toString(),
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
                    .append("; unitNet=").append(plain(q.unitNet())).append("\n  candidates:\n");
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
        JsonNode node = gemini.generate(model, AiFeature.DELIVERY_ENTRY, body(instruction, text.toString(),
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
        JsonNode node = gemini.generate(model, AiFeature.DELIVERY_ENTRY, body(CHECK_INSTRUCTION, text.toString(),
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

    private static Map<String, Object> body(String instruction, String text, Map<String, Object> itemProperties) {
        Map<String, Object> schema = Map.of("type", "OBJECT", "properties", Map.of("items", Map.of(
                "type", "ARRAY", "items", Map.of("type", "OBJECT", "properties", itemProperties))));
        return Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", instruction))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", text)))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", schema,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }
}
