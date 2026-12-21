package com.intermanage.backend.bakery.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Odczyt WZ piekarni przez Gemini (mocny model, jak WZ mięsa: model lite mylił odręczne dopiski
 * ze znaczkami). Na WZ jest drukowana ilość, a pracownik dopisuje długopisem przy pozycji, ile z niej wraca do
 * dostawcy; model oddaje obie liczby osobno.
 */
@Component
public class GeminiBakeryScanReader implements BakeryScanReader {

    /** Zasady pozycji, wspólne dla jednego WZ i skanu kilku WZ. */
    private static final String LINES = """
            Pozycje:
            - Tylko towar. Pomiń opakowania (kosze, skrzynki, palety), kaucje i wiersze sum.
            - name: nazwa jak na dokumencie.
            - quantity: ilość wydana, wydrukowana w kolumnie ilości wydanej (sztuki albo kg). Liczba dopisana \
            długopisem po kresce albo minusie obok wydruku (np. "20 -5", "15-6") to NIE jest nowa ilość wydana: \
            quantity zostaje wydrukowana. Inną ilość wydaną bierz tylko wtedy, gdy wydruk jest wyraźnie przekreślony \
            i wpisano nową, i opisz to w note. Kolumny "Do rozl." (ilość po zwrocie) nie bierz jako ilości wydanej.
            - returnQuantity: ile tego towaru wraca do dostawcy (zwrot), bez znaku. Gdy dokument ma wydrukowaną \
            kolumnę "Zwrot" z liczbą przy pozycji, podaj tę liczbę, a inny dopisek długopisem przy tej pozycji opisz \
            w note. Bez wydrukowanego zwrotu: liczba dopisana odręcznie przy pozycji (osobna kolumna, margines, po \
            kresce albo minusie obok ilości, słowo "zwrot"). Gdy przy pozycji nie ma liczby zwrotu, zostaw puste. \
            Ptaszki, kreski i podpisy to nie zwrot. Gdy nie jesteś pewien, czy dopisek to zwrot, i tak go podaj, \
            a w note napisz, co widzisz.
            - articleNo: numer artykułu z listy artykułów dostawcy, który jest tym samym towarem (gramatura musi się \
            zgadzać). Gdy żaden nie pasuje albo nie jesteś pewien, 0.""";

    static final String INSTRUCTION = """
            Odczytujesz zeskanowany albo sfotografowany dokument WZ piekarni (pieczywo, bułki, ciasta) dla sklepu \
            Intermarché.

            """ + LINES + """


            documentNumber: numer WZ. deliveryDate: data wydania albo dostawy w formacie RRRR-MM-DD (inaczej puste).""";

    static final String MANY_INSTRUCTION = """
            Odczytujesz skan kilku dokumentów WZ piekarni (pieczywo, bułki, ciasta) dla sklepu Intermarché, \
            zeskanowanych razem do jednego pliku. Każdy dokument ma swój numer WZ; jeden dokument może mieć kilka \
            stron, a strona bez numeru to zwykle ciąg dalszy dokumentu ze strony przed nią.

            documents: osobno każdy dokument WZ, w kolejności stron.
            - pages: numery stron pliku z tym dokumentem, od 1 (pierwsza strona pliku to 1).
            - documentNumber: numer WZ z tego dokumentu, dokładnie jak wydrukowany.
            - deliveryDate: data wydania albo dostawy w formacie RRRR-MM-DD (inaczej puste).
            - lines: pozycje tego dokumentu (tylko z jego stron).

            """ + LINES;

    private static final Map<String, Object> STRING = Map.of("type", "STRING");
    private static final Map<String, Object> NUMBER = Map.of("type", "NUMBER");

    private static final Map<String, Object> LINE_ARRAY = Map.of("type", "ARRAY", "items", Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "name", STRING,
                    "quantity", NUMBER,
                    "returnQuantity", NUMBER,
                    "note", STRING,
                    "articleNo", Map.of("type", "INTEGER")),
            "required", List.of("name", "articleNo")));

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "documentNumber", STRING,
                    "deliveryDate", STRING,
                    "lines", LINE_ARRAY),
            "required", List.of("documentNumber", "lines"));

    private static final Map<String, Object> MANY_SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("documents", Map.of("type", "ARRAY", "items", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of(
                            "pages", Map.of("type", "ARRAY", "items", Map.of("type", "INTEGER")),
                            "documentNumber", STRING,
                            "deliveryDate", STRING,
                            "lines", LINE_ARRAY),
                    "required", List.of("pages", "documentNumber", "lines")))),
            "required", List.of("documents"));

    private final GeminiJsonClient gemini;

    public GeminiBakeryScanReader(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Reading read(byte[] content, String contentType, List<String> articles) {
        return reading(generate(INSTRUCTION, SCHEMA, content, contentType, articles, "Odczytaj ten dokument."));
    }

    @Override
    public List<Document> readMany(byte[] content, String contentType, List<String> articles) {
        return documents(generate(MANY_INSTRUCTION, MANY_SCHEMA, content, contentType, articles,
                "Rozdziel ten plik na dokumenty WZ i odczytaj każdy z nich."));
    }

    private JsonNode generate(String instruction, Map<String, Object> schema, byte[] content, String contentType,
            List<String> articles, String task) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", instruction))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("text", "Artykuły dostawcy z kartoteki sklepu (numer | nazwa):\n" + numbered(articles)),
                        Map.of("inline_data", Map.of("mime_type", contentType,
                                "data", Base64.getEncoder().encodeToString(content))),
                        Map.of("text", task)))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", schema,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
        try {
            return gemini.generate(AiFeature.BAKERY_SCAN, body);
        } catch (GeminiJsonClient.Unavailable e) {
            throw new Unavailable(e.getMessage());
        }
    }

    static List<Document> documents(JsonNode node) {
        List<Document> documents = new ArrayList<>();
        for (JsonNode document : node.path("documents")) {
            List<Integer> pages = new ArrayList<>();
            for (JsonNode page : document.path("pages")) {
                if (page.isIntegralNumber() && !pages.contains(page.asInt())) {
                    pages.add(page.asInt());
                }
            }
            documents.add(new Document(pages, reading(document)));
        }
        return documents;
    }

    private static String numbered(List<String> items) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            text.append(i + 1).append(" | ").append(items.get(i)).append('\n');
        }
        return text.toString();
    }

    static Reading reading(JsonNode node) {
        List<Line> lines = new ArrayList<>();
        for (JsonNode line : node.path("lines")) {
            String name = text(line, "name");
            BigDecimal quantity = number(line, "quantity");
            BigDecimal returned = number(line, "returnQuantity");
            if (name == null || (quantity == null && returned == null)) {
                continue;
            }
            lines.add(new Line(name, quantity, returned, text(line, "note"), line.path("articleNo").asInt(0)));
        }
        return new Reading(text(node, "documentNumber"), date(node, "deliveryDate"), lines);
    }

    /** Liczba nieujemna (zwrot bywa zapisany z minusem); 0 przy zwrocie to brak dopisku. */
    private static BigDecimal number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isNumber()) {
            return null;
        }
        BigDecimal number = value.decimalValue().abs();
        return "returnQuantity".equals(field) && number.signum() == 0 ? null : number;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }

    private static LocalDate date(JsonNode node, String field) {
        String value = text(node, field);
        try {
            return value == null ? null : LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
