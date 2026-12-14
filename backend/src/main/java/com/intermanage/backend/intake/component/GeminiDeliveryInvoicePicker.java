package com.intermanage.backend.intake.component;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Wybór faktury dostawy przez Gemini ({@code app.ai.gemini.scan-model}, jak odczyt WZ mięsa): zdjęcie dokumentu i lista
 * faktur dostawcy z pozycjami z XML w jednym zapytaniu.
 */
@Component
public class GeminiDeliveryInvoicePicker implements DeliveryInvoicePicker {

    static final String INSTRUCTION = """
            Na zdjęciu jest dokument, z którym towar przyjechał do sklepu Intermarché (zwykle WZ, czasem faktura).
            Dostajesz listę faktur KSeF tego samego dostawcy z tych dni. Wskaż fakturę wystawioną za dostawę ze zdjęcia.
            Dostawca przywozi kilka razy w tygodniu, czasem kilka razy dziennie, a jego faktury mają podobne towary,
            więc same nazwy nie wystarczą. Porównuj po kolei:
            1. numer WZ albo zamówienia ze zdjęcia z polem "WZ" i numerem faktury,
            2. ilości pozycji (ten sam towar, ta sama ilość), liczbę pozycji i sumę, jeśli jest na zdjęciu,
            3. datę.
            Ilość na zdjęciu bywa poprawiona długopisem; ilość na fakturze może się wtedy różnić przy jednej pozycji.
            - invoice: numer "no" wybranej faktury albo 0, gdy żadna nie pasuje.
            - certain: true tylko, gdy numer WZ się zgadza albo ilości prawie wszystkich pozycji się zgadzają,
              a żadna inna faktura z listy nie pasuje równie dobrze. W każdym innym przypadku false.
            - reason: jedno krótkie zdanie po polsku, np. "WZ 14803 na fakturze, ilości zgodne" albo
              "dwie faktury mają te same ilości".""";

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "invoice", Map.of("type", "INTEGER"),
                    "certain", Map.of("type", "BOOLEAN"),
                    "reason", Map.of("type", "STRING")),
            "required", List.of("invoice", "certain", "reason"));

    private final GeminiJsonClient gemini;
    private final String model;
    private final String fallbackModel;

    public GeminiDeliveryInvoicePicker(GeminiJsonClient gemini, @Value("${app.ai.gemini.scan-model}") String model,
            @Value("${app.ai.gemini.model}") String fallbackModel) {
        this.gemini = gemini;
        this.model = model;
        this.fallbackModel = fallbackModel;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Pick pick(byte[] photo, String contentType, List<Candidate> candidates) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("inline_data", Map.of("mime_type", contentType,
                                "data", Base64.getEncoder().encodeToString(photo))),
                        Map.of("text", "Faktury dostawcy:\n" + describe(candidates))))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "medium")));
        try {
            return pick(gemini.generate(model, AiFeature.DELIVERY_INVOICE_PICK, body), candidates.size());
        } catch (GeminiJsonClient.Unavailable e) {
            // Dzienny limit modelu do zdjęć kończy się przed południem (2026-12-14: od 9:40 żadna dostawa nie
            // dostała faktury od AI), a pewny wybór i tak sprawdza numer WZ albo ilości: wtedy mały model.
            if (fallbackModel == null || fallbackModel.isBlank() || fallbackModel.equals(model)) {
                throw e;
            }
            return pick(gemini.generate(fallbackModel, AiFeature.DELIVERY_INVOICE_PICK, body), candidates.size());
        }
    }

    static Pick pick(JsonNode node, int count) {
        int no = node.path("invoice").asInt(0);
        String reason = node.path("reason").isString() ? node.path("reason").asString().strip() : null;
        if (no < 1 || no > count) {
            return new Pick(0, false, reason);
        }
        return new Pick(no, node.path("certain").asBoolean(false), reason);
    }

    /** Faktury jako zwykły tekst: krótszy od JSON-a, a model czyta go równie dobrze. */
    static String describe(List<Candidate> candidates) {
        StringBuilder text = new StringBuilder();
        for (Candidate candidate : candidates) {
            text.append("no ").append(candidate.no()).append(": faktura ").append(candidate.invoiceNumber())
                    .append(", data ").append(candidate.issueDate());
            if (!candidate.deliveryNotes().isEmpty()) {
                text.append(", WZ: ").append(String.join("; ", candidate.deliveryNotes()));
            }
            text.append(", netto ").append(candidate.netAmount()).append(", brutto ").append(candidate.grossAmount())
                    .append('\n');
            if (candidate.lines().isEmpty()) {
                text.append("  (pozycje nieznane)\n");
            }
            for (Line line : candidate.lines()) {
                text.append("  - ").append(line.name()).append(" | ")
                        .append(line.quantity() == null ? "?" : line.quantity().stripTrailingZeros().toPlainString())
                        .append(' ').append(line.unit() == null ? "" : line.unit()).append('\n');
            }
        }
        return text.toString();
    }
}
