package com.intermanage.backend.produceorder.component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;
import com.intermanage.backend.produceorder.entity.ProduceCategory;

import tools.jackson.databind.JsonNode;

/** Kalendarz sezonowości przez Gemini (mocny model, {@code AiModels}); listy jako tekst z numerami. */
@Component
public class GeminiProduceCalendarModel implements ProduceCalendarModel {

    private static final int MAX_NAME = 80;
    private static final int MAX_NOTE = 300;
    private static final int MAX_SHELF_LIFE = 180;

    private static final String RULES = """
            Układasz kalendarz warzyw i owoców dla supermarketów Intermarché w Polsce. Służy do liczenia zamówień:
            sprzedaż artykułów jednego rodzaju się sumuje, więc rodzaj musi mieć wspólny popyt i wspólny sezon. Rodzaj to
            towary, które klient kupuje zamiennie: gdy jednego brakuje, bierze drugi.
            Do jednego rodzaju należą zawsze:
            - wszystkie wielkości opakowań, na wagę i pakowane, każdy kraj, kaliber, klasa, marka, producent i BIO:
              „BOROWKA 125G”, „BOROWKA 250G PERU” i „BOROWKA BIO” to „Borówka”,
            - odmiany jabłek („Jabłko”) i gruszek („Gruszka”),
            - arbuzy każdej wielkości i koloru („Arbuz”), winogrona tego samego koloru z pestkami i bez,
            - ostre papryczki wszystkich odmian i kolorów („Papryka ostra”), grzyby azjatyckie, kiełki, sałaty ozdobne
              i strzępiaste, odmiany dyni jadalnej, melony, odmiany mandarynek i klementynek.
            Osobne rodzaje to tylko towary o wyraźnie innym popycie albo sezonie: pomidor malinowy, pomidor gałązka, pomidor
            zwykły czerwony, pomidor koktajlowy (cherry, daktylowy, truskawkowy), pomidor mięsisty (też bawole serce);
            papryka czerwona, zielona, żółta; ogórek krótki (gruntowy) i ogórek długi (szklarniowy); ziemniaki i ziemniaki
            młode; kapusta biała, młoda, pekińska, czerwona; śliwka i śliwka węgierka; owoce świeże i suszone.
            Gdy nie wiesz, czy dzielić, nie dziel. Nie twórz dwóch rodzajów na to samo („Pak choi” i „Kapusta pak choi”).
            Nazwa rodzaju: po polsku, poprawnie napisana, z polskimi literami („Bakłażan”, „Boczniak”, „Żurawina świeża”),
            krótka, w liczbie pojedynczej (wyjątek: ziemniaki), pierwsza litera wielka, bez gramatury i kraju.
            Owoce, warzywa, zioła świeże, grzyby, kiełki, sałaty i surówki w opakowaniach, kiszonki na wagę oraz orzechy i
            bakalie ze stoiska to warzywa i owoce. Doniczki, kwiaty, ziemia, torebki, przetwory w słoikach, przyprawy do
            mięsa i pozycje techniczne („PRZECENA”, „WYPRZEDAZ”, „GRATIS”) nie.
            Nazwy są skracane: LUZ = na wagę, SZT = sztuka, KL1 = klasa, POM / POMID = pomidor, WINO = winogrono, JAB =
            jabłko, PAPR = papryka, K+70 = kaliber, ZSIP = opakowanie, PECZEK = pęczek.
            """;

    private static final String KINDS = RULES + """
            Dostajesz nazwy artykułów całej gamy z kilku sklepów. Podaj listę rodzajów, które w nich są, zwykle 120-200. Na
            końcu dodaj najwyżej 20 rodzajów, których tu nie ma, a które typowy polski supermarket co roku sprzedaje. Każdy
            rodzaj raz.""";

    private static final String ASSIGN = RULES + """
            Dostajesz listę rodzajów i ponumerowane nazwy artykułów. Dla każdego artykułu podaj no = jego numer i kind =
            dokładnie nazwę rodzaju z listy. „Młody”, „wczesny”, „suszony” i „kiszony” wybieraj tylko wtedy, gdy mówi o tym
            nazwa: „WLOSZCZYZNA PECZEK” to zwykła włoszczyzna. Nazwa bez odmiany i koloru należy do rodzaju podstawowego.
            Nowy rodzaj podaj tylko, gdy żaden z listy naprawdę nie pasuje. Gdy to nie warzywo ani owoc, podaj pusty tekst.
            Nie pomijaj żadnego numeru.""";

    private static final String SEASONS = RULES + """
            Dostajesz ponumerowane rodzaje. Przy większości jest „sprzedaż”: 12 liczb od stycznia do grudnia, wartość
            sprzedaży naszych sklepów w miesiącu wobec najlepszego miesiąca (100). Dla każdego rodzaju podaj dane dla sklepu
            w Polsce:
            - no: numer rodzaju,
            - category: VEGETABLE, FRUIT, HERB, MUSHROOM albo OTHER (orzechy, bakalie, nasiona, kasze),
            - core: true tylko, gdy klient zdziwiłby się, że supermarket tego nie ma w sezonie (ziemniaki, banan, pomidor,
              truskawka w czerwcu); takich rodzajów jest około 70. Egzotyczne, niszowe, suszone, orzechy, nasiona i kasze:
              false,
            - demand: 12 liczb od stycznia do grudnia, 0-100: ile klienci kupują w miesiącu wobec najlepszego miesiąca
              (najlepszy = 100). Ze sprzedażą: trzymaj się jej kształtu, bo mówi, jak jest naprawdę, także gdy przeczy
              ogólnej wiedzy. Popraw tylko przypadek: pojedynczy wysoki miesiąc bez powodu to gazetka, pojedynczy niski w
              środku sezonu to brak towaru. Święta (Wigilia, Wielkanoc), grille i przetwory to nie przypadek. Bez sprzedaży:
              podaj z wiedzy o Polsce. 0 = towaru się wtedy nie sprzedaje,
            - origins: 12 znaków od stycznia do grudnia: P = w sklepie głównie polski, I = z importu, - = praktycznie
              niedostępny; np. "IIIIPPPPPIII",
            - shelfLifeDays: ile dni towar nadaje się do sprzedaży w sklepie od dostawy (malina 2, sałata 4, ziemniaki 21),
            - note: jedno krótkie zdanie dla osoby zamawiającej: kiedy szczyt, kiedy spada jakość, na co uważać.""";

    private static final Map<String, Object> TEXT = Map.of("type", "STRING");
    private static final Map<String, Object> NUMBER = Map.of("type", "INTEGER");

    private final GeminiJsonClient gemini;

    public GeminiProduceCalendarModel(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean available() {
        return gemini.configured();
    }

    @Override
    public List<String> kinds(List<String> articleNames) {
        JsonNode answer = ask(KINDS, String.join("\n", articleNames), list(TEXT));
        List<String> kinds = new ArrayList<>();
        for (JsonNode item : answer.path("items")) {
            String name = text(item, MAX_NAME);
            if (!name.isEmpty()) {
                kinds.add(name);
            }
        }
        return kinds;
    }

    @Override
    public List<String> assign(List<String> articleNames, List<String> kinds) {
        JsonNode answer = ask(ASSIGN, "Rodzaje:\n" + String.join("\n", kinds) + "\n\nArtykuły:\n" + numbered(articleNames),
                list(object(Map.of("no", NUMBER, "kind", TEXT))));
        String[] result = new String[articleNames.size()];
        for (JsonNode item : answer.path("items")) {
            int no = item.path("no").asInt(0);
            if (no >= 1 && no <= result.length && item.path("kind").isString()) {
                result[no - 1] = text(item.path("kind"), MAX_NAME);
            }
        }
        return Arrays.asList(result);
    }

    @Override
    public List<Season> seasons(List<KindSales> kinds) {
        JsonNode answer = ask(SEASONS, numbered(kinds.stream().map(GeminiProduceCalendarModel::line).toList()), list(object(Map.of(
                "no", NUMBER,
                "category", Map.of("type", "STRING", "enum",
                        Arrays.stream(ProduceCategory.values()).map(Enum::name).toList()),
                "core", Map.of("type", "BOOLEAN"),
                "demand", Map.of("type", "ARRAY", "items", NUMBER),
                "origins", TEXT,
                "shelfLifeDays", NUMBER,
                "note", TEXT))));
        Season[] result = new Season[kinds.size()];
        for (JsonNode item : answer.path("items")) {
            int no = item.path("no").asInt(0);
            if (no >= 1 && no <= result.length) {
                result[no - 1] = season(item);
            }
        }
        return Arrays.asList(result);
    }

    private static String line(KindSales kind) {
        return kind.monthSales() == null ? kind.name() : kind.name() + " | sprzedaż: " + kind.monthSales().stream()
                .map(String::valueOf).collect(Collectors.joining(", "));
    }

    static Season season(JsonNode item) {
        List<Integer> demand = new ArrayList<>();
        for (JsonNode month : item.path("demand")) {
            demand.add(Math.clamp(month.asInt(0), 0, 100));
        }
        String origins = item.path("origins").asString("").strip().toUpperCase(Locale.ROOT);
        int shelfLife = item.path("shelfLifeDays").asInt(0);
        if (demand.size() != ProduceSeason.MONTHS || demand.stream().allMatch(value -> value == 0)
                || !origins.matches("[PI-]{12}") || shelfLife < 1) {
            return null;
        }
        String note = text(item.path("note"), MAX_NOTE);
        return new Season(ProduceCategory.valueOf(item.path("category").asString("OTHER")),
                item.path("core").asBoolean(false), demand, origins, Math.min(shelfLife, MAX_SHELF_LIFE),
                note.isEmpty() ? null : note);
    }

    private JsonNode ask(String instruction, String text, Map<String, Object> schema) {
        return gemini.generate(AiFeature.PRODUCE_CALENDAR, Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", instruction))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", text)))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", schema,
                        "thinkingConfig", Map.of("thinkingLevel", "low"))));
    }

    private static Map<String, Object> list(Map<String, Object> item) {
        return object(Map.of("items", Map.of("type", "ARRAY", "items", item)));
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        return Map.of("type", "OBJECT", "properties", properties, "required", List.copyOf(properties.keySet()));
    }

    private static String numbered(List<String> lines) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            text.append(i + 1).append(". ").append(lines.get(i)).append('\n');
        }
        return text.toString();
    }

    private static String text(JsonNode node, int max) {
        // Model potrafi zapisać „ż” jako „ű” („Bakłaűan”).
        String value = node.isString() ? node.asString().strip().replace('ű', 'ż').replace('Ű', 'ż') : "";
        return value.length() > max ? value.substring(0, max).strip() : value;
    }
}
