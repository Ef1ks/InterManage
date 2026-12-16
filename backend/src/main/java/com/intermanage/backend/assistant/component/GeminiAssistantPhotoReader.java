package com.intermanage.backend.assistant.component;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/** Odczyt zdjęć produktów przez Gemini, zużycie jak rozmowa ({@link AiFeature#ASSISTANT}). */
@Component
public class GeminiAssistantPhotoReader implements AssistantPhotoReader {

    private static final String INSTRUCTION = """
            Odczytujesz zdjęcia zrobione w supermarkecie, zwykle opakowanie produktu z kodem kreskowym. Dla każdego \
            zdjęcia, w tej samej kolejności, zwróć jeden element listy photos:
            - brand: marka z opakowania (logo), np. "Jogobella".
            - name: nazwa i rodzaj towaru, np. "jogurt owocowy".
            - variant: smak, zapach, kolor albo inna odmiana, np. "truskawka".
            - size: gramatura, pojemność albo liczba sztuk, np. "150 g".
            - other: inny tekst ważny do rozpoznania towaru (producent, cena z etykiety półkowej, ITM8), krótko. \
            Gdy to nie jest produkt, opisz tu jednym zdaniem, co widać.
            - barcodes: cyfry każdego kodu kreskowego, przepisane z cyfr pod kreskami, bez spacji. Przepisuj tylko \
            cyfry, które dobrze widać; nieczytelnego kodu nie podawaj.
            Czego na zdjęciu nie widać, zostaw puste. Niczego nie wymyślaj.""";

    private static final Map<String, Object> STRING = Map.of("type", "STRING");
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("photos", Map.of("type", "ARRAY", "items", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of("brand", STRING, "name", STRING, "variant", STRING, "size", STRING,
                            "other", STRING, "barcodes", Map.of("type", "ARRAY", "items", STRING))))),
            "required", List.of("photos"));

    private final GeminiJsonClient gemini;

    public GeminiAssistantPhotoReader(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public List<Reading> read(List<Photo> photos) {
        List<Map<String, Object>> parts = new ArrayList<>();
        photos.forEach(photo -> parts.add(inline(photo)));
        parts.add(Map.of("text", "Odczytaj te zdjęcia."));
        JsonNode answer = gemini.generate(AiFeature.ASSISTANT, Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", Map.of("responseMimeType", "application/json", "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low"))));
        List<Reading> readings = new ArrayList<>();
        for (JsonNode node : answer.path("photos")) {
            List<String> barcodes = new ArrayList<>();
            for (JsonNode code : node.path("barcodes")) {
                barcodes.add(code.asString(""));
            }
            readings.add(new Reading(text(node, "brand"), text(node, "name"), text(node, "variant"),
                    text(node, "size"), text(node, "other"), barcodes));
        }
        return readings;
    }

    /** Zdjęcie jako część zapytania do modelu. */
    public static Map<String, Object> inline(Photo photo) {
        return Map.of("inline_data", Map.of("mime_type", photo.contentType(),
                "data", Base64.getEncoder().encodeToString(photo.content())));
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("").strip();
        return value.isEmpty() ? null : value;
    }
}
