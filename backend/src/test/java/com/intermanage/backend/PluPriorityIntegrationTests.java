package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * PLU na kodzie priorytetowym: lista artykułów rejonów 32 i 33 z pustym PLU w raporcie kartoteki, makro z przeniesieniem
 * starego PLU z innego kodu wagi, zlecenie na komputer sklepu i artykuł pominięty przez makro.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.agent.plu-priority-macro.enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PluPriorityIntegrationTests {

    private static final String CHEESE = "0000007101500";
    private static final String HAM = "0000007101501";
    private static final String PACKED = "0000007101502";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep PLU\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        storeId = JsonPath.read(json, "$.id");
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 6, 6, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        // Ser: PLU było na starym kodzie wagi 2429840000000, priorytetowy 2429843000000 bez PLU.
        product(productImport, CHEESE, "2429843000000", "*SER PIORKO 3XOK.2,6KG", "32 41 01", "", false);
        product(productImport, HAM, "2405770000000", "SZYNKA Z SER", "33 10 02", "", true);
        // Pakowany ser z EAN-em producenta: PLU dla wagi tylko ręcznie.
        product(productImport, PACKED, "5900000000001", "SER PAKOWANY", "32 41 02", "", true);
        // Z PLU, raport bez kolumny PLU i inny rejon: poza listą.
        product(productImport, "0000007101503", "2405780000000", "BOCZEK", "33 10 01", "1007", true);
        product(productImport, "0000007101504", "2405790000000", "KIELBASA", "33 10 01", null, true);
        product(productImport, "0000007101505", "2405800000000", "JABLKA LUZ", "45 01 01", "", true);
        String codes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows) values (?::uuid, 'm.xlsx', 3)
                returning id::text""", String.class, storeId);
        code(codes, CHEESE, "2429843000000", true, true);
        code(codes, CHEESE, "2429840000000", false, true);
        code(codes, CHEESE, "5901234567890", false, true);
        code(codes, CHEESE, "2429841000000", false, false);
    }

    @Test
    void listsArticlesWithoutPluOnPriorityCode() throws Exception {
        mvc.perform(get(url("")).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.withPlu").value(1))
                .andExpect(jsonPath("$.unknown").value(1))
                .andExpect(jsonPath("$.automatic").value(false))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].otherEans[0]").value("2429840000000"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].otherEans.length()").value(1))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].active").value(false))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].status").value("TODO"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + PACKED + "')].manual").isNotEmpty());
    }

    @Test
    void macroMovesPluAndArticleWaitsForReport() throws Exception {
        String body = mvc.perform(post(url("/macro")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(itm8s(CHEESE)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String macro = JsonPath.read(body, "$.macro");
        assertThat(macro).contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a2429843000000{Enter}")
                .contains("WEBIFDBLROW|Mercalys|dgDetail|2429840000000|")
                .contains("WEBCLICK|Mercalys|btnB7_SupprimerPLU_LnkBouton")
                .contains("WEBKEY|Mercalys|lstZ11_SectionPLUCode_TxtBox|^a1{Tab}")
                .contains("WEBKEY|Mercalys|lstZ37_FormatEtiq_TxtBox|^a83{Tab}")
                .doesNotContain("5901234567890").doesNotContain("2429841000000");
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].status").value("WAITING"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].run.source").value("MACRO"));

        // EAN priorytetowy spoza kodów wagi: makro go nie zrobi.
        mvc.perform(post(url("/macro")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(itm8s(PACKED)))
                .andExpect(status().isConflict());
        // Ręcznie można oznaczyć każdy.
        mvc.perform(post(url("/runs")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(itm8s(PACKED)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.macro").doesNotExist());
    }

    @Test
    void computerMacroSkippedArticleComesBackWithReason() throws Exception {
        String agent = addAgent("Biuro");
        poll(agent);
        String job = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/agent-macros/plu-priorities")
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + CHEESE + "\",\"" + HAM + "\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OFFERED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("select kind from agent_macro_jobs where id = ?::uuid", String.class, job))
                .isEqualTo("PLU_PRIORITY");
        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Pominięto 7101501: na liście"
                + " kodów EAN nie ma kodu priorytetowego 2405770000000\",\"codes\":[\"1012\"]}")
                .andExpect(status().isNoContent());
        String failure = null;
        for (int i = 0; i < 50 && failure == null; i++) {
            Thread.sleep(100);
            failure = jdbc.queryForObject("select max(failure) from plu_priority_runs where job_id = ?::uuid",
                    String.class, job);
        }
        assertThat(failure).startsWith("na liście kodów EAN");
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + HAM + "')].status").value("FAILED"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].status").value("WAITING"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + CHEESE + "')].run.source").value("MACRO"));
    }

    /** Kody PLU, kaucje i ceny z plików .PRO zlecone z przeglądarki; to, co idzie do linii makra, jest sprawdzane. */
    @Test
    void dataEntryMacrosRunOnStoreComputer() throws Exception {
        String agent = addAgent("Biuro");
        poll(agent);
        String macros = "/api/stores/" + storeId + "/agent-macros";
        String plu = JsonPath.read(mvc.perform(post(macros + "/plu-codes").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items":[{"ean":"2400001000005","deposit":null},{"ean":"2400002000004","deposit":70}],
                                 "section":"1","labelFormat":"83","pluType":"2","shelfLifeDays":10}"""))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        String deposits = JsonPath.read(mvc.perform(post(macros + "/deposits").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"ean\":\"5900000000001\",\"deposit\":80}]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        String pro = JsonPath.read(mvc.perform(post(macros + "/pro-import").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"files":[{"code":"482101","name":"3-12","dateFrom":"2026-12-03",
                                 "dateTo":"2026-12-12","path":"N:\\\\ALOA\\\\PRO\\\\IMPORT\\\\3-12.PRO"}]}"""))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForList("select kind || ':' || steps_total from agent_macro_jobs where id in "
                + "(?::uuid, ?::uuid, ?::uuid) order by kind", String.class, plu, deposits, pro))
                .containsExactly("DEPOSIT:0", "PLU_CODES:2", "PRO_IMPORT:1");
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, pro))
                .contains("FILEOPEN|N:\\ALOA\\PRO\\IMPORT\\3-12.PRO|30000");

        mvc.perform(post(macros + "/pro-import").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"files":[{"code":"482101","name":"3-12","dateFrom":"2026-12-03",
                                 "dateTo":"2026-12-12","path":"N:\\\\x.PRO|WINCLOSE"}]}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(post(macros + "/plu-codes").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"ean":"24000010|0005"}],"section":"1","labelFormat":"83","pluType":"2"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(post(macros + "/deposits").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"ean\":\"5900000000001\",\"deposit\":null}]}"))
                .andExpect(status().isBadRequest());
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/plu-priorities" + path;
    }

    private static String itm8s(String... itm8s) {
        return "{\"itm8s\":[" + String.join(",", List.of(itm8s).stream().map(code -> "\"" + code + "\"").toList())
                + "]}";
    }

    private void product(String productImport, String itm8, String ean, String name, String nomenclature, String plu,
            boolean active) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, plu, active, priority_ean,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, ?, ?, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, nomenclature, plu, active, productImport, productImport);
    }

    private void code(String codeImport, String itm8, String ean, boolean prio, boolean current) {
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, current, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?, ?, ?::uuid, ?::uuid)""", storeId, itm8, ean, prio, current, codeImport,
                codeImport);
    }

    private String addAgent(String name) throws Exception {
        String body = mvc.perform(post("/api/stores/" + storeId + "/agents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> keys = JsonPath.read(body, "$.agents[?(@.key)].key");
        return keys.getFirst();
    }

    private void poll(String key) throws Exception {
        agentPost(key, "/macro-jobs/poll", "{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"1.05\"}").andExpect(status().isOk());
    }

    private ResultActions agentPost(String key, String path, String body) throws Exception {
        var request = post("/api/store-agent" + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + key);
        if (!body.isEmpty()) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }
}
