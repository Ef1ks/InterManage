package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.entity.AiFeature;
import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.assistant.component.AssistantWebCleanup;
import com.intermanage.backend.assistant.component.AssistantWebModel;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asystent w internecie: do wyszukiwarki idzie samo hasło, wynik ze źródłami stoi osobno, odpowiedź bez źródeł się nie
 * liczy, a limity (3 na pytanie, miesięczny), adres tylko od osoby i brak przepisywania na Kartę PLU pilnuje serwer.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.assistant.web.monthly-searches=5000"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AssistantWebIntegrationTests {

    private static final String FOUND = """
            {"candidates":[{"content":{"parts":[{"text":"Produkuje ją **Browar X**."}]},"groundingMetadata":{
              "webSearchQueries":["piwo x producent"],
              "searchEntryPoint":{"renderedContent":"<div>podpowiedzi</div>"},
              "groundingChunks":[{"web":{"uri":"https://browar.example/x","title":"browar.example"}},
                {"web":{"uri":"https://browar.example/x","title":"browar.example"}},
                {"web":{"uri":"javascript:alert(1)","title":"zły"}}]}}]}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    AiUsageMeter meter;

    @Autowired
    AssistantWebCleanup cleanup;

    @MockitoBean
    AssistantModel model;

    @MockitoBean
    AssistantWebModel web;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.update("delete from ai_usage");
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        when(model.configured()).thenReturn(true);
    }

    @AfterEach
    void clean() {
        jdbc.update("delete from ai_usage");
    }

    @Test
    void showsWebResultWithSourcesSeparatelyAndClearsItAfterTwoYears() throws Exception {
        when(model.generate(any())).thenReturn(call("search_web", "{\"query\":\"piwo x producent\"}"),
                text("Tego piwa nie ma u nas w kartotece."), text("Tak jak wyżej."));
        when(web.generate(any())).thenReturn(json.readTree(FOUND));

        String reply = ask("Znajdź w internecie, kto robi piwo X? Sprzedaliśmy 70 szt.", null);
        assertThat((String) JsonPath.read(reply, "$.answer.content")).isEqualTo("Tego piwa nie ma u nas w kartotece.");
        assertThat((String) JsonPath.read(reply, "$.answer.webResults[0].text")).isEqualTo("Produkuje ją **Browar X**.");
        assertThat((String) JsonPath.read(reply, "$.answer.webResults[0].suggestions"))
                .isEqualTo("<div>podpowiedzi</div>");
        assertThat((Integer) JsonPath.read(reply, "$.answer.webResults[0].sources.length()")).isEqualTo(1);

        // Do internetu idzie samo hasło, bez pytania osoby.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(web).generate(sent.capture());
        String body = json.writeValueAsString(sent.getValue());
        assertThat(body).contains("piwo x producent", "google_search").doesNotContain("70 szt");

        String conversation = JsonPath.read(reply, "$.conversation.id");
        ask("A gdzie?", conversation);
        assertThat(lastBody()).contains("Pokazane z internetu").contains("Browar X");

        cleanup.cleanUp();
        messages(conversation).andExpect(jsonPath("$.messages[1].webResults", hasSize(1)));
        jdbc.update("update assistant_messages set created_at = now() - interval '25 months' "
                + "where conversation_id = ?::uuid", conversation);
        cleanup.cleanUp();
        messages(conversation).andExpect(jsonPath("$.messages[1].webResults", hasSize(0)))
                .andExpect(jsonPath("$.messages[1].content").value("Tego piwa nie ma u nas w kartotece."));
    }

    @Test
    void answerWithoutSourcesIsNotShownAsInternet() throws Exception {
        when(model.generate(any())).thenReturn(call("search_web", "{\"query\":\"piwo x\"}"), text("Nie ma wyniku."));
        when(web.generate(any())).thenReturn(text("Z pamięci: Browar Y."));

        String reply = ask("Znajdź w internecie, kto robi piwo X?", null);
        assertThat((Integer) JsonPath.read(reply, "$.answer.webResults.length()")).isZero();
        assertThat(lastBody()).contains("nic nie znaleziono").doesNotContain("Browar Y");
    }

    @Test
    void searchesOnlyWhenPersonAsksForInternet() throws Exception {
        JsonNode search = call("search_web", "{\"query\":\"piwo x\"}");
        when(model.generate(any())).thenReturn(search, text("Nie wiem."), search, text("Nie szukam."),
                text("O jakie piwo chodzi?"), search, text("Gotowe."), search, text("Nie szukam."));
        when(web.generate(any())).thenReturn(json.readTree(FOUND));

        ask("Kto robi piwo X?", null);
        assertThat(lastBody()).contains("Osoba nie poprosiła o szukanie");
        ask("Nie szukaj w internecie, kto robi piwo X?", null);
        verify(web, never()).generate(any());

        // Prośba sprzed pytania asystenta dalej obowiązuje, ale tylko do pierwszego wyniku.
        String conversation = JsonPath.read(ask("poszukaj winternecie producenta", null), "$.conversation.id");
        ask("Piwo X", conversation);
        verify(web, times(1)).generate(any());
        ask("A piwo Y?", conversation);
        verify(web, times(1)).generate(any());
    }

    @Test
    void stopsAfterThreeSearchesInQuestion() throws Exception {
        JsonNode search = call("search_web", "{\"query\":\"piwo x\"}");
        when(model.generate(any())).thenReturn(search, search, search, search, text("Gotowe."));
        when(web.generate(any())).thenReturn(json.readTree(FOUND));

        ask("Znajdź w internecie, kto robi piwo X?", null);
        verify(web, times(3)).generate(any());
        assertThat(lastBody()).contains("Koniec wyszukiwań w internecie");
    }

    @Test
    void monthlyLimitCountsSearchesOfAllStores() throws Exception {
        meter.record(AiFeature.WEB_SEARCH, "gemini-3.8-flash", json.readTree(FOUND));
        assertThat(jdbc.queryForObject("select sum(web_searches) from ai_usage", Integer.class)).isEqualTo(1);
        jdbc.update("update ai_usage set web_searches = 5000");
        when(model.generate(any())).thenReturn(call("search_web", "{\"query\":\"piwo x\"}"), text("Limit."));

        ask("Znajdź w internecie, kto robi piwo X?", null);
        verify(web, never()).generate(any());
        assertThat(lastBody()).contains("Limit wyszukiwań w internecie");
    }

    @Test
    void readsOnlyAddressWrittenByPerson() throws Exception {
        when(web.generate(any())).thenReturn(json.readTree("""
                {"candidates":[{"content":{"parts":[{"text":"Karton ma 12 szt."}]},"urlContextMetadata":{"urlMetadata":[
                  {"retrievedUrl":"https://producent.example/karta","urlRetrievalStatus":"URL_RETRIEVAL_STATUS_SUCCESS"}
                ]}}]}"""));
        when(model.generate(any())).thenReturn(
                call("read_web_page", "{\"url\":\"https://producent.example/karta?marza=17\",\"question\":\"karton\"}"),
                call("read_web_page", "{\"url\":\"https://producent.example/karta\",\"question\":\"karton\"}"),
                text("Jest na stronie."));

        String reply = ask("Ile sztuk w kartonie? https://producent.example/karta.", null);
        verify(web).generate(any());
        assertThat((String) JsonPath.read(reply, "$.answer.webResults[0].kind")).isEqualTo("PAGE");
        assertThat((String) JsonPath.read(reply, "$.answer.webResults[0].sources[0].url"))
                .isEqualTo("https://producent.example/karta");
    }

    @Test
    void compositionFromInternetDoesNotReachPluCard() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, unit, purchase_price, sale_price, stock, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, '0000061462142', '5900398023634', 'SER X', 'kg', 25.49, 39.99, 12, true,
                    ?::uuid, ?::uuid)""", storeId, productImport, productImport);
        String fromWeb = "{\"itm8\":\"61462142\",\"composition\":\"mleko, sól\"}";
        when(web.generate(any())).thenReturn(json.readTree(FOUND));
        when(model.generate(any())).thenReturn(call("search_web", "{\"query\":\"ser x skład\"}"),
                call("propose_plu_code", fromWeb), text("Poproszę o zdjęcie etykiety."),
                call("propose_plu_code", fromWeb), text("Zatwierdź."));

        String reply = ask("Znajdź w internecie skład sera X i wpisz do PLU", null);
        assertThat((Integer) JsonPath.read(reply, "$.answer.pluProposals.length()")).isZero();

        // Skład wpisany przez osobę przechodzi, także po szukaniu w internecie.
        String second = ask("Skład: Mleko, sól", JsonPath.read(reply, "$.conversation.id"));
        assertThat((Integer) JsonPath.read(second, "$.answer.pluProposals.length()")).isEqualTo(1);
    }

    private String ask(String question, String conversationId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("question", question);
        body.put("conversationId", conversationId);
        return mvc.perform(post("/api/stores/" + storeId + "/assistant/ask").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private org.springframework.test.web.servlet.ResultActions messages(String conversation) throws Exception {
        return mvc.perform(get("/api/stores/" + storeId + "/assistant/conversations/" + conversation).cookie(owner))
                .andExpect(status().isOk());
    }

    /** Rozmowa z ostatniego zapytania do modelu, bez instrukcji. */
    private String lastBody() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        return json.writeValueAsString(bodies.getValue().get("contents"));
    }

    private JsonNode call(String name, String args) {
        return json.readTree("{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"functionCall\":{\"name\":\""
                + name + "\",\"args\":" + args + "}}]}}]}");
    }

    private JsonNode text(String text) {
        return json.readTree("{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"" + text
                + "\"}]}}]}");
    }
}
