package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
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

    @MockitoBean
    AssistantModel model;

    private Cookie owner;
    private String storeId;
    private LocalDate day;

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
        assertThat(tools.findValuesAsString("name")).containsExactlyInAnyOrder("find_articles", "find_nomenclature");

        // Rozmowa innej osoby jest niewidoczna.
        String reply = mvc.perform(post(url("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Cześć\"}"))
                .andReturn().getResponse().getContentAsString();
        String conversationId = JsonPath.read(reply, "$.conversation.id");
        mvc.perform(get(url("/conversations/" + conversationId)).cookie(onlyAssistant))
                .andExpect(status().isNotFound());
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
