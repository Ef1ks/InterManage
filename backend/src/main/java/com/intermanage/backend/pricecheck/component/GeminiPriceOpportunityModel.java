package com.intermanage.backend.pricecheck.component;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;
import com.intermanage.backend.pricecheck.entity.PriceOpportunityConfidence;
import com.intermanage.backend.pricecheck.entity.PriceOpportunityNote;

import tools.jackson.databind.JsonNode;

/**
 * Uzasadnienia okazji cenowych przez Gemini (mocny model z {@code AiModels}, myślenie low). Liczby i dowody liczy
 * serwer; model ocenia je wiedzą o handlu (towar, którego cenę klienci znają, marka, sezon) i pisze krótko dlaczego.
 */
@Component
public class GeminiPriceOpportunityModel implements PriceOpportunityModel {

    private static final String RULES = """
            Jesteś analitykiem cen w polskim supermarkecie Intermarché. Dostajesz ponumerowane artykuły, które sklep
            sprzedaje dużo i stale poza promocjami, z faktami policzonymi z danych sklepu. Każdy ma okazję: PODWYŻKA
            (można podnieść cenę bez utraty sprzedaży), ZAKUP (można kupić taniej) albo obie. Odwrotny przypadek to
            OBNIŻKA: cena odebrała klientów (po naszej podwyżce sprzedaż spadła albo inny nasz sklep sprzedaje taniej
            i względem swojej wielkości wyraźnie więcej), a niższa cena może ich odzyskać.
            Dowody podwyżki: „inne sklepy” = nasze sklepy z tym samym towarem, ich cena i sprzedaż; „nasza podwyżka” =
            wcześniejsza zmiana ceny u nas i sprzedaż przed i po niej; „marża” = marża od sprzedaży brutto wobec
            wymaganej. Zakup: nasza ostatnia cena netto i aktualna tańsza dostawa w innym naszym sklepie albo u innego
            dostawcy (to nie dawna cena sprzed inflacji, tylko cena z ostatnich tygodni). ZAKUP z dopiskiem
            JEDNORAZOWO to cena, która zdarzyła się raz (dużo taniej niż zwykle w tamtym sklepie, duża partia, krótki
            termin): nie da się jej powtarzać, więc powiedz, że warto zapytać dostawcę o taką ofertę, a nie liczyć na nią.
            Dla każdego artykułu podaj:
            - no: numer artykułu,
            - why: 1-2 krótkie zdania po polsku (do 230 znaków) dla kierownika sklepu: dlaczego ta okazja jest dobra.
              Oprzyj się na najmocniejszym dowodzie i podaj 1-2 liczby z faktów. Nie wymyślaj liczb ani faktów, nie
              powtarzaj nazwy artykułu, bez wstępów typu „Artykuł…”. Przy zakupie powiedz, czy negocjować z obecnym
              dostawcą, czy zamówić u innego. Przy obniżce powiedz, po czym widać, że to cena odstrasza klientów,
              i czy obniżka zwróci marżę (gdy marża zł spadnie, to inwestycja w ruch klientów, nie zysk),
            - caution: krótkie ostrzeżenie (do 120 znaków) albo pusty tekst. Ostrzegaj tylko, gdy jest powód:
              towar, którego cenę klienci dobrze znają i porównują (mleko, masło, chleb, jaja, cukier, mąka, olej,
              woda, popularne piwo i napoje markowe, kawa w promocjach sieci), cena przy progu psychologicznym,
              spadająca sprzedaż (trend), sezon, mała różnica przy zmianie dostawcy (minimum logistyczne, termin),
              dowód tylko z marży, przy obniżce spadek sprzedaży, który może być sezonem albo brakiem towaru,
            - confidence: HIGH, MEDIUM albo LOW: przy podwyżce jak pewne jest, że sprzedaż nie spadnie, przy samym
              zakupie jak pewne jest, że taniej da się kupić. HIGH tylko przy mocnym dowodzie (inne sklepy sprzedają
              drożej podobne ilości albo nasza podwyżka nie zmniejszyła sprzedaży) i towarze, którego cen klienci nie
              pilnują. Sama marża to najwyżej MEDIUM. Przy obniżce: jak pewne jest, że to cena odebrała klientów i że
              niższa cena ich odzyska.
            Nie pomijaj żadnego numeru.""";

    private static final Map<String, Object> TEXT = Map.of("type", "STRING");

    private final GeminiJsonClient gemini;

    public GeminiPriceOpportunityModel(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public List<Answer> explain(List<String> facts) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < facts.size(); i++) {
            text.append(i + 1).append(". ").append(facts.get(i)).append('\n');
        }
        Map<String, Object> item = Map.of("type", "OBJECT", "properties", Map.of(
                "no", Map.of("type", "INTEGER"),
                "why", TEXT,
                "caution", TEXT,
                "confidence", Map.of("type", "STRING", "enum",
                        Arrays.stream(PriceOpportunityConfidence.values()).map(Enum::name).toList())),
                "required", List.of("no", "why", "caution", "confidence"));
        JsonNode answer = gemini.generate(AiFeature.PRICE_OPPORTUNITIES, Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", RULES))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", text.toString())))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", Map.of("type", "OBJECT", "properties",
                                Map.of("items", Map.of("type", "ARRAY", "items", item)), "required",
                                List.of("items")),
                        "thinkingConfig", Map.of("thinkingLevel", "low"))));
        Answer[] result = new Answer[facts.size()];
        for (JsonNode one : answer.path("items")) {
            int no = one.path("no").asInt(0);
            String why = text(one.path("why"), PriceOpportunityNote.WHY_LENGTH);
            if (no < 1 || no > result.length || why.isEmpty()) {
                continue;
            }
            String caution = text(one.path("caution"), PriceOpportunityNote.CAUTION_LENGTH);
            PriceOpportunityConfidence confidence = Arrays.stream(PriceOpportunityConfidence.values())
                    .filter(value -> value.name().equals(one.path("confidence").asString("")))
                    .findFirst().orElse(PriceOpportunityConfidence.MEDIUM);
            result[no - 1] = new Answer(why, caution.isEmpty() ? null : caution, confidence);
        }
        return Arrays.asList(result);
    }

    private static String text(JsonNode node, int max) {
        String value = node.isString() ? node.asString().strip() : "";
        return value.length() > max ? value.substring(0, max - 1).strip() + "…" : value;
    }
}
