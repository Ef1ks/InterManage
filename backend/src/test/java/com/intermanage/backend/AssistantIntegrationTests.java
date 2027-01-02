package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.assistant.component.AssistantPhotoReader;
import com.intermanage.backend.assistant.component.AssistantReports;
import com.intermanage.backend.assistant.dto.AssistantReportKind;
import com.intermanage.backend.assistant.dto.AssistantReportRequest;
import com.intermanage.backend.assistant.dto.AssistantReportView;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.dataentry.component.SuggestionModel;
import com.intermanage.backend.push.service.PushService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asystent AI z podstawionym modelem: model prosi o sprzedaż artykułu, serwer wykonuje narzędzie na danych sklepu,
 * odsyła wynik i zapisuje rozmowę z kartą artykułu. Narzędzia dostaje tylko osoba z uprawnieniami do danych, czat
 * wymaga ASSISTANT, a usunięta rozmowa wraca przez „Przywróć”.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AssistantIntegrationTests {

    private static final String ITM8 = "0000061462142";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    JsonMapper json;

    @Autowired
    AssistantReports reports;

    @MockitoBean
    AssistantModel model;

    @MockitoBean
    AssistantPhotoReader photoReader;

    @MockitoBean
    SuggestionModel suggestionModel;

    @MockitoBean
    PushService push;

    private Cookie owner;
    private String storeId;
    private LocalDate day;
    private String documentImport;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        storeId = createStore();
        day = LocalDate.now().minusDays(3);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, purchase_price, sale_price, stock, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, '5900398023634', 'WODKA OGINSKI 0,5L', 25.49, 39.99, 12, true,
                    ?::uuid, ?::uuid)""", storeId, ITM8, productImport, productImport);
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), ?, ?, 2, 2, 0, 0) returning id""",
                String.class, storeId, day, day.plusDays(1));
        for (LocalDate date : List.of(day, day.plusDays(1))) {
            jdbc.update("""
                    insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross,
                        vat_value, margin_value, import_id)
                    values (?::uuid, ?, ?, null, 2, 50.98, 79.98, 14.96, 14.04, ?::uuid)""",
                    storeId, date, ITM8, salesImport);
        }
        when(model.configured()).thenReturn(true);
    }

    @Test
    void answersWithToolResultsAndArticleCard() throws Exception {
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"article_sales","args":{
                          "itm8":"61462142","from":"%s","to":"%s"}},"thoughtSignature":"abc"}]}"""
                        .formatted(day, day.plusDays(1))),
                response("""
                        {"role":"model","parts":[{"text":"Sprzedano **4 szt.** za 159,96 zł."}]}"""));

        String reply = mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Ile sprzedało się wódki Ogiński?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.role").value("ASSISTANT"))
                .andExpect(jsonPath("$.answer.content").value("Sprzedano **4 szt.** za 159,96 zł."))
                .andExpect(jsonPath("$.answer.articles", hasSize(1)))
                .andExpect(jsonPath("$.answer.articles[0].itm8").value(ITM8))
                .andExpect(jsonPath("$.answer.articles[0].name").value("WODKA OGINSKI 0,5L"))
                .andExpect(jsonPath("$.answer.articles[0].stock").value(12))
                .andExpect(jsonPath("$.answer.toolCalls[0].name").value("article_sales"))
                .andExpect(jsonPath("$.conversation.title").value("Ile sprzedało się wódki Ogiński?"))
                .andReturn().getResponse().getContentAsString();
        String conversationId = JsonPath.read(reply, "$.conversation.id");

        // Druga runda: model dostał swoją odpowiedź z podpisem i wynik narzędzia z danymi sklepu (krótki ITM8
        // dopełniony do 13 cyfr), z marżą od sprzedaży brutto.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        JsonNode last = json.valueToTree(bodies.getAllValues().getLast());
        JsonNode contents = last.path("contents");
        assertThat(contents.path(1).path("parts").path(0).path("thoughtSignature").asString()).isEqualTo("abc");
        JsonNode result = contents.path(2).path("parts").path(0).path("functionResponse").path("response")
                .path("result");
        assertThat(result.path("quantity").decimalValue()).isEqualByComparingTo("4");
        assertThat(result.path("saleGross").decimalValue()).isEqualByComparingTo("159.96");
        assertThat(result.path("marginValue").decimalValue()).isEqualByComparingTo("28.08");
        assertThat(result.path("marginPercent").decimalValue()).isEqualByComparingTo("17.55");
        assertThat(last.path("tools").path(0).path("functionDeclarations").findValuesAsString("name"))
                .contains("find_articles", "article_sales", "article_purchases", "group_sales");

        // Rozmowa zostaje: lista, wiadomości z kartą artykułu, usunięcie i przywrócenie.
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.conversations", hasSize(1)))
                .andExpect(jsonPath("$.conversations[0].id").value(conversationId));
        mvc.perform(get(url("/conversations/" + conversationId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages", hasSize(2)))
                .andExpect(jsonPath("$.messages[0].role").value("USER"))
                .andExpect(jsonPath("$.messages[1].articles[0].itm8").value(ITM8));
        mvc.perform(delete(url("/conversations/" + conversationId)).cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("")).cookie(owner)).andExpect(jsonPath("$.conversations", hasSize(0)));
        mvc.perform(post(url("/conversations/" + conversationId + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get(url("")).cookie(owner)).andExpect(jsonPath("$.conversations", hasSize(1)));
    }

    /**
     * Model szuka bez końca: po kilku rundach wyszukiwarka odmawia, a na końcu idzie zapytanie bez narzędzi, więc osoba
     * dostaje odpowiedź z zebranych danych. Pusta odpowiedź modelu jest powtarzana.
     */
    @Test
    void reportOpensWithFiltersAndTableComesFromToolResult() throws Exception {
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"open_report","args":{"report":"top_sales","from":"%1$s",
                            "to":"%2$s","measure":"margin","limit":5}}},
                          {"functionCall":{"name":"article_sales","args":{"itm8":"61462142","from":"%1$s","to":"%2$s",
                            "group_by":"day","show_table":true}}},
                          {"functionCall":{"name":"top_articles","args":{"from":"%1$s","to":"%2$s"}}}]}"""
                        .formatted(day, day.plusDays(1))),
                response("""
                        {"role":"model","parts":[{"text":"Najwięcej zarobiła wódka Ogiński."}]}"""));
        String reply = mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Pokaż raport topów\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.reports", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(reply, "$.answer.reports[0].path"))
                .isEqualTo("/raporty/topy?okres=wlasny&od=" + day + "&do=" + day.plusDays(1)
                        + "&top=marza&poziom=sklep&ile=5");

        // Tabela tylko tam, gdzie model o nią poprosił (top_articles bez show_table); tak samo po ponownym otwarciu.
        String conversationId = JsonPath.read(reply, "$.conversation.id");
        mvc.perform(get(url("/conversations/" + conversationId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[0].reports", hasSize(0)))
                .andExpect(jsonPath("$.messages[1].reports[0].title").value("Topy sprzedażowe"))
                .andExpect(jsonPath("$.messages[1].tables", hasSize(1)))
                .andExpect(jsonPath("$.messages[1].tables[0].columns[0].kind").value("DATE"))
                .andExpect(jsonPath("$.messages[1].tables[0].rows", hasSize(2)))
                .andExpect(jsonPath("$.messages[1].tables[0].rows[0].cells[0]").value(day.toString()))
                .andExpect(jsonPath("$.messages[1].tables[0].rows[0].cells[2]").value(79.98))
                .andExpect(jsonPath("$.messages[1].tables[0].total[2]").value(159.96));

        // Telefon dostaje ten sam raport jako tabelę, policzoną na nowo; drugiego raportu przy odpowiedzi nie ma.
        String messageId = JsonPath.read(reply, "$.answer.id");
        String report = "/conversations/" + conversationId + "/messages/" + messageId + "/reports/";
        mvc.perform(get(url(report + 0)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Topy sprzedażowe"))
                .andExpect(jsonPath("$.rowCount").value(1))
                .andExpect(jsonPath("$.table.rows[0].itm8").value(ITM8))
                .andExpect(jsonPath("$.table.columns[3].label").value("Marża zł"))
                .andExpect(jsonPath("$.table.rows[0].cells[3]").value(28.08));
        mvc.perform(get(url(report + 1)).cookie(owner)).andExpect(status().isNotFound());

        // Model dostaje podsumowanie z raportu.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        JsonNode result = json.valueToTree(bodies.getAllValues().getLast()).path("contents").path(2).path("parts")
                .path(0).path("functionResponse").path("response").path("result");
        assertThat(result.path("shown").asBoolean()).isTrue();
        assertThat(result.path("top").path(0).path("itm8").asString()).isEqualTo(ITM8);
        assertThat(result.path("top").path(0).path("marginValue").decimalValue()).isEqualByComparingTo("28.08");
    }

    @Test
    void everyReportHasAddressAndSummary() {
        UUID store = UUID.fromString(storeId);
        UUID user = jdbc.queryForObject("select id from users where username = 'wlasciciel'", UUID.class);
        Map<AssistantReportKind, String> expected = Map.of(
                AssistantReportKind.PERIOD_SALES, "/raporty/sprzedaz-okresu?okres=wlasny&od=" + day + "&do="
                        + day.plusDays(1) + "&podzial=tygodnie",
                AssistantReportKind.NEGATIVE_STOCK, "/raporty/ujemne-stany?dostawy=wszystkie",
                AssistantReportKind.SLOW_MOVING, "/raporty/niesprzedajace-sie?okres=wlasny&od=" + day + "&do="
                        + day.plusDays(1),
                AssistantReportKind.DELIVERY_CHECK, "/raporty/za-niskie-marze?okres=7&anomalia=drozej",
                AssistantReportKind.PROTOCOLS, "/raporty/protokoly?okres=wlasny&od=" + day + "&do="
                        + day.plusDays(1) + "&protokol=likwidacje&grupuj=artykul",
                AssistantReportKind.PRICE_OPPORTUNITIES, "/raporty/okazje-cenowe?dni=60",
                AssistantReportKind.DEPARTMENT_GROWTH, "/raporty/dzialy-na-tle-sklepu?okres=wlasny&od=" + day
                        + "&do=" + day.plusDays(1));
        expected.forEach((kind, path) -> {
            AssistantReports.Opened opened = reports.open(store, user, request(kind));
            assertThat(opened.report().path()).isEqualTo(path);
            assertThat(opened.report().details()).isNotBlank();
            assertThat(opened.summary()).isNotEmpty();
        });
        assertThat(reports.open(store, user, request(AssistantReportKind.PERIOD_SALES)).summary())
                .containsEntry("saleGross", new BigDecimal("159.96"));
        // Bez listy cadencier i bez takiego dostawcy model dostaje powód, a nie pusty raport.
        assertThatThrownBy(() -> reports.open(store, user, request(AssistantReportKind.ZERO_STOCK)))
                .hasMessageContaining("cadencier");
        assertThatThrownBy(() -> reports.open(store, user, request(AssistantReportKind.SUPPLIER_TURNOVER)))
                .hasMessageContaining("nie ma dostawcy");
    }

    /** Każdy raport ma adres, podsumowanie i tabelę do telefonu; bez danych najwyżej zrozumiały powód. */
    @Test
    void everyReportHasTableForPhone() {
        UUID store = UUID.fromString(storeId);
        UUID user = jdbc.queryForObject("select id from users where username = 'wlasciciel'", UUID.class);
        Map<AssistantReportKind, String> expected = Map.ofEntries(
                Map.entry(AssistantReportKind.PERIOD_SUMMARY, "/raporty/podsumowanie?okres=wlasny"),
                Map.entry(AssistantReportKind.DAILY_SALES, "/raporty/sprzedaz-dzienna?okres=wlasny"),
                Map.entry(AssistantReportKind.SALES_COMPARISON, "/raporty/porownanie?okres=wlasny"),
                Map.entry(AssistantReportKind.DELI_COSTS, "/raporty/koszty-garmazu?okres=wlasny"),
                Map.entry(AssistantReportKind.COUNTER, "/raporty/raport-lady?okres=wlasny"),
                Map.entry(AssistantReportKind.GRATIS, "/raporty/gratisy?okres=zakres"),
                Map.entry(AssistantReportKind.LOYALTY, "/raporty/wiernosc?okres=wlasny"),
                Map.entry(AssistantReportKind.STOCK_GAPS, "/raporty/braki"),
                Map.entry(AssistantReportKind.MISSING_ASSORTMENT, "/raporty/brakujacy-asortyment"),
                Map.entry(AssistantReportKind.CURRENT_PROMOTIONS, "/raporty/aktualne-promocje"),
                Map.entry(AssistantReportKind.PROMOTION_RESULTS, "/raporty/promocje?okres=wlasny"),
                Map.entry(AssistantReportKind.ARTICLE_MARGINS, "/raporty/marze-artykulow"),
                Map.entry(AssistantReportKind.SHELF_PRICES, "/raporty/ceny-na-polce"),
                Map.entry(AssistantReportKind.PURCHASES_OUTSIDE_BASE, "/raporty/zakup-bazowy-poza-baza"),
                Map.entry(AssistantReportKind.OVERPAYMENTS, "/raporty/przeplacone-artykuly"));
        expected.forEach((kind, path) -> {
            AssistantReportRequest request = request(kind);
            AssistantReports.Opened opened = reports.open(store, user, request);
            assertThat(opened.report().path()).as(kind.name()).startsWith(path);
            assertThat(opened.report().details()).as(kind.name()).isNotBlank();
            assertThat(opened.summary()).as(kind.name()).isNotEmpty();
            AssistantReportView view = reports.view(store, user, opened.report().request());
            assertThat(view.table().columns()).as(kind.name()).hasSizeGreaterThan(2);
            assertThat(view.table().rows()).as(kind.name())
                    .allSatisfy(row -> assertThat(row.cells()).hasSameSizeAs(view.table().columns()));
            if (view.table().total() != null) {
                assertThat(view.table().total()).as(kind.name()).hasSameSizeAs(view.table().columns());
            }
        });
        // Stare raporty też mają tabelę.
        for (AssistantReportKind kind : List.of(AssistantReportKind.TOP_SALES, AssistantReportKind.PERIOD_SALES,
                AssistantReportKind.NEGATIVE_STOCK, AssistantReportKind.SLOW_MOVING, AssistantReportKind.DELIVERY_CHECK,
                AssistantReportKind.PROTOCOLS, AssistantReportKind.PRICE_OPPORTUNITIES,
                AssistantReportKind.DEPARTMENT_GROWTH)) {
            assertThat(reports.view(store, user, request(kind)).table().columns()).as(kind.name()).isNotEmpty();
        }
        assertThat(reports.open(store, user, request(AssistantReportKind.PERIOD_SUMMARY)).summary())
                .containsEntry("saleGross", new BigDecimal("159.96"));
        assertThat(reports.view(store, user, request(AssistantReportKind.DAILY_SALES)).table().total().get(1))
                .isEqualTo(new BigDecimal("159.96"));
        // Kartoteka po słowach z nazwy; bez żadnego filtra byłaby to cała baza.
        AssistantReportRequest list = new AssistantReportRequest(AssistantReportKind.ARTICLE_LIST, null, null, null,
                null, null, null, null, null, null, null, null, null, "oginski");
        assertThat(reports.open(store, user, list).report().path())
                .isEqualTo("/raporty/lista-artykulow?szukaj=oginski");
        assertThatThrownBy(() -> reports.open(store, user, new AssistantReportRequest(AssistantReportKind.ARTICLE_LIST,
                null, null, null, null, null, null, null, null, null, null, null, null, null)))
                .hasMessageContaining("za długa");
        // Obcy sklep w porównaniu i raport kilku sklepów przy jednym sklepie: powód zamiast pustej tabeli.
        assertThatThrownBy(() -> reports.open(store, user, new AssistantReportRequest(
                AssistantReportKind.SALES_COMPARISON, day, day.plusDays(1), null, null, null, null, null, null, null,
                null, null, "99999", null))).hasMessageContaining("99999");
    }

    private AssistantReportRequest request(AssistantReportKind kind) {
        return new AssistantReportRequest(kind, day, day.plusDays(1), List.of(), null, null, "week", null,
                "nieznany", "overpaid", null, null, null, null);
    }

    @Test
    void endlessSearchEndsWithAnswerFromCollectedData() throws Exception {
        JsonNode search = response("""
                {"role":"model","parts":[{"functionCall":{"name":"find_articles","args":{"query":"OGINSKI"}}}]}""");
        when(model.generate(any())).thenAnswer(call -> {
            Map<String, Object> body = call.getArgument(0);
            return body.containsKey("toolConfig") ? response("""
                    {"role":"model","parts":[{"text":"Najbliżej jest WODKA OGINSKI 0,5L."}]}""") : search;
        });
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Nie czyta się Ogiński\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.content").value("Najbliżej jest WODKA OGINSKI 0,5L."))
                .andExpect(jsonPath("$.answer.toolCalls", hasSize(5)));
        JsonNode contents = lastContents();
        assertThat(toolResponse(contents, 10, 0).path("result").path("total").asInt()).isEqualTo(1);
        assertThat(toolResponse(contents, 12, 0).path("error").asString()).contains("Koniec wyszukiwań");

        org.mockito.Mockito.reset(model);
        when(model.configured()).thenReturn(true);
        when(model.generate(any())).thenReturn(response("{}"), response("""
                {"role":"model","parts":[{"text":"Jestem."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Halo?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.content").value("Jestem."));
    }

    /** Telefon ze zgaszonym ekranem: pytanie z numerem trwa dalej, wynik czeka, a ponowienie nie pyta drugi raz. */
    @Test
    void questionWithNumberSurvivesLostConnection() throws Exception {
        String requestId = UUID.randomUUID().toString();
        String body = "{\"question\":\"Halo?\",\"requestId\":\"" + requestId + "\"}";
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(model.generate(any())).thenAnswer(call -> {
            started.countDown();
            release.await(30, TimeUnit.SECONDS);
            return response("""
                    {"role":"model","parts":[{"text":"Jestem."}]}""");
        });
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<String> ask = () -> mvc.perform(post(url("/ask")).cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            Future<String> first = pool.submit(ask);
            try {
                assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
                mvc.perform(get(url("/questions")).cookie(owner))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$", hasSize(1)))
                        .andExpect(jsonPath("$[0].requestId").value(requestId))
                        .andExpect(jsonPath("$[0].question").value("Halo?"))
                        .andExpect(jsonPath("$[0].status").value("RUNNING"));
            } finally {
                release.countDown();
            }
            String conversationId = JsonPath.read(first.get(30, TimeUnit.SECONDS), "$.conversation.id");
            assertThat((String) JsonPath.read(ask.call(), "$.conversation.id")).isEqualTo(conversationId);
            mvc.perform(get(url("/questions")).cookie(owner))
                    .andExpect(jsonPath("$[0].status").value("DONE"))
                    .andExpect(jsonPath("$[0].conversationId").value(conversationId));
            mvc.perform(get(url("/conversations/" + conversationId)).cookie(owner))
                    .andExpect(jsonPath("$.messages", hasSize(2)));
            // Jedno powiadomienie, choć pytanie przyszło dwa razy.
            verify(push, times(1)).notify(any(), eq("Asystent odpowiedział"), eq("Halo?"), eq(Map.of("url",
                    "/assistant", "storeId", storeId, "assistantConversationId", conversationId)));
        }

        // Nieudane pytanie ma powód i da się je ponowić z tym samym numerem.
        String failed = UUID.randomUUID().toString();
        String failedBody = "{\"question\":\"Halo?\",\"requestId\":\"" + failed + "\"}";
        org.mockito.Mockito.reset(model);
        when(model.configured()).thenReturn(true);
        when(model.generate(any())).thenThrow(new IllegalStateException("brak sieci"));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(failedBody)).andExpect(status().isServiceUnavailable());
        mvc.perform(get(url("/questions")).cookie(owner))
                .andExpect(jsonPath("$[?(@.requestId=='" + failed + "')].status").value("FAILED"))
                .andExpect(jsonPath("$[?(@.requestId=='" + failed + "')].error").isNotEmpty());
        verify(push, times(1)).notify(any(), eq("Asystent nie odpowiedział"), any(),
                eq(Map.of("url", "/assistant", "storeId", storeId)));
        org.mockito.Mockito.reset(model);
        when(model.configured()).thenReturn(true);
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"text":"Jestem."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(failedBody)).andExpect(status().isOk());
    }

    /** Karta: marka, 3 ostatni dostawcy, ostatnia gazetka i promocja z kasy, % strat okresu; warzywa bez kartonu. */
    @Test
    void articleCardHasSuppliersPromotionsAndLosses() throws Exception {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 3, 3, 0, 0) returning id::text""", String.class, storeId);
        for (String code : List.of("14", "1401", "140101")) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                    values (?::uuid, ?, ?, (select id from nomenclatures where store_id = ?::uuid and code = ?), ?,
                        ?::uuid)""", storeId, code,
                    code.length() == 2 ? "REGION" : code.length() == 4 ? "FAMILY" : "SUBFAMILY", storeId,
                    code.substring(0, code.length() - 2), "Pozycja " + code, nomenclatureImport);
        }
        jdbc.update("update products set brand = 'OGINSKI', case_size = 6, nomenclature = '140101' "
                + "where store_id = ?::uuid", storeId);
        documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'dokumenty.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, storeId);
        document("PZ", "1", day.minusDays(40), "100", "NAJSTARSZY", 5, 50);
        document("PZ", "2", day.minusDays(30), "200", "DRUGI", 5, 50);
        document("PZ", "3", day.minusDays(20), "300", "TRZECI", 5, 50);
        document("PZ", "4", day.minusDays(10), "400", "CZWARTY", 5, 50);
        document("PZ", "5", day.minusDays(5), "200", "DRUGI", 5, 50);
        document("PL", "6", day, "200", "DRUGI", -1, -8);
        for (int start : List.of(60, 30)) {
            jdbc.update("""
                    insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price,
                        file_time)
                    values (?::uuid, ?, ?, ?, ?, 39.99, now())""", storeId, ITM8, day.minusDays(start),
                    day.minusDays(start - 6), start);
        }
        // Przyszła promocja nie jest „ostatnią”.
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?, ?, 9.99, 39.99, now())""", storeId, ITM8, day.plusDays(20), day.plusDays(25));
        String leafletId = jdbc.queryForObject("""
                insert into promo_leaflets (id, store_id, year, week, file_name, line_count, uploaded_at)
                values (gen_random_uuid(), ?::uuid, 2026, 1, 'gazetka.xlsx', 1, now()) returning id::text""",
                String.class, storeId);
        jdbc.update("""
                insert into promo_leaflet_lines (id, leaflet_id, line_no, date_from, date_to, itm8, ean, name)
                values (gen_random_uuid(), ?::uuid, 1, ?, ?, '61462142', '5900398023634', 'WODKA')""",
                leafletId, day.minusDays(15), day.minusDays(9));

        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"article_details","args":{"itm8":"61462142"}}},
                          {"functionCall":{"name":"article_sales","args":{"itm8":"61462142","from":"%1$s","to":"%2$s"}}},
                          {"functionCall":{"name":"article_purchases","args":{"itm8":"61462142","from":"%1$s",
                            "to":"%2$s"}}}]}""".formatted(day, day.plusDays(1))),
                response("""
                        {"role":"model","parts":[{"text":"Gotowe."}]}"""));
        String reply = mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Co z wódką?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.articles[0].brand").value("OGINSKI"))
                .andExpect(jsonPath("$.answer.articles[0].caseSize").doesNotExist())
                .andExpect(jsonPath("$.answer.articles[0].suppliers[*].name")
                        .value(contains("DRUGI", "CZWARTY", "TRZECI")))
                .andExpect(jsonPath("$.answer.articles[0].suppliers[0].lastDelivery")
                        .value(day.minusDays(5).toString()))
                .andExpect(jsonPath("$.answer.articles[0].tillPromotion.price").value(30.0))
                .andExpect(jsonPath("$.answer.articles[0].leafletPromotion.from").value(day.minusDays(15).toString()))
                .andExpect(jsonPath("$.answer.articles[0].losses", hasSize(1)))
                .andExpect(jsonPath("$.answer.articles[0].losses[0].value").value(8.0))
                .andExpect(jsonPath("$.answer.articles[0].losses[0].percent").value(5.0))
                .andReturn().getResponse().getContentAsString();

        // Karta zapisana przed tą zmianą (z polem supplier, bez nowych pól) dalej się otwiera.
        String conversationId = JsonPath.read(reply, "$.conversation.id");
        jdbc.update("update assistant_messages set articles = ? where conversation_id = ?::uuid and role = 'ASSISTANT'",
                "[{\"itm8\":\"" + ITM8 + "\",\"supplier\":\"DAWNY\",\"cadencier\":false}]", conversationId);
        mvc.perform(get(url("/conversations/" + conversationId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[1].articles[0].suppliers", hasSize(0)))
                .andExpect(jsonPath("$.messages[1].articles[0].losses", hasSize(0)));
    }

    private void document(String type, String number, LocalDate date, String supplierCode, String supplier,
            int quantity, int value) {
        String id = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?, 1, ?, 0, ?::uuid, ?::uuid) returning id::text""", String.class, storeId, type,
                number, date.atTime(8, 0), value, documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value,
                    supplier_code, supplier_name)
                values (gen_random_uuid(), ?::uuid, 1, ?, '5900398023634', 'WODKA', ?, ?, ?, ?)""", id, ITM8, quantity,
                value, supplierCode, supplier);
    }

    @Test
    void toolsFollowPermissionsAndChatNeedsAssistant() throws Exception {
        mvc.perform(get(url("")).cookie(employee("{\"SALES\":\"EDIT\"}"))).andExpect(status().isForbidden());

        // Sam asystent bez Raportów, Magazynu i Wprowadzania danych: model nie dostaje narzędzi z danymi.
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"text":"Nie masz dostępu do sprzedaży."}]}"""));
        Cookie onlyAssistant = employee("{\"ASSISTANT\":\"VIEW\"}");
        mvc.perform(post(url("/ask")).cookie(onlyAssistant).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Ile sprzedało się wódki?\"}"))
                .andExpect(status().isOk());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        JsonNode tools = json.valueToTree(bodies.getValue()).path("tools").path(0).path("functionDeclarations");
        assertThat(tools.findValuesAsString("name")).containsExactlyInAnyOrder("find_articles", "find_nomenclature",
                "find_in_other_stores", "check_code", "propose_code_link", "propose_code_delete", "propose_promo_codes",
                "propose_new_article", "propose_plu_code", "propose_promotions", "propose_price_changes",
                "propose_sale_fix", "propose_stock_transfer", "propose_article_delete", "ask_choice",
                "read_document", "search_web", "read_web_page");

        // Rozmowa innej osoby jest niewidoczna.
        String reply = mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Cześć\"}"))
                .andReturn().getResponse().getContentAsString();
        String conversationId = JsonPath.read(reply, "$.conversation.id");
        mvc.perform(get(url("/conversations/" + conversationId)).cookie(onlyAssistant))
                .andExpect(status().isNotFound());
    }

    /** Szybkie polecenia liczy serwer: działają bez klucza AI i ani razu nie pytają modelu. */
    @Test
    void quickCommandsWorkWithoutModel() throws Exception {
        when(model.configured()).thenReturn(false);
        mvc.perform(get(url("")).cookie(owner)).andExpect(jsonPath("$.quickCommands", hasSize(11)));

        String reply = quick(owner, "\"command\":\"ARTICLE\",\"code\":\"5900398023634\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").doesNotExist())
                .andExpect(jsonPath("$.reply.conversation.title").value("Sprawdź artykuł: WODKA OGINSKI 0,5L"))
                .andExpect(jsonPath("$.reply.question.content")
                        .value("Sprawdź artykuł: WODKA OGINSKI 0,5L (5900398023634)"))
                .andExpect(jsonPath("$.reply.answer.articles[0].itm8").value(ITM8))
                .andExpect(jsonPath("$.reply.answer.totalTokens").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(reply, "$.reply.answer.content")).contains("39,99 zł", "stan 12");
        String conversation = "\"conversationId\":\"" + JsonPath.read(reply, "$.reply.conversation.id") + "\"";

        // Sprzedaż do ostatniego wgranego dnia, z tabelą, w tej samej rozmowie; kod może być też ITM8.
        String sales = quick(owner, "\"command\":\"SALES\",\"code\":\"61462142\"," + conversation)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.tables", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(sales, "$.reply.answer.content")).contains("**4**", "159,96 zł", "17,55%");

        quick(owner, "\"command\":\"PURCHASES\",\"code\":\"5900398023634\"," + conversation)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.tables", hasSize(0)))
                .andExpect(jsonPath("$.reply.answer.content")
                        .value(org.hamcrest.Matchers.containsString("nie było żadnej dostawy")));
        quick(owner, "\"command\":\"PROMO_CODES\",\"code\":\"5900398023634\"," + conversation)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals", hasSize(3)));
        quick(owner, "\"command\":\"BLOCK\",\"code\":\"5900398023634\"," + conversation)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.saleFixProposals[0].fix.tillCode").value(1));
        quick(owner, "\"command\":\"PRICE\",\"code\":\"5900398023634\",\"price\":44.99," + conversation)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.promoProposals[0].promotion.price").value(44.99))
                .andExpect(jsonPath("$.reply.answer.promoProposals[0].promotion.dateTo").doesNotExist());
        quick(owner, "\"command\":\"PROMOTION\",\"code\":\"5900398023634\",\"price\":34.99,\"to\":\""
                + LocalDate.now().plusDays(7) + "\"," + conversation)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.promoProposals[0].promotion.dateTo")
                        .value(LocalDate.now().plusDays(7).toString()));
        mvc.perform(get(url("/conversations/" + JsonPath.read(reply, "$.reply.conversation.id"))).cookie(owner))
                .andExpect(jsonPath("$.messages", hasSize(14)));
        verify(model, never()).generate(any());
    }

    /** Czego nie da się zrobić, to komunikat albo pytanie; w rozmowach nic po tym nie zostaje. */
    @Test
    void quickCommandAsksOrRefusesWithoutSaving() throws Exception {
        quick(owner, "\"command\":\"ARTICLE\",\"code\":\"4006381333931\"").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("4006381333931")));
        quick(owner, "\"command\":\"ARTICLE\",\"code\":\" \"").andExpect(status().isBadRequest());
        quick(owner, "\"command\":\"PRICE\",\"code\":\"5900398023634\"").andExpect(status().isBadRequest());
        quick(owner, "\"command\":\"PRICE\",\"code\":\"5900398023634\",\"price\":39.99")
                .andExpect(status().isConflict());

        // Nieznany kod bez podobnych: osoba skanuje artykuł, do którego go dopiąć.
        quick(owner, "\"command\":\"LINK\",\"code\":\"4006381333931\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").doesNotExist())
                .andExpect(jsonPath("$.question.options", hasSize(0)));
        mvc.perform(get(url("")).cookie(owner)).andExpect(jsonPath("$.conversations", hasSize(0)));
        quick(owner, "\"command\":\"LINK\",\"code\":\"4006381333931\",\"target\":\"5900398023634\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].itm8").value(ITM8))
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].ean").value("4006381333931"));

        // Kod innego artykułu: najpierw pytanie o przeniesienie, a bez wskazania artykułu sama odpowiedź, czyj jest.
        addProduct(storeId, "0000099000001", "5901234123457", "PIWO JASNE 0,5L");
        quick(owner, "\"command\":\"LINK\",\"code\":\"5901234123457\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals", hasSize(0)))
                .andExpect(jsonPath("$.reply.answer.content")
                        .value(org.hamcrest.Matchers.containsString("PIWO JASNE 0,5L")));
        quick(owner, "\"command\":\"LINK\",\"code\":\"5901234123457\",\"target\":\"" + ITM8 + "\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question.options[0].answer.move").value(true))
                .andExpect(jsonPath("$.question.options[0].answer.target").value(ITM8));
        quick(owner, "\"command\":\"LINK\",\"code\":\"5901234123457\",\"target\":\"" + ITM8 + "\",\"move\":true")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].movedFrom")
                        .value(org.hamcrest.Matchers.containsString("PIWO JASNE")));
    }

    /** Polecenia zależą od uprawnień: zmiany cen tylko od Kierownika, bez edycji danych zostają same sprawdzenia. */
    @Test
    void quickCommandsFollowPermissions() throws Exception {
        Cookie onlyAssistant = employee("{\"ASSISTANT\":\"VIEW\"}");
        mvc.perform(get(url("")).cookie(onlyAssistant)).andExpect(jsonPath("$.quickCommands", hasSize(0)));
        quick(onlyAssistant, "\"command\":\"ARTICLE\",\"code\":\"5900398023634\"").andExpect(status().isForbidden());
        quick(employee("{\"SALES\":\"VIEW\"}"), "\"command\":\"ARTICLE\",\"code\":\"5900398023634\"")
                .andExpect(status().isForbidden());

        Cookie viewer = employee("{\"ASSISTANT\":\"VIEW\",\"SALES\":\"VIEW\"}");
        mvc.perform(get(url("")).cookie(viewer)).andExpect(jsonPath("$.quickCommands", hasSize(3)));
        quick(viewer, "\"command\":\"PROMO_CODES\",\"code\":\"5900398023634\"").andExpect(status().isForbidden());

        Cookie clerk = employee("{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"EDIT\"}");
        quick(clerk, "\"command\":\"PRICE\",\"code\":\"5900398023634\",\"price\":44.99")
                .andExpect(status().isForbidden());
        quick(clerk, "\"command\":\"PROMO_CODES\",\"code\":\"5900398023634\"").andExpect(status().isOk());
        // Obcego kodu bez potwierdzenia w danych pracownik nie dopnie.
        quick(clerk, "\"command\":\"LINK\",\"code\":\"4006381333931\",\"target\":\"5900398023634\"")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("kierownik")));
    }

    private org.springframework.test.web.servlet.ResultActions quick(Cookie user, String fields) throws Exception {
        return mvc.perform(post(url("/quick")).cookie(user).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{" + fields + "}"));
    }

    /**
     * „Dodaj kody promocyjne”: trzy kody 30/50/70 z kodu artykułu ze współczynnikami 0,7/0,5/0,3. Kod innego producenta
     * wskazany przez pracownika: odmowa; kierownik (tu właściciel) może, propozycja jest oznaczona jako wskazana.
     */
    @Test
    void promoCodesAndLinkToUnconfirmedArticleNeedsManager() throws Exception {
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"propose_promo_codes","args":{
                          "code":"5900398023634"}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"Pokazuję trzy kody."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Dodaj kody promocyjne dla 5900398023634\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(3)))
                .andExpect(jsonPath("$.answer.codeProposals[0].ean").value("3000398023633"))
                .andExpect(jsonPath("$.answer.codeProposals[0].priceFactor").value(0.7))
                .andExpect(jsonPath("$.answer.codeProposals[1].ean").value(org.hamcrest.Matchers.startsWith("50")))
                .andExpect(jsonPath("$.answer.codeProposals[2].priceFactor").value(0.3));

        String foreign = """
                {"role":"model","parts":[{"functionCall":{"name":"propose_code_link","args":{
                  "itm8":"%s","ean":"4006381333931"}}}]}""".formatted(ITM8);
        when(model.generate(any())).thenReturn(response(foreign), response("""
                {"role":"model","parts":[{"text":"Nie masz do tego dostępu."}]}"""));
        Cookie clerk = employee("{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"EDIT\"}");
        mvc.perform(post(url("/ask")).cookie(clerk).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Dopnij 4006381333931 do wódki\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(0)));
        assertThat(toolResponse(lastContents(), 2, 0).path("error").asString()).contains("nie ma dostępu");

        when(model.generate(any())).thenReturn(response(foreign), response("""
                {"role":"model","parts":[{"text":"Pokazuję propozycję."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Dopnij 4006381333931 do wódki\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals[0].ean").value("4006381333931"))
                .andExpect(jsonPath("$.answer.codeProposals[0].manual").value(true));
    }

    /**
     * „Nie czyta się” ze zdjęciem: kod z opakowania nie jest przypisany, model dostaje artykuł MIX z podobnymi kodami
     * i pokazuje propozycję, osoba zatwierdza, a multikody potwierdzają dopięcie. Dalsza rozmowa idzie z odczytem.
     */
    @Test
    void photoOfUnreadableProductLeadsToCodeLink() throws Exception {
        String mix = "0000061000001";
        addProduct(storeId, mix, "5900398100014", "WODKA SMAKOWA MIX 0,5L");
        multicode(storeId, mix, "5900398100021");
        when(photoReader.read(any())).thenReturn(List.of(new AssistantPhotoReader.Reading("Ogiński", "wódka",
                "wiśnia", "0,5 l", null, List.of("5900398100038", "5900398100039"))));
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"check_code","args":{
                          "ean":"5900398100038"}}}]}"""),
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"propose_code_link","args":{"itm8":"61000001","ean":"5900398100038"}}},
                          {"functionCall":{"name":"propose_code_link","args":{"itm8":"61000001","ean":"5900398100014"}}},
                          {"functionCall":{"name":"propose_code_link","args":{"itm8":"61000001","ean":"2421880012347"}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"To smak z artykułu MIX."}]}"""));

        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        String reply = mvc.perform(multipart(url("/ask")).file(new MockMultipartFile("files", "a.png", "image/png", png))
                        .param("question", "Mam ten towar i się nie czyta").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question.photos", hasSize(1)))
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.codeProposals[0].itm8").value(mix))
                .andExpect(jsonPath("$.answer.codeProposals[0].ean").value("5900398100038"))
                .andExpect(jsonPath("$.answer.codeProposals[0].link").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        JsonNode contents = lastContents();
        JsonNode asked = contents.path(0).path("parts");
        assertThat(asked.path(0).path("text").asString()).contains("Mam ten towar", "odmiana: wiśnia",
                "kod EAN 5900398100038", "zła cyfra kontrolna): 5900398100039");
        assertThat(asked.path(1).path("inline_data").path("mime_type").asString()).isEqualTo("image/png");
        JsonNode checked = toolResponse(contents, 2, 0).path("result");
        assertThat(checked.path("assignedTo").isEmpty()).isTrue();
        assertThat(checked.path("similarCodes").path(0).path("itm8").asString()).isEqualTo(mix);
        assertThat(toolResponse(contents, 4, 1).path("error").asString()).contains("jest już przy artykule");
        assertThat(toolResponse(contents, 4, 2).path("error").asString()).contains("wagi albo sklepu");

        // Zdjęcie widzi tylko autor rozmowy.
        String photoId = JsonPath.read(reply, "$.question.photos[0]");
        assertThat(mvc.perform(get(url("/photos/" + photoId)).cookie(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).isEqualTo(png);
        Cookie clerk = employee("{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"VIEW\"}");
        mvc.perform(get(url("/photos/" + photoId)).cookie(clerk)).andExpect(status().isNotFound());

        // Zatwierdza edycja Wprowadzania danych, drugie zlecenie tego samego kodu odpada. Makro dopięcia czeka
        // w kolejce sklepu na komputer.
        String body = "{\"itm8\":\"" + mix + "\",\"ean\":\"5900398100038\"}";
        mvc.perform(post(links("")).cookie(clerk).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        String linkId = JsonPath.read(mvc.perform(post(links("")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.inMacro").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(links("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());

        // Anulowanie i przywrócenie, oznaczenie ręczne i cofnięcie.
        mvc.perform(delete(links("/" + linkId)).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(links("")).cookie(clerk)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(post(links("/" + linkId + "/restore")).cookie(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(post(links("/" + linkId + "/done")).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.status").value("DONE")).andExpect(jsonPath("$.confirmed").value(false));
        mvc.perform(delete(links("/" + linkId + "/done")).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.status").value("WAITING"));

        multicode(storeId, mix, "5900398100038");
        String conversationId = JsonPath.read(reply, "$.conversation.id");
        mvc.perform(get(url("/conversations/" + conversationId)).cookie(owner))
                .andExpect(jsonPath("$.messages[0].photos[0]").value(photoId))
                .andExpect(jsonPath("$.messages[1].codeProposals[0].link.status").value("DONE"))
                .andExpect(jsonPath("$.messages[1].codeProposals[0].link.confirmed").value(true));

        // Następne pytanie: odczyt zamiast zdjęcia i pokazana propozycja w historii.
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"text":"Tak."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Na pewno?\",\"conversationId\":\"" + conversationId + "\"}"))
                .andExpect(status().isOk());
        JsonNode next = lastContents();
        assertThat(next.path(0).path("parts")).hasSize(1);
        assertThat(next.path(0).path("parts").path(0).path("text").asString()).contains("kod EAN 5900398100038");
        assertThat(next.path(1).path("parts").path(0).path("text").asString())
                .contains("[Pokazana propozycja: kod 5900398100038");

        // Plik, którego nie da się odczytać, i pytanie bez treści.
        mvc.perform(multipart(url("/ask")).file(new MockMultipartFile("files", "a.exe", "image/png", new byte[] {77, 90, 0, 3}))
                        .cookie(owner).with(csrf())).andExpect(status().isBadRequest());
    }

    /**
     * Kod przypięty w sklepie bez dostępu osoby, przy artykule z innym kodem głównym i lokalnym ITM8: wspólny kod
     * z multikodów wskazuje nasz artykuł i pozwala pracownikowi na dopięcie, a tamten sklep nigdzie się nie pojawia.
     */
    @Test
    void codeLinkedInInaccessibleStorePointsToOurArticleSilently() throws Exception {
        String base = "40" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
        String shared = ean13(base);
        String unread = ean13("76" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        String near = ean13(unread.substring(0, 11) + (unread.charAt(11) == '9' ? '8' : '9'));
        String other = createStore();
        String hiddenNumber = jdbc.queryForObject("select number from stores where id = ?::uuid", String.class, other);
        addProduct(other, "0000099000555", unread, "UKRYTY CYDR");
        multicode(other, "0000099000555", shared);
        addProduct(storeId, "0000099000111", "5900398555501", "CYDR NASZ");
        multicode(storeId, "0000099000111", shared);
        Cookie clerk = employee("{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"EDIT\"}");

        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"check_code","args":{"ean":"%1$s"}}},
                          {"functionCall":{"name":"check_code","args":{"ean":"%2$s"}}},
                          {"functionCall":{"name":"propose_code_link","args":{"itm8":"99000111","ean":"%1$s"}}}]}"""
                        .formatted(unread, near)),
                response("""
                        {"role":"model","parts":[{"text":"Kod pasuje do CYDR NASZ."}]}"""));
        String reply = mvc.perform(post(url("/ask")).cookie(clerk).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Nie czyta się\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.codeProposals[0].itm8").value("0000099000111"))
                .andExpect(jsonPath("$.answer.codeProposals[0].manual").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        JsonNode contents = lastContents();
        JsonNode match = toolResponse(contents, 2, 0).path("result").path("matchingArticles");
        assertThat(match).hasSize(1);
        assertThat(match.path(0).path("itm8").asString()).isEqualTo("0000099000111");
        assertThat(match.path(0).path("sharedCodes").asInt()).isEqualTo(1);
        JsonNode close = toolResponse(contents, 2, 1).path("result");
        assertThat(close.has("matchingArticles")).isFalse();
        assertThat(close.path("similarCodes").path(0).path("itm8").asString()).isEqualTo("0000099000111");
        for (String text : List.of(reply, contents.toString())) {
            assertThat(text).doesNotContain("UKRYTY", hiddenNumber, "99000555", other);
        }
    }

    /**
     * Przeniesienie kodu ze złego artykułu: bez zgody osoby propozycji nie ma, z nią jest, także gdy kod dopięło tam
     * wcześniej zlecenie z asystenta, a multikody sklepu jeszcze go tam mają.
     */
    @Test
    void codeMovesFromOtherArticle() throws Exception {
        String wrong = "0000003662646";
        String right = "0000006701314";
        String ean = "5902768673432";
        addProduct(storeId, wrong, "5902768673012", "POMIDOR DAKTYLOWY KL1-SZT 500G");
        addProduct(storeId, right, "5902768673029", "POMIDOR DAKTYLOWY ESP");
        String old = JsonPath.read(mvc.perform(post(links("")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"" + wrong + "\",\"ean\":\"" + ean + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(links("/" + old + "/done")).cookie(owner).with(csrf())).andExpect(status().isOk());
        multicode(storeId, wrong, ean);

        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"propose_code_link","args":{
                          "itm8":"6701314","ean":"5902768673432"}}}]}"""),
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"propose_code_link","args":{
                          "itm8":"6701314","ean":"5902768673432","move":true}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"Zatwierdź dopięcie."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Usunąłem kod, przypnij\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.codeProposals[0].itm8").value(right))
                .andExpect(jsonPath("$.answer.codeProposals[0].movedFrom").value(
                        org.hamcrest.Matchers.containsString(wrong)))
                .andExpect(jsonPath("$.answer.codeProposals[0].link").doesNotExist());
        assertThat(toolResponse(lastContents(), 2, 0).path("error").asString()).contains("move = true");

        String code = "{\"codes\":[{\"itm8\":\"" + right + "\",\"ean\":\"" + ean + "\"%s}]}";
        mvc.perform(post(links("/batch")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(code.formatted(""))).andExpect(status().isConflict());
        mvc.perform(post(links("/batch")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(code.formatted(",\"moved\":true")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].itm8").value(right))
                .andExpect(jsonPath("$[0].status").value("WAITING"));
    }

    /** Artykuł założony po raporcie kartoteki: asystent go widzi i dopina do niego kod po jego EAN-ie. */
    @Test
    void codesAreLinkedToArticleCreatedAfterCatalogReport() throws Exception {
        jdbc.update("""
                insert into product_drafts (id, store_id, ean, name, brand, file_name, created_at)
                values (gen_random_uuid(), ?::uuid, '5902768673111', 'POMIDOR NOWY 500G', 'ESP', 'nowy.txt', now())""",
                storeId);
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"find_articles","args":{
                          "query":"pomidor nowy"}}}]}"""),
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"propose_code_link","args":{
                            "itm8":"5902768673111","ean":"5902768673432"}}},
                          {"functionCall":{"name":"propose_promo_codes","args":{
                            "code":"5902768673111","percents":[30]}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"Zatwierdź dopięcie."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Dopnij 5902768673432 do pomidora nowego\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(2)))
                .andExpect(jsonPath("$.answer.codeProposals[0].newArticle").value(true))
                .andExpect(jsonPath("$.answer.codeProposals[0].itm8").value("5902768673111"));
        assertThat(toolResponse(lastContents(), 2, 0).path("result").path("newArticles").path(0).path("ean").asString())
                .isEqualTo("5902768673111");
        mvc.perform(post(links("/batch")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"5902768673111\",\"ean\":\"5902768673432\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].newArticle").value(true))
                .andExpect(jsonPath("$[0].status").value("WAITING"));
    }

    /** „Usuń kod”: zwykły znika, przy priorytetowym widać nowy priorytet, a jedyny kod kończy się pytaniem o artykuł. */
    @Test
    void codeRemovalDependsOnOtherCodesAndStock() throws Exception {
        multicode(storeId, ITM8, "5900398100038");
        quick(owner, "\"command\":\"DELETE_CODE\",\"code\":\"5900398100038\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals", hasSize(1)))
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].removal").value(true))
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].itm8").value(ITM8))
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].newPriority").doesNotExist());
        quick(owner, "\"command\":\"DELETE_CODE\",\"code\":\"5900398023634\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals[0].newPriority").value("5900398100038"));

        // Jedyny kod: przy stanie 0 pytanie o cały artykuł, ze stanem odmowa.
        addProduct(storeId, "0000099000001", "5901234123457", "PIWO JASNE 0,5L");
        quick(owner, "\"command\":\"DELETE_CODE\",\"code\":\"5901234123457\"").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("3")));
        jdbc.update("update products set stock = 0 where store_id = ?::uuid and itm8 = '0000099000001'", storeId);
        quick(owner, "\"command\":\"DELETE_CODE\",\"code\":\"5901234123457\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.codeProposals", hasSize(0)))
                .andExpect(jsonPath("$.reply.answer.deleteProposals[0].deletion.itm8").value("0000099000001"));
        mvc.perform(post(links("/batch")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"0000099000001\",\"ean\":\"5901234123457\",\"removal\":true}]}"))
                .andExpect(status().isConflict());
        quick(owner, "\"command\":\"DELETE_CODE\",\"code\":\"4006381333931\"").andExpect(status().is4xxClientError());
    }

    /** Artykuł potwierdzony, ale jeszcze bez raportu kartoteki: te same polecenia i przecena co na zwykłym. */
    @Test
    void pendingArticleWorksLikeCatalogOne() throws Exception {
        String ean = "5902768673111";
        jdbc.update("""
                insert into product_drafts (id, store_id, ean, name, brand, file_name, created_at)
                values (gen_random_uuid(), ?::uuid, ?, 'POMIDOR NOWY 500G', 'ESP', 'nowy.txt', now())""",
                storeId, ean);
        String code = "\"code\":\"" + ean + "\"";
        quick(owner, "\"command\":\"ARTICLE\"," + code).andExpect(status().isOk());
        quick(owner, "\"command\":\"PROMO_CODES\"," + code).andExpect(status().isOk());
        quick(owner, "\"command\":\"PRICE\",\"price\":4.99," + code).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.promoProposals[0].promotion.itm8").value(ean));
        quick(owner, "\"command\":\"PROMOTION\",\"price\":3.99,\"to\":\"" + LocalDate.now().plusDays(3) + "\"," + code)
                .andExpect(status().isOk()).andExpect(jsonPath("$.reply.answer.promoProposals", hasSize(1)));
        quick(owner, "\"command\":\"BLOCK\"," + code).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.saleFixProposals[0].fix.tillCode").value(1));
        quick(owner, "\"command\":\"PLU\",\"weighed\":true," + code).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.pluProposals[0].itm8").value(ean));
        quick(owner, "\"command\":\"DELETE_CODE\"," + code).andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.answer.deleteProposals[0].deletion.itm8").value(ean));
        quick(owner, "\"command\":\"SALES\"," + code).andExpect(status().isConflict());
        mvc.perform(post("/api/stores/" + storeId + "/price-markdowns").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"" + ean + "\",\"newPrice\":2.99,"
                                + "\"validFrom\":\"" + LocalDate.now() + "\",\"validTo\":\"" + LocalDate.now().plusDays(2)
                                + "\"}"))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$[0].name").value("POMIDOR NOWY 500G"));
    }

    /** Excel, Word i CSV idą do odczytu jako tekst, w rozmowie zostają z nazwą, a pobiera się je jako załącznik. */
    @Test
    void anyFileGoesWithQuestion() throws Exception {
        when(model.generate(any())).thenReturn(response("{\"role\":\"model\",\"parts\":[{\"text\":\"Mam listę.\"}]}"));
        String reply = mvc.perform(multipart(url("/ask")).file(new MockMultipartFile("files", "zamówienie.csv",
                        "text/csv", "EAN;Ilość\n5900398023634;12".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .param("question", "Co tu jest?").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question.photos", hasSize(0)))
                .andExpect(jsonPath("$.question.files[0].name").value("zamówienie.csv"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String id = JsonPath.read(reply, "$.question.files[0].id");
        mvc.perform(get(url("/photos/" + id)).cookie(owner)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")));
    }

    /**
     * Producent zmienił numerację (Kinga: 5901268… na 5908456…), a marka w kartotece jest ucięta: pracownik dopina kod,
     * gdy pada pierwsze słowo marki albo gdy inne artykuły marki mają już ten początek kodu. Pole marki bez marki
     * („KOMPL”) niczego nie potwierdza.
     */
    @Test
    void newProducerPrefixIsConfirmedByBrand() throws Exception {
        String tonic = "0000099019207";
        addProduct(storeId, tonic, "5901268006115", "KINGA PIEN.WODA TONIC 250ML");
        brand(tonic, "KINGA PIEN");
        Cookie clerk = employee("{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"EDIT\"}");

        askForTonic(clerk, "kinga tonic water250ml", 1);
        askForTonic(clerk, "tonic 250 ml", 0);
        askForTonic(clerk, "tonic kingala 250 ml", 0);

        List<String> siblings = List.of("0000099035101", "0000099035102", "0000099033685");
        List<String> eans = List.of("5908456334029", "5908456334036", "5908456334173");
        for (int i = 0; i < siblings.size(); i++) {
            addProduct(storeId, siblings.get(i), eans.get(i), "WODA " + i);
            brand(siblings.get(i), i == 0 ? "**KINGA PI" : "KINGA PIEN");
        }
        askForTonic(clerk, "tonic 250 ml", 1);

        for (String itm8 : List.of(tonic, siblings.get(0), siblings.get(1), siblings.get(2))) {
            brand(itm8, "KOMPL");
        }
        askForTonic(clerk, "tonic 250 ml", 0);
    }

    private void askForTonic(Cookie user, String question, int proposals) throws Exception {
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[{"functionCall":{"name":"propose_code_link","args":{
                          "itm8":"99019207","ean":"5908456336115"}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"Gotowe."}]}"""));
        mvc.perform(post(url("/ask")).cookie(user).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.codeProposals", hasSize(proposals)))
                .andExpect(jsonPath("$.answer.codeProposals[0].manual").doesNotExist());
    }

    private void brand(String itm8, String brand) {
        jdbc.update("update products set brand = ? where store_id = ?::uuid and itm8 = ?", brand, storeId, itm8);
    }

    private static String ean13(String twelve) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (twelve.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return twelve + (10 - sum % 10) % 10;
    }

    /** Towaru nie ma u nas: dane z innego sklepu osoby, karta tylko z uprawnieniem w tamtym sklepie. */
    @Test
    void articleFromOtherAccessibleStore() throws Exception {
        String own = storeId;
        String other = createStore();
        String hidden = createStore();
        String name = "SOK UNIKAT" + ThreadLocalRandom.current().nextInt(100_000, 999_999);
        addProduct(other, "0000061000009", "5900398200011", name + " 1L");
        addProduct(hidden, "0000061000008", "5900398200028", name + " 2L");
        String otherNumber = jdbc.queryForObject("select number from stores where id = ?::uuid", String.class, other);

        String roleId = TestRanks.role(jdbc, "{\"ASSISTANT\":\"VIEW\",\"SALES\":\"VIEW\"}");
        String username = "as" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, own);
        TestRanks.join(jdbc, userId, other);
        Cookie employee = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);

        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"find_articles","args":{"query":"%1$s"}}},
                          {"functionCall":{"name":"find_in_other_stores","args":{"query":"%1$s"}}},
                          {"functionCall":{"name":"article_details","args":{"itm8":"61000009","store":"%2$s"}}},
                          {"functionCall":{"name":"article_details","args":{"itm8":"61000009","store":"1"}}}]}"""
                        .formatted(name, otherNumber)),
                response("""
                        {"role":"model","parts":[{"text":"Jest w innym sklepie."}]}"""));
        mvc.perform(post(url("/ask")).cookie(employee).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Czy mamy ten sok?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.articles", hasSize(1)))
                .andExpect(jsonPath("$.answer.articles[0].itm8").value("0000061000009"))
                .andExpect(jsonPath("$.answer.articles[0].store.number").value(otherNumber));

        JsonNode contents = lastContents();
        assertThat(toolResponse(contents, 2, 0).path("result").path("items").isEmpty()).isTrue();
        JsonNode found = toolResponse(contents, 2, 1).path("result").path("found");
        assertThat(found).hasSize(1);
        assertThat(found.path(0).path("store").asString()).isEqualTo(otherNumber);
        assertThat(toolResponse(contents, 2, 3).path("error").asString()).contains("Nie ma innego sklepu");
    }

    /** 31.12.2026: numer lokalny łopatki z innego sklepu otworzył u nas kartę świeczki. */
    @Test
    void localNumberOfOtherStoreDoesNotOpenOurArticle() throws Exception {
        String other = createStore();
        String name = "LOPATKA" + ThreadLocalRandom.current().nextInt(100_000, 999_999);
        addProduct(other, "0000099000324", "2405930000000", name + " B/K LS");
        addProduct(storeId, "0000099000324", "5905548949079", "SWIECZKA CYFERKA KONTUR 9");
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"find_in_other_stores","args":{"query":"%s"}}},
                          {"functionCall":{"name":"article_details","args":{"itm8":"0000099000324"}}},
                          {"functionCall":{"name":"find_articles","args":{"query":"99000324"}}},
                          {"functionCall":{"name":"article_details","args":{"itm8":"99000324"}}}]}"""
                        .formatted(name)),
                response("""
                        {"role":"model","parts":[{"text":"Nie mamy łopatki."}]}"""));
        mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"załóż łopatkę\"}"))
                .andExpect(status().isOk());

        JsonNode contents = lastContents();
        assertThat(toolResponse(contents, 2, 1).path("error").asString()).contains("numer lokalny");
        // Po znalezieniu w naszej kartotece (z nazwą) numer jest już nasz.
        assertThat(toolResponse(contents, 2, 3).path("result").path("name").asString()).startsWith("SWIECZKA");
    }

    /**
     * Towaru nie ma wcale: model pokazuje propozycję kartoteki (znany kod i kod wagi odrzuca), formularz wypełnia się
     * z innego sklepu osoby, a założona kartoteka widać przy propozycji po powrocie do rozmowy.
     */
    @Test
    void unknownProductLeadsToNewArticle() throws Exception {
        String own = storeId;
        String other = createStore();
        for (String store : List.of(own, other)) {
            nomenclature(store);
        }
        addProduct(other, "0000061000077", "5900398300070", "NAPOJ ENERG. MANGO");
        jdbc.update("update products set brand = 'MARKA', nomenclature = '660101', vat_code = 1, unit = 'L', "
                + "net_content = 0.5 where store_id = ?::uuid", other);
        when(model.generate(any())).thenReturn(
                response("""
                        {"role":"model","parts":[
                          {"functionCall":{"name":"propose_new_article","args":{"product":"napój energetyczny mango",
                            "brand":"Marka","size":"0,5 l puszka","ean":"5900398300070","deposit":true}}},
                          {"functionCall":{"name":"propose_new_article","args":{"product":"napój energetyczny mango",
                            "ean":"5900398300070"}}},
                          {"functionCall":{"name":"propose_new_article","args":{"product":"wódka","ean":"5900398023634"}}},
                          {"functionCall":{"name":"propose_new_article","args":{"product":"ser","ean":"2400100000005"}}},
                          {"functionCall":{"name":"propose_new_article","args":{"product":"baton"}}},
                          {"functionCall":{"name":"propose_new_article","args":{"product":"ser gouda","weighed":true}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"Nie mamy tego towaru."}]}"""));
        String reply = mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Nie czyta się\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.articleProposals", hasSize(2)))
                .andExpect(jsonPath("$.answer.articleProposals[0].ean").value("5900398300070"))
                .andExpect(jsonPath("$.answer.articleProposals[0].deposit").value(true))
                .andExpect(jsonPath("$.answer.articleProposals[0].order").doesNotExist())
                .andExpect(jsonPath("$.answer.articleProposals[1].weighed").value(true))
                .andReturn().getResponse().getContentAsString();
        JsonNode contents = lastContents();
        assertThat(toolResponse(contents, 2, 2).path("error").asString()).contains("WODKA OGINSKI");
        assertThat(toolResponse(contents, 2, 3).path("error").asString()).contains("weighed");
        assertThat(toolResponse(contents, 2, 4).path("error").asString()).contains("kodu EAN");

        String newArticles = "/api/stores/" + own + "/new-articles";
        String draftRequest = "{\"ean\":\"5900398300070\",\"name\":\"napój energetyczny mango\",\"brand\":\"Marka\","
                + "\"size\":\"0,5 l puszka\",\"weighed\":false,\"deposit\":true}";
        mvc.perform(post(newArticles + "/draft").cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(draftRequest)).andExpect(status().isForbidden());
        mvc.perform(post(newArticles + "/draft").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(draftRequest))
                .andExpect(status().isOk())
                // Bez AI: nazwa z opakowania, nie z innego sklepu; jego podrodzina i ceny są do sprawdzenia.
                .andExpect(jsonPath("$.name").value("NAPOJ ENER MANGO PUSZKA 500ML"))
                .andExpect(jsonPath("$.brand").value("Marka"))
                .andExpect(jsonPath("$.unit").value("L"))
                .andExpect(jsonPath("$.netContent").value(0.5))
                .andExpect(jsonPath("$.subfamilyCode").value("660101"))
                .andExpect(jsonPath("$.subfamilyProposals[0]").value("660101"))
                .andExpect(jsonPath("$.purchasePrice").value(5))
                .andExpect(jsonPath("$.vatPercent").value(23))
                .andExpect(jsonPath("$.salePrice").value(9.99))
                .andExpect(jsonPath("$.checks", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.startsWith("Podrodzina 660101 jak w sklepie"))))
                .andExpect(jsonPath("$.deposit").value(true))
                .andExpect(jsonPath("$.notes[0]").value(org.hamcrest.Matchers.containsString("ma ten towar")));
        // Towar z innego sklepu opisuje AI jak we Wprowadzaniu danych.
        when(suggestionModel.available()).thenReturn(true);
        when(suggestionModel.name()).thenReturn("test");
        when(suggestionModel.namingModel()).thenReturn("test");
        when(suggestionModel.suggest(any(), any())).thenReturn(List.of(new SuggestionModel.Answer(0,
                "Napój mango Marka", "Marka", "660101", List.of(), 0.9, "L", new java.math.BigDecimal("0.5"), true)));
        mvc.perform(post(newArticles + "/draft").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(draftRequest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("MARKA NAPOJ MANGO 500ML"))
                .andExpect(jsonPath("$.brand").value("MARKA"));
        // Na wagę zawsze kilogram.
        when(suggestionModel.suggest(any(), any())).thenReturn(List.of(new SuggestionModel.Answer(0, "Ser Gouda",
                "Mlekovita", "660101", List.of(), 0.9, "kg", new java.math.BigDecimal("2.5"), false)));
        mvc.perform(post(newArticles + "/draft").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ser gouda\",\"weighed\":true,\"deposit\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unit").value("kg"))
                .andExpect(jsonPath("$.netContent").value(1))
                .andExpect(jsonPath("$.subfamilyProposals[0]").value("660101"));

        String supplierId = jdbc.queryForObject("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '0152',
                    'GOBARTO', '5252344078') returning id::text""", String.class, own);
        String order = """
                {"proposalId":"%s","ean":"5900398300070","name":"NAPOJ MANGO","brand":"MARKA","unit":"L",
                 "netContent":0.5,"subfamilyCode":"660101","vatPercent":23,"purchasePrice":2.49,"salePrice":3.99,
                 "supplierId":"%s","weighed":false}""".formatted(
                JsonPath.<String>read(reply, "$.answer.articleProposals[0].id"), supplierId);
        // Bez agenta serwer nie ma jak zapisać pliku w sklepie.
        mvc.perform(post(newArticles).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(order)).andExpect(status().isConflict());
        mvc.perform(put("/api/stores/" + own + "/agents/settings").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}")).andExpect(status().isOk());
        mvc.perform(post(newArticles).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(order)).andExpect(status().isCreated());
        mvc.perform(get(url("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[1].articleProposals[0].order.name").value("NAPOJ MANGO"))
                .andExpect(jsonPath("$.messages[1].articleProposals[0].order.status").value("LOADING"))
                .andExpect(jsonPath("$.messages[1].articleProposals[1].order").doesNotExist());
    }

    private void nomenclature(String store) {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 3, 3, 0, 0) returning id::text""", String.class, store);
        for (String code : List.of("66", "6601", "660101")) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                    values (?::uuid, ?, ?, (select id from nomenclatures where store_id = ?::uuid and code = ?), ?,
                        ?::uuid)""", store, code,
                    code.length() == 2 ? "REGION" : code.length() == 4 ? "FAMILY" : "SUBFAMILY", store,
                    code.substring(0, code.length() - 2), "Pozycja " + code, nomenclatureImport);
        }
    }

    private void addProduct(String store, String itm8, String ean, String name) {
        List<String> imports = jdbc.queryForList("select id::text from product_imports where store_id = ?::uuid",
                String.class, store);
        String productImport = !imports.isEmpty() ? imports.getFirst() : jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, purchase_price, sale_price, stock, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, 5, 9.99, 3, true, ?::uuid, ?::uuid)""", store, itm8, ean, name,
                productImport, productImport);
    }

    private void multicode(String store, String itm8, String ean) {
        String codeImport = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, missing_count)
                values (?::uuid, 'multikody.xlsx', now(), 1, 1, 0, 0) returning id::text""", String.class, store);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, name, prio, first_import_id, last_import_id)
                values (?::uuid, ?, ?, 'MIX', false, ?::uuid, ?::uuid)""", store, itm8, ean, codeImport, codeImport);
    }

    /** Rozmowa z ostatniego zapytania do modelu. */
    private JsonNode lastContents() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        return json.valueToTree(bodies.getValue()).path("contents");
    }

    private static JsonNode toolResponse(JsonNode contents, int message, int part) {
        return contents.path(message).path("parts").path(part).path("functionResponse").path("response");
    }

    private String links(String path) {
        return "/api/stores/" + storeId + "/product-code-links" + path;
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/assistant" + path;
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String body = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private Cookie employee(String permissions) throws Exception {
        String roleId = TestRanks.role(jdbc, permissions);
        String username = "as" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
