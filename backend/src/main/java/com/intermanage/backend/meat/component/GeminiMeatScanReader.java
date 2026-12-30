package com.intermanage.backend.meat.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/**
 * Odczyt WZ przez Gemini ({@link GeminiJsonClient}) z plikiem w treści zapytania. Mocny model ({@code AiModels}), bo
 * lite brał znaczki przy ilościach za poprawki odręczne.
 */
@Component
public class GeminiMeatScanReader implements MeatScanReader {

    static final String INSTRUCTION = """
            Odczytujesz zeskanowany albo sfotografowany dokument dostawy mięsa (WZ, potwierdzenie sprzedaży, \
            handlowy dokument identyfikacyjny) dla sklepu Intermarché.

            Dostawca:
            - Dostawca to zakład, który wydał towar: nagłówek, logo, pieczątka, stopka, numer weterynaryjny.
            - SCA PR POLSKA (NIP 7821977018) jest nabywcą albo płatnikiem, a TRYTOMA (NIP 7812022538) odbiorcą: \
            to nigdy nie jest dostawca.
            - Nagłówek bywa ucięty, a pieczątka zasłania cyfry. Przepisz tylko to, co naprawdę widać; czego nie \
            widać, zostaw puste. NIP dostawcy przepisz cyframi, gdy jest cały.
            - Napisy programów i drukarni ("Eksport z MOM", "Druk Streamsoft PRESTIŻ", "Wystawił", podpisy osób) \
            to nie nazwa dostawcy. Gdy nazwy firmy nie widać, supplierName zostaw puste.
            - supplierNo: numer dostawcy z listy dostawców sklepu, gdy jesteś pewien (nazwa, NIP, także fragment \
            NIP-u z nagłówka); inaczej 0.

            Pozycje:
            - Tylko towar. Pomiń opakowania (palety, pojemniki E2, styroboksy, rozliczenie i saldo opakowań, bon \
            zwrotny) i wiersze sum.
            - name: nazwa jak na dokumencie. code: kod towaru albo EAN z dokumentu, gdy jest (bez PKWiU, bez "0").
            - unitNetPrice: cena netto za kg (za jednostkę) z dokumentu.
            - Odręczna poprawka ceny ma pierwszeństwo przed drukiem; wtedy handwrittenCorrection = true i krótko \
            opisz ją w note. Odręczne znaczki (ptaszki, kreski) przy pozycjach to nie poprawki. Odręczną poprawkę \
            samej ilości też zaznacz, choć ceny nie zmienia.
            - articleNo: numer artykułu z listy mięsa z kartoteki, który jest tym samym towarem (gatunek z marki: \
            KURCZAK, INDYK, WOLOWINA, WIEPRZOWE; "luz", "promo", "kl. A" nie zmieniają towaru). Gdy żaden nie \
            pasuje albo nie jesteś pewien, 0.

            Daty w formacie RRRR-MM-DD: issueDate to data wystawienia, shipDate data wysyłki albo sprzedaży, gdy \
            jest na dokumencie (inaczej puste).""";

    static final String SEVERAL_PAGES = """
            To %d zdjęć jednego dokumentu (kolejne strony albo części tej samej strony). Odczytaj go jako całość: \
            dostawca, numer i daty mogą być tylko na jednym ze zdjęć, a pozycje zbierz ze wszystkich, w kolejności \
            dokumentu. Wiersz widoczny na dwóch zdjęciach to jedna pozycja.""";

    private final GeminiJsonClient gemini;

    public GeminiMeatScanReader(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public Reading read(List<Page> pages, List<String> articles, List<String> suppliers) {
        if (!gemini.configured()) {
            throw new Unavailable("Odczyt skanów nie jest skonfigurowany (brak klucza Gemini)");
        }
        String lists = "Mięso z kartoteki sklepu (numer | nazwa | marka):\n" + numbered(articles)
                + "\nDostawcy sklepu (numer | nazwa | NIP):\n" + numbered(suppliers);
        List<Map<String, Object>> parts = new ArrayList<>();
        parts.add(Map.of("text", lists));
        for (Page page : pages) {
            parts.add(Map.of("inline_data", Map.of("mime_type", page.contentType(),
                    "data", Base64.getEncoder().encodeToString(page.content()))));
        }
        parts.add(Map.of("text", pages.size() == 1 ? "Odczytaj ten dokument." : SEVERAL_PAGES.formatted(pages.size())));
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", SCHEMA,
                        "thinkingConfig", Map.of("thinkingLevel", "low")));
        try {
            return reading(gemini.generate(AiFeature.MEAT_SCAN, body));
        } catch (GeminiJsonClient.Unavailable e) {
            throw new Unavailable(e.getMessage(), e);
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
            BigDecimal price = line.path("unitNetPrice").isNumber() ? line.path("unitNetPrice").decimalValue() : null;
            if (name == null || price == null) {
                continue;
            }
            lines.add(new Line(name, text(line, "code"), price, line.path("handwrittenCorrection").asBoolean(false),
                    text(line, "note"), line.path("articleNo").asInt(0)));
        }
        return new Reading(text(node, "supplierName"), text(node, "supplierNip"), text(node, "supplierBdo"),
                text(node, "supplierVetNumber"), node.path("supplierNo").asInt(0), text(node, "documentNumber"),
                date(node, "issueDate"), date(node, "shipDate"), lines);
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

    private static final Map<String, Object> STRING = Map.of("type", "STRING");

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "supplierName", STRING,
                    "supplierNip", STRING,
                    "supplierBdo", STRING,
                    "supplierVetNumber", STRING,
                    "supplierNo", Map.of("type", "INTEGER"),
                    "documentNumber", STRING,
                    "issueDate", STRING,
                    "shipDate", STRING,
                    "lines", Map.of("type", "ARRAY", "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "name", STRING,
                                    "code", STRING,
                                    "unitNetPrice", Map.of("type", "NUMBER"),
                                    "handwrittenCorrection", Map.of("type", "BOOLEAN"),
                                    "note", STRING,
                                    "articleNo", Map.of("type", "INTEGER")),
                            "required", List.of("name", "unitNetPrice", "handwrittenCorrection", "articleNo")))),
            "required", List.of("supplierName", "supplierNo", "documentNumber", "issueDate", "lines"));
}
