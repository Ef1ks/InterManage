package com.intermanage.backend.offer.component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/** Podrodziny nowych towarów hurtowni przez Gemini (mały model): lista nazw i całe drzewo nomenklatury. */
@Component
public class GeminiOfferCategoryModel implements OfferCategoryModel {

    private static final String RULES = """
            Przypisujesz towary z oferty hurtowni do nomenklatury polskiego supermarketu Intermarché. Dostajesz
            ponumerowane nazwy towarów. Dla każdego podaj no i code: sześciocyfrowy kod podrodziny z listy niżej.
            Używaj tylko kodów sześciocyfrowych z tej listy. Patrz na to, czym towar jest, a nie na pojedyncze słowo
            (mleczko do ciała to kosmetyk, nie nabiał). Gdy żadna podrodzina nie pasuje dokładnie, wybierz najbliższą
            z właściwej rodziny. Gdy z nazwy nie da się poznać towaru, podaj pusty code. Nie pomijaj żadnego numeru.

            NOMENKLATURA (2 cyfry = rejon, 4 = rodzina, 6 = podrodzina):
            """;

    private final GeminiJsonClient gemini;

    public GeminiOfferCategoryModel(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Map<Integer, String> categorize(Map<String, String> nomenclature, List<String> names) {
        StringBuilder rules = new StringBuilder(RULES);
        nomenclature.forEach((code, name) -> rules.append(code).append(' ').append(name).append('\n'));
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            text.append(i + 1).append(". ").append(names.get(i)).append('\n');
        }
        Map<String, Object> item = Map.of("type", "OBJECT",
                "properties", Map.of("no", Map.of("type", "INTEGER"), "code", Map.of("type", "STRING")),
                "required", List.of("no", "code"));
        JsonNode answer = gemini.generate(AiFeature.OFFER_NOMENCLATURE, Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", rules.toString()))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", text.toString())))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", Map.of("type", "OBJECT",
                                "properties", Map.of("items", Map.of("type", "ARRAY", "items", item)),
                                "required", List.of("items")),
                        "thinkingConfig", Map.of("thinkingLevel", "low"))));
        Map<Integer, String> result = new HashMap<>();
        for (JsonNode one : answer.path("items")) {
            result.putIfAbsent(one.path("no").asInt(0) - 1, one.path("code").asString("").replaceAll("\\D", ""));
        }
        return result;
    }
}
