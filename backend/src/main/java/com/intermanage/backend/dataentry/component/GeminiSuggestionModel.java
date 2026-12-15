package com.intermanage.backend.dataentry.component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.AiModels;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Propozycje i skracanie nazw przez Gemini ({@link GeminiJsonClient}): odpowiedź jako JSON według schematu. Model nie
 * odpowiada mimo ponowień i zapasu = {@link SuggestionModel.Unavailable}.
 */
@Component
public class GeminiSuggestionModel implements SuggestionModel {

    private final GeminiJsonClient gemini;
    private final AiModels models;
    private final String thinkingLevel;

    public GeminiSuggestionModel(GeminiJsonClient gemini, AiModels models,
            @Value("${app.ai.gemini.thinking-level}") String thinkingLevel) {
        this.gemini = gemini;
        this.models = models;
        this.thinkingLevel = thinkingLevel;
    }

    @Override
    public String name() {
        return models.of(AiFeature.DATA_ENTRY_SUGGESTIONS);
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public List<Answer> suggest(String systemInstruction, String prompt) {
        if (!available()) {
            throw new Unavailable("Brak klucza Gemini (GEMINI_API_KEY)");
        }
        return answers(generate(AiFeature.DATA_ENTRY_SUGGESTIONS, systemInstruction, prompt, SCHEMA));
    }

    @Override
    public List<Shortened> shorten(String prompt) {
        if (!available()) {
            throw new Unavailable("Brak klucza Gemini (GEMINI_API_KEY)");
        }
        List<Shortened> names = new ArrayList<>();
        for (JsonNode item : generate(AiFeature.DATA_ENTRY_NAMES, SuggestionPrompt.SHORTEN_INSTRUCTION, prompt, SHORTEN_SCHEMA)) {
            String name = text(item, "name");
            if (name != null) {
                names.add(new Shortened(item.path("id").asInt(-1), name));
            }
        }
        return names;
    }

    @Override
    public List<Naming> names(String prompt) {
        if (!available()) {
            throw new Unavailable("Brak klucza Gemini (GEMINI_API_KEY)");
        }
        List<Naming> names = new ArrayList<>();
        for (JsonNode item : generate(AiFeature.DATA_ENTRY_BRANDS, SuggestionPrompt.NAMING_INSTRUCTION, prompt,
                NAMING_SCHEMA)) {
            String name = text(item, "name");
            if (name != null) {
                names.add(new Naming(item.path("id").asInt(-1), name, text(item, "brand")));
            }
        }
        return names;
    }

    @Override
    public String namingModel() {
        return models.of(AiFeature.DATA_ENTRY_BRANDS);
    }

    /** Pozycje {@code items} z odpowiedzi JSON według {@code schema}. */
    private JsonNode generate(AiFeature feature, String systemInstruction, String prompt,
            Map<String, Object> schema) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", schema,
                        "thinkingConfig", Map.of("thinkingLevel", thinkingLevel)));
        try {
            return gemini.generate(feature, body).path("items");
        } catch (GeminiJsonClient.Unavailable e) {
            throw new Unavailable(e.getMessage(), e);
        }
    }

    private static List<Answer> answers(JsonNode items) {
        List<Answer> answers = new ArrayList<>();
        for (JsonNode item : items) {
            List<String> alternatives = new ArrayList<>();
            item.path("alternatives").forEach(code -> alternatives.add(code.asString()));
            answers.add(new Answer(item.path("id").asInt(-1), text(item, "name"), text(item, "brand"),
                    text(item, "subfamily"), alternatives,
                    item.path("confidence").isNumber() ? item.path("confidence").asDouble() : null,
                    text(item, "unit"),
                    item.path("net_content").isNumber() ? item.path("net_content").decimalValue() : null,
                    item.path("deposit").isBoolean() ? item.path("deposit").asBoolean() : null));
        }
        return answers;
    }

    private static String text(JsonNode item, String field) {
        JsonNode value = item.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("items", Map.of(
                    "type", "ARRAY",
                    "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "id", Map.of("type", "INTEGER"),
                                    "name", Map.of("type", "STRING"),
                                    "brand", Map.of("type", "STRING"),
                                    "subfamily", Map.of("type", "STRING"),
                                    "alternatives", Map.of("type", "ARRAY", "items", Map.of("type", "STRING")),
                                    "confidence", Map.of("type", "NUMBER"),
                                    "unit", Map.of("type", "STRING", "enum", List.of("kg", "L", "szt.")),
                                    "net_content", Map.of("type", "NUMBER"),
                                    "deposit", Map.of("type", "BOOLEAN")),
                            "required", List.of("id", "name", "brand", "subfamily", "alternatives", "confidence",
                                    "unit", "net_content", "deposit")))),
            "required", List.of("items"));

    private static final Map<String, Object> NAMING_SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("items", Map.of(
                    "type", "ARRAY",
                    "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "id", Map.of("type", "INTEGER"),
                                    "name", Map.of("type", "STRING"),
                                    "brand", Map.of("type", "STRING")),
                            "required", List.of("id", "name", "brand")))),
            "required", List.of("items"));

    private static final Map<String, Object> SHORTEN_SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("items", Map.of(
                    "type", "ARRAY",
                    "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "id", Map.of("type", "INTEGER"),
                                    "name", Map.of("type", "STRING")),
                            "required", List.of("id", "name")))),
            "required", List.of("items"));
}
