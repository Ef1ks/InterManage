package com.intermanage.backend.intake.component;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Wybór faktury dostawy przez Gemini (mocny model, {@code AiModels}): zdjęcie dokumentu i lista
 * faktur dostawcy z pozycjami z XML w jednym zapytaniu.
 */
@Component
public class GeminiDeliveryInvoicePicker implements DeliveryInvoicePicker {

    static final String INSTRUCTION = """
            Na zdjęciu jest dokument, z którym towar przyjechał do sklepu Intermarché (zwykle WZ, czasem faktura).
            Kilka zdjęć to kolejne strony tego samego dokumentu albo kilka dokumentów tej samej dostawy.
            Dostajesz listę faktur KSeF tego samego dostawcy z tych dni. Wskaż fakturę wystawioną za dostawę ze zdjęcia.
            Dostawca przywozi kilka razy w tygodniu, czasem kilka razy dziennie, a jego faktury mają podobne towary,
            więc same nazwy nie wystarczą. Porównuj po kolei:
            1. numer WZ albo zamówienia ze zdjęcia z polem "WZ" i numerem faktury,
            2. ilości pozycji (ten sam towar, ta sama ilość), liczbę pozycji i sumę, jeśli jest na zdjęciu,
            3. datę: "data dostawy" z faktury ma być datą dokumentu ze zdjęcia, a sama "data" (wystawienia) bywa
               o kilka dni późniejsza.
            Jedna faktura może obejmować kilka WZ z tego samego dnia. Wtedy na fakturze są wszystkie pozycje ze zdjęcia
            z tymi samymi ilościami i jeszcze inne pozycje, a data dostawy się zgadza: to też jest pewny wybór, nawet gdy
            na zdjęciu jest jedna pozycja. Faktura oznaczona "przypięta do innej WZ z tego dnia" pasuje tylko wtedy.
            Ilość na zdjęciu bywa poprawiona długopisem; ilość na fakturze może się wtedy różnić przy jednej pozycji.
            - invoice: numer "no" wybranej faktury albo 0, gdy żadna nie pasuje.
            - certain: true tylko, gdy numer WZ się zgadza albo ilości prawie wszystkich pozycji ze zdjęcia się zgadzają,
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

    public GeminiDeliveryInvoicePicker(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public Pick pick(List<Photo> photos, List<Candidate> candidates) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (Photo photo : photos) {
            parts.add(Map.of("inline_data", Map.of("mime_type", photo.contentType(),
                    "data", Base64.getEncoder().encodeToString(photo.content()))));
        }
        parts.add(Map.of("text", "Faktury dostawcy:\n" + describe(candidates)));
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "medium")));
        return pick(gemini.generate(AiFeature.DELIVERY_INVOICE_PICK, body), candidates.size());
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
            if (candidate.supplyDate() != null) {
                text.append(", data dostawy ").append(candidate.supplyDate());
            }
            if (candidate.taken()) {
                text.append(", przypięta do innej WZ z tego dnia");
            }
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
