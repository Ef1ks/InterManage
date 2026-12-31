package com.intermanage.backend.stocktake.component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;
import com.intermanage.backend.stocktake.dto.AnomalyType;

import tools.jackson.databind.JsonNode;

/**
 * Raport anomalii przez Gemini. Polecenie ({@code ai/stocktake-anomalies.txt}) sprawdzone na trzech prawdziwych
 * arkuszach 10023: po każdej zmianie trzeba je na nich puścić jeszcze raz.
 */
@Component
public class GeminiAnomalyModel implements AnomalyModel {

    private static final String RULES = rules();
    private static final String SHORTAGE = "BRAKI";
    private static final Map<String, Object> TEXT = Map.of("type", "STRING");
    private static final Map<String, Object> SCHEMA = schema();

    private final GeminiJsonClient gemini;

    public GeminiAnomalyModel(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Answer describe(String facts) {
        JsonNode answer = gemini.generate(AiFeature.STOCKTAKE_ANOMALIES, Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", RULES))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", facts)))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low"))));
        return new Answer(findings(answer.path("marki")), findings(answer.path("artykuly")),
                text(answer.path("podsumowanie")));
    }

    private static List<Finding> findings(JsonNode list) {
        List<Finding> found = new ArrayList<>();
        for (JsonNode one : list) {
            List<String> articles = new ArrayList<>();
            one.path("artykuly").forEach(number -> articles.add(text(number)));
            found.add(new Finding(text(one.path("marka")), SHORTAGE.equals(text(one.path("strona"))), articles,
                    text(one.path("typ")), text(one.path("co_sie_stalo")), text(one.path("sprawdz"))));
        }
        return found;
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString().replaceAll("\\s+", " ").strip() : "";
    }

    private static Map<String, Object> schema() {
        Map<String, Object> numbers = Map.of("type", "ARRAY", "items", TEXT);
        Map<String, Object> type = Map.of("type", "STRING", "enum",
                Arrays.stream(AnomalyType.values()).map(AnomalyType::code).toList());
        Map<String, Object> confidence = Map.of("type", "STRING", "enum", List.of("wysoka", "średnia", "niska"));
        Map<String, Object> brand = Map.of("type", "OBJECT", "properties", Map.of(
                "marka", TEXT, "strona", Map.of("type", "STRING", "enum", List.of(SHORTAGE, "NADWYZKI")),
                "artykuly", numbers, "typ", type, "co_sie_stalo", TEXT, "pewnosc", confidence, "sprawdz", TEXT),
                "required", List.of("marka", "strona", "artykuly", "typ", "co_sie_stalo", "pewnosc", "sprawdz"));
        Map<String, Object> article = Map.of("type", "OBJECT", "properties", Map.of(
                "artykuly", numbers, "typ", type, "co_sie_stalo", TEXT, "pewnosc", confidence, "sprawdz", TEXT),
                "required", List.of("artykuly", "typ", "co_sie_stalo", "pewnosc", "sprawdz"));
        return Map.of("type", "OBJECT", "properties", Map.of(
                "marki", Map.of("type", "ARRAY", "items", brand),
                "artykuly", Map.of("type", "ARRAY", "items", article),
                "podsumowanie", TEXT),
                "required", List.of("marki", "artykuly", "podsumowanie"));
    }

    private static String rules() {
        try (InputStream in = new ClassPathResource("ai/stocktake-anomalies.txt").getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
