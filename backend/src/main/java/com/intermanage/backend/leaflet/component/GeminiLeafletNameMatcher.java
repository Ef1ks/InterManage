package com.intermanage.backend.leaflet.component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Porównanie nazw z gazetki z kartoteką przez Gemini ({@code app.ai.gemini.scan-model}): pary jako zwykły tekst
 * z numerami, odpowiedź to lista werdyktów z numerem pary. Para bez werdyktu w odpowiedzi to błąd modelu.
 */
@Component
public class GeminiLeafletNameMatcher implements LeafletNameMatcher {

    static final String INSTRUCTION = """
            Sprawdzasz gazetkę promocyjną supermarketu Intermarché. Każda para to: A = nazwa i marka produktu z gazetki,
            B = nazwa i marka artykułu z kartoteki sklepu (program Mercalys), znalezionego po kodzie EAN z gazetki.
            Ustal, czy B to ten sam towar co A, czyli czy pod promocją z gazetki nie wisi inny artykuł.
            Nazwy w obu miejscach są skracane i pisane różnie: wielkie litery, skróty (CZEK. = czekoladowy,
            MLEK. = mleczny, SER.ZOLT. = ser żółty, SZT = sztuki), brak polskich znaków, inna kolejność słów,
            marka w nazwie albo osobno, gramatura zapisana inaczej (1KG = 1000G, 0,5L = 500ML). To NIE są różnice.
            Gazetka często podaje ogólnie „różne rodzaje”, „różne smaki”, „wybrane”, zakres gramatur („130-150g”)
            albo kilka wariantów naraz; artykuł B pasujący do jednego z nich jest zgodny.
            Różnica (matches = false) to: inny rodzaj towaru (np. jogurt kontra ser, szampon kontra odżywka),
            inna marka, inny smak albo wariant wykluczony przez nazwę z gazetki, inna gramatura lub pojemność spoza
            podanej w gazetce, inna liczba sztuk w opakowaniu (wielopak kontra pojedyncza sztuka).
            Gdy nazwa A jest zbyt ogólna, żeby rozstrzygnąć, a nic jej nie przeczy, uznaj zgodność.
            Dla każdej pary podaj:
            - no: numer pary,
            - matches: true albo false,
            - reason: przy false jedno krótkie zdanie po polsku, co się nie zgadza (np. "inna gramatura: 400 g
              zamiast 250 g", "inna marka: Danone zamiast Zott", "w gazetce szampon, w kartotece odżywka");
              przy true pusty tekst.""";

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("pairs", Map.of(
                    "type", "ARRAY",
                    "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "no", Map.of("type", "INTEGER"),
                                    "matches", Map.of("type", "BOOLEAN"),
                                    "reason", Map.of("type", "STRING")),
                            "required", List.of("no", "matches", "reason")))),
            "required", List.of("pairs"));

    private final GeminiJsonClient gemini;
    private final String model;

    public GeminiLeafletNameMatcher(GeminiJsonClient gemini, @Value("${app.ai.gemini.scan-model}") String model) {
        this.gemini = gemini;
        this.model = model;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public List<Verdict> compare(List<Pair> pairs) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", describe(pairs))))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
        return verdicts(gemini.generate(model, AiFeature.LEAFLET_NAME_CHECK, body), pairs.size());
    }

    static String describe(List<Pair> pairs) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pairs.size(); i++) {
            Pair pair = pairs.get(i);
            text.append(i + 1).append(". A: ").append(pair.leaflet()).append(" | B: ").append(pair.catalog())
                    .append('\n');
        }
        return text.toString();
    }

    static List<Verdict> verdicts(JsonNode node, int count) {
        Verdict[] verdicts = new Verdict[count];
        for (JsonNode item : node.path("pairs")) {
            int no = item.path("no").asInt(0);
            if (no >= 1 && no <= count) {
                String reason = item.path("reason").isString() ? item.path("reason").asString().strip() : "";
                verdicts[no - 1] = new Verdict(item.path("matches").asBoolean(true),
                        reason.isEmpty() ? null : abbreviate(reason));
            }
        }
        List<Verdict> result = new ArrayList<>(count);
        for (Verdict verdict : verdicts) {
            if (verdict == null) {
                throw new GeminiJsonClient.Unavailable("Model nie ocenił wszystkich pozycji gazetki");
            }
            result.add(verdict);
        }
        return result;
    }

    private static String abbreviate(String text) {
        return text.length() > 300 ? text.substring(0, 299) + "…" : text;
    }
}
