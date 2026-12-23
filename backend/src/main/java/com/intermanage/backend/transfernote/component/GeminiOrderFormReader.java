package com.intermanage.backend.transfernote.component;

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
 * Odczyt formularza przez Gemini. Model tylko przepisuje kartkę; zamówienie i artykuły dopasowuje program
 * ({@code TransferNoteScanService}), żeby zgadywanie nazwy nie trafiło do MM.
 */
@Component
public class GeminiOrderFormReader implements OrderFormReader {

    static final String INSTRUCTION = """
            Odczytujesz skany albo zdjęcia wydrukowanego formularza zamówienia garmażu supermarketu, na którym \
            pracownik wpisał długopisem, ile towaru wydano. Przepisujesz to, co widać, niczego nie zgadujesz.

            forms: osobno każde zamówienie. Kartki z tym samym numerem zamówienia (w nagłówku „nr” i w stopce \
            „Zamówienie nr”) to jeden formularz, także różne działy (np. garmaż i rzeźnia).
            - orderNumber: numer zamówienia, 36 znaków z myślnikami, dokładnie jak wydrukowany.
            - store: sklep zamawiający z ramki „DLA SKLEPU” (na starszych wydrukach „Sklep zamawiający”): numer i \
            nazwa. Nie myl go z dostawcą.
            - deliveryDate: dzień dostawy, RRRR-MM-DD.
            - lines: wiersze tabeli w kolejności z kartki i towary dopisane długopisem.

            Wiersz:
            - name: nazwa towaru jak na kartce.
            - ean: cyfry spod kodu kreskowego; nieczytelne zostaw puste.
            - ordered: wydrukowana liczba z kolumny „Zamówiono”; puste, gdy jej nie ma.
            - delivered: liczba wpisana DŁUGOPISEM w tym wierszu, zwykle w kolumnie „Zrealizowano”. Gdy ta kolumna \
            jest pusta, a długopisem wpisano liczbę w „Zamówiono”, weź tę. Przecinek i kropka to ułamek (1,250 = \
            1.25); „-,5” to 0.5. Gdy zamiast liczby jest ptaszek albo „ok” i jest wydrukowana ilość, delivered = \
            ordered. Kreska, „0” albo „brak” = 0. Gdy przekreślono liczbę i wpisano nową, weź nową. Nic nie wpisano: \
            zostaw puste, nie przepisuj ilości zamówionej.
            - Daty i podpisy z kolumny „Podpis / data prod.” to nie ilości.
            - handwritten: true tylko dla towaru, którego nazwę dopisano długopisem (pod tabelą, na marginesie, w \
            pustym miejscu, na odwrocie). Takie wpisy przepisz wszystkie, także gdy brakuje ilości albo nazwa jest \
            skrócona; ean podaj, gdy ktoś go dopisał.
            - unsure: true, gdy liczby albo dopisanej nazwy nie da się odczytać na pewno (np. 1 czy 7, poprawiana, \
            niewyraźny przecinek); w note napisz krótko po polsku, co jest niejasne. W pozostałych wierszach note \
            zostaw puste.
            Wierszy bez żadnego wpisu długopisem i bez wydrukowanej ilości nie wypisuj.""";

    private static final Map<String, Object> STRING = Map.of("type", "STRING");
    private static final Map<String, Object> NUMBER = Map.of("type", "NUMBER");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "BOOLEAN");

    private static final Map<String, Object> LINE = Map.of(
            "type", "OBJECT",
            "properties", Map.of("name", STRING, "ean", STRING, "ordered", NUMBER, "delivered", NUMBER,
                    "handwritten", BOOLEAN, "unsure", BOOLEAN, "note", STRING),
            "required", List.of("name", "handwritten", "unsure"));

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("forms", Map.of("type", "ARRAY", "items", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of("orderNumber", STRING, "store", STRING, "deliveryDate", STRING,
                            "lines", Map.of("type", "ARRAY", "items", LINE)),
                    "required", List.of("lines")))),
            "required", List.of("forms"));

    private final GeminiJsonClient gemini;

    public GeminiOrderFormReader(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public List<Form> read(List<Scan> scans) {
        List<Map<String, Object>> parts = new ArrayList<>();
        scans.forEach(scan -> parts.add(Map.of("inline_data", Map.of("mime_type", scan.contentType(),
                "data", Base64.getEncoder().encodeToString(scan.content())))));
        parts.add(Map.of("text", "Odczytaj wszystkie kartki."));
        return forms(gemini.generate(AiFeature.ORDER_FORM_SCAN, Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", Map.of("responseMimeType", "application/json", "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low")))));
    }

    static List<Form> forms(JsonNode answer) {
        List<Form> forms = new ArrayList<>();
        for (JsonNode form : answer.path("forms")) {
            List<Line> lines = new ArrayList<>();
            for (JsonNode line : form.path("lines")) {
                String name = text(line, "name");
                String ean = text(line, "ean");
                if (name == null && ean == null) {
                    continue;
                }
                lines.add(new Line(name, ean == null ? null : ean.replaceAll("\\D", ""), number(line, "ordered"),
                        number(line, "delivered"), line.path("handwritten").asBoolean(false),
                        line.path("unsure").asBoolean(false), text(line, "note")));
            }
            forms.add(new Form(text(form, "orderNumber"), text(form, "store"), date(form, "deliveryDate"), lines));
        }
        return forms;
    }

    private static BigDecimal number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? value.decimalValue().abs() : null;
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
