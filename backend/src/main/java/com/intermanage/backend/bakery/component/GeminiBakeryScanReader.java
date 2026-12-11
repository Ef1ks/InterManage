package com.intermanage.backend.bakery.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Odczyt WZ piekarni przez Gemini ({@code app.ai.gemini.scan-model}, jak WZ mięsa: model lite mylił odręczne dopiski
 * ze znaczkami). Na WZ jest drukowana ilość, a pracownik dopisuje długopisem przy pozycji, ile z niej wraca do
 * dostawcy; model oddaje obie liczby osobno.
 */
@Component
public class GeminiBakeryScanReader implements BakeryScanReader {

    static final String INSTRUCTION = """
            Odczytujesz zeskanowany albo sfotografowany dokument WZ piekarni (pieczywo, bułki, ciasta) dla sklepu \
            Intermarché.

            Pozycje:
            - Tylko towar. Pomiń opakowania (kosze, skrzynki, palety), kaucje i wiersze sum.
            - name: nazwa jak na dokumencie.
            - quantity: ilość wydana, wydrukowana na dokumencie (sztuki albo kg, jak w kolumnie ilości). Gdy wydruk \
            jest przekreślony i obok wpisano inną ilość wydaną, weź wpisaną i opisz to w note.
            - returnQuantity: ilość dopisana odręcznie (długopisem) przy pozycji, czyli ile tego towaru wraca do \
            dostawcy (zwrot). Bywa w osobnej kolumnie, na marginesie, ze znakiem minus albo słowem "zwrot"; podaj ją \
            bez znaku. Gdy przy pozycji nie ma dopisku z liczbą, zostaw puste. Ptaszki, kreski i podpisy to nie \
            zwrot. Gdy nie jesteś pewien, czy dopisek to zwrot, i tak go podaj, a w note napisz, co widzisz.
            - articleNo: numer artykułu z listy artykułów dostawcy, który jest tym samym towarem (gramatura musi się \
            zgadzać). Gdy żaden nie pasuje albo nie jesteś pewien, 0.

            documentNumber: numer WZ. deliveryDate: data wydania albo dostawy w formacie RRRR-MM-DD (inaczej puste).""";

    private static final Map<String, Object> STRING = Map.of("type", "STRING");
    private static final Map<String, Object> NUMBER = Map.of("type", "NUMBER");

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "documentNumber", STRING,
                    "deliveryDate", STRING,
                    "lines", Map.of("type", "ARRAY", "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "name", STRING,
                                    "quantity", NUMBER,
                                    "returnQuantity", NUMBER,
                                    "note", STRING,
                                    "articleNo", Map.of("type", "INTEGER")),
                            "required", List.of("name", "articleNo")))),
            "required", List.of("documentNumber", "lines"));

    private final GeminiJsonClient gemini;
    private final String model;

    public GeminiBakeryScanReader(GeminiJsonClient gemini, @Value("${app.ai.gemini.scan-model}") String model) {
        this.gemini = gemini;
        this.model = model;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Reading read(byte[] content, String contentType, List<String> articles) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("text", "Artykuły dostawcy z kartoteki sklepu (numer | nazwa):\n" + numbered(articles)),
                        Map.of("inline_data", Map.of("mime_type", contentType,
                                "data", Base64.getEncoder().encodeToString(content))),
                        Map.of("text", "Odczytaj ten dokument.")))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
        try {
            return reading(gemini.generate(model, AiFeature.BAKERY_SCAN, body));
        } catch (GeminiJsonClient.Unavailable e) {
            throw new Unavailable(e.getMessage());
        }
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
