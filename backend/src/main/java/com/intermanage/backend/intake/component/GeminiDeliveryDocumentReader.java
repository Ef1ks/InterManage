package com.intermanage.backend.intake.component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Odczyt dokumentu dostawy małym modelem ({@code app.ai.gemini.model}): tylko sprzedawca, numer i data, bez pozycji,
 * żeby zdjęcie z telefonu kosztowało jak najmniej. Dostawcę z listy wskazuje potem kod po NIP-ie.
 */
@Component
public class GeminiDeliveryDocumentReader implements DeliveryDocumentReader {

    static final String INSTRUCTION = """
            Odczytujesz zdjęcie dokumentu, z którym towar przyjechał do sklepu Intermarché (WZ, faktura, list przewozowy).
            Sklep jest NABYWCĄ (odbiorcą), więc jego danych nie podawaj.
            - sellerNip: NIP sprzedawcy (dostawcy, wystawcy dokumentu), same cyfry. Pusty, gdy go nie widać.
            - sellerName: nazwa sprzedawcy, krótko, bez adresu.
            - documentNumber: numer dokumentu dokładnie jak na zdjęciu.
            - documentDate: data wystawienia w formacie RRRR-MM-DD.
            Gdy czegoś nie widać albo nie jesteś pewny, zostaw pole puste. Nie zgaduj.""";

    private static final Map<String, Object> STRING = Map.of("type", "STRING");
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "sellerNip", STRING,
                    "sellerName", STRING,
                    "documentNumber", STRING,
                    "documentDate", STRING));

    private final GeminiJsonClient gemini;
    private final String model;

    public GeminiDeliveryDocumentReader(GeminiJsonClient gemini, @Value("${app.ai.gemini.model}") String model) {
        this.gemini = gemini;
        this.model = model;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Reading read(byte[] content, String contentType) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("inline_data", Map.of("mime_type", contentType,
                                "data", Base64.getEncoder().encodeToString(content))),
                        Map.of("text", "Odczytaj sprzedawcę i numer tego dokumentu.")))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
        return reading(gemini.generate(model, AiFeature.DELIVERY_DOCUMENT_SCAN, body));
    }

    static Reading reading(JsonNode node) {
        String nip = text(node, "sellerNip");
        String digits = nip == null ? null : nip.replaceAll("\\D", "");
        return new Reading(digits != null && digits.length() == 10 ? digits : null, text(node, "sellerName"),
                text(node, "documentNumber"), date(text(node, "documentDate")));
    }

    private static LocalDate date(String value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }
}
