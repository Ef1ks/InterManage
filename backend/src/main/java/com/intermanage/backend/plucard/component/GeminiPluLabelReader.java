package com.intermanage.backend.plucard.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;
import com.intermanage.backend.plucard.entity.PluProductType;

import tools.jackson.databind.JsonNode;

/** Odczyt etykiety przez Gemini ({@code app.ai.gemini.scan-model}, jak skan WZ mięsa). */
@Component
public class GeminiPluLabelReader implements PluLabelReader {

    static final String INSTRUCTION = """
            Odczytujesz zdjęcie etykiety produktu ważonego (ser, wędlina, sałatka, ryba, garmaż) w sklepie \
            Intermarché. Na tej podstawie sklep uzupełni kartę PLU wagi.

            Teksty:
            - labelName: nazwa produktu z etykiety.
            - composition: skład (lista składników) dokładnie jak na etykiecie, z procentami i alergenami; bez \
            słowa "Skład:" na początku. Bez wartości odżywczych (idą do nutrition).
            - nutrition: wartości odżywcze z etykiety w jednej linii, bez enterów, pozycje po przecinku, np. \
            "Wartość odżywcza w 100 g: wartość energetyczna 1046 kJ/250 kcal, tłuszcz 18 g, w tym kwasy \
            tłuszczowe nasycone 7 g, węglowodany 1 g, w tym cukry 0,5 g, białko 21 g, sól 2,2 g". Z tabeli \
            bierz tylko kolumnę na 100 g (bez porcji i % RWS). Gdy ich na etykiecie nie ma, zostaw puste.
            - producer: nazwa i adres producenta (albo "Wyprodukowano dla"), krótko.
            - storage: warunki przechowywania, np. "Przechowywać w temperaturze od 0 do 6 st. C". Bez daty \
            ważności i bez "Najlepiej spożyć przed".
            - Czego na etykiecie nie widać, zostaw puste. Niczego nie wymyślaj.

            productType: CHEESE dla serów (także twarogów i serów topionych na wagę), COLD_CUT dla wędlin, \
            kiełbas, szynek, boczków, pasztetów i mięs pieczonych w plastrach, OTHER dla reszty (sałatki, ryby, \
            garmaż).

            barcodes: cyfry każdego kodu kreskowego EAN widocznego na etykiecie (zwykle są dwa, np. kod wagowy             zaczynający się od 2 z wagą albo ceną i kod producenta), przepisane z cyfr pod kreskami, bez spacji.             Przepisuj tylko cyfry, które dobrze widać; nieczytelnego kodu nie podawaj.

            Artykuł z kartoteki:
            - articleNo: numer z listy artykułów wagowych sklepu, który jest tym samym produktem. Nazwy w \
            kartotece są skrócone, bez polskich liter i często niepełne (np. "SZYNKA Z SER" na etykiecie "Szynka \
            ze szpinakiem i fetą"), więc porównuj gatunek, główny składnik, dodatki i markę.
            - Marka: w liście jest marka artykułu (zwykle producent albo marka handlowa, np. PEKPOL, \
            MIELCZAREK, "NASZ WYROB" = wyrób własny sklepu). Porównaj ją z producentem, logo i nazwą marki na \
            etykiecie: artykuł tej samej marki ma pierwszeństwo przed podobną nazwą innej marki. Gdy marka na \
            etykiecie jest inna niż w artykule, pewność najwyżej 0.6. Pusta marka w kartotece niczego nie wyklucza.
            - confidence: pewność 0..1. Powyżej 0.9 tylko, gdy żaden inny artykuł z listy nie pasuje podobnie.
            - alternatives: do 3 innych numerów z listy, które też mogą być tym produktem, najbardziej podobne \
            najpierw, z tą samą marką przed innymi markami.
            - Gdy żaden nie pasuje, articleNo = 0.""";

    private final GeminiJsonClient gemini;
    private final String model;

    public GeminiPluLabelReader(GeminiJsonClient gemini, @Value("${app.ai.gemini.scan-model}") String model) {
        this.gemini = gemini;
        this.model = model;
    }

    @Override
    public Reading read(byte[] content, String contentType, List<String> articles) {
        StringBuilder list = new StringBuilder("Artykuły wagowe sklepu (numer | nazwa | marka | nomenklatura):\n");
        for (int i = 0; i < articles.size(); i++) {
            list.append(i + 1).append(" | ").append(articles.get(i)).append('\n');
        }
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("text", list.toString()),
                        Map.of("inline_data", Map.of("mime_type", contentType,
                                "data", Base64.getEncoder().encodeToString(content))),
                        Map.of("text", "Odczytaj tę etykietę.")))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
        return reading(gemini.generate(model, AiFeature.PLU_LABEL_SCAN, body));
    }

    static Reading reading(JsonNode node) {
        PluProductType type;
        try {
            type = PluProductType.valueOf(node.path("productType").asString("OTHER"));
        } catch (IllegalArgumentException e) {
            type = PluProductType.OTHER;
        }
        List<Integer> alternatives = new ArrayList<>();
        for (JsonNode number : node.path("alternatives")) {
            if (number.isNumber() && number.asInt() > 0) {
                alternatives.add(number.asInt());
            }
        }
        List<String> barcodes = new ArrayList<>();
        for (JsonNode code : node.path("barcodes")) {
            if (code.isString() && !code.asString().isBlank()) {
                barcodes.add(code.asString().strip());
            }
        }
        BigDecimal confidence = node.path("confidence").isNumber() ? node.path("confidence").decimalValue() : null;
        return new Reading(text(node, "labelName"), text(node, "composition"), text(node, "nutrition"),
                text(node, "producer"),
                text(node, "storage"), type, node.path("articleNo").asInt(0), confidence, alternatives,
                barcodes);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }

    private static final Map<String, Object> STRING = Map.of("type", "STRING");

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "labelName", STRING,
                    "composition", STRING,
                    "nutrition", STRING,
                    "producer", STRING,
                    "storage", STRING,
                    "productType", Map.of("type", "STRING", "enum", List.of("CHEESE", "COLD_CUT", "OTHER")),
                    "articleNo", Map.of("type", "INTEGER"),
                    "confidence", Map.of("type", "NUMBER"),
                    "alternatives", Map.of("type", "ARRAY", "items", Map.of("type", "INTEGER")),
                    "barcodes", Map.of("type", "ARRAY", "items", STRING)),
            "required", List.of("labelName", "productType", "articleNo", "confidence"));
}
