package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Protokół z asystenta: propozycja z towarami po kodzie i nazwie, plik w folderze protokołów i jedno makro. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.agent.plu-priority-macro.enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class StoreProtocolIntegrationTests {

    private static final String CAKE = "0000061462142";
    private static final String MILK = "0000061462143";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    AssistantModel model;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep protokołów\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 2, 2, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(imported, CAKE, "5900398100014", "CIASTKA MASLANE 100G", "3");
        product(imported, MILK, "5900398100038", "MLEKO SWIEZE 1L", "20");
        when(model.configured()).thenReturn(true);
    }

    @Test
    void approvedProtocolMakesOneFileAndOneMacro() throws Exception {
        String reply = propose("liquidation", """
                {"code":"5900398100014","quantity":5},{"product":"mleko swieze 1l","quantity":1.5},\
                {"product":"rogal marcinski z makiem"},{"code":"61462143","quantity":0.5}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.protocolProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.label").value("Likwidacje"))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.items", hasSize(3)))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.items[0].itm8").value(CAKE))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.items[1].itm8").value(MILK))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.items[1].quantity").value(2.0))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.items[2].itm8").value(nullValue()))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.items[2].readName")
                        .value("rogal marcinski z makiem"))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.warnings", hasSize(1)))
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.warnings[0]")
                        .value(containsString("stan 3")))
                .andReturn().getResponse().getContentAsString();
        String proposal = JsonPath.read(reply, "$.answer.protocolProposals[0].id");
        String body = body(proposal, "LIQUIDATION", 2, item(CAKE, "5") + "," + item(MILK, "1.25"));
        String id = JsonPath.read(create(body).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.lines", hasSize(2)))
                .andReturn().getResponse().getContentAsString(), "$.id");
        create(body).andExpect(status().isConflict());

        String file = jdbc.queryForObject("select file_name from store_protocols where id = ?::uuid", String.class, id);
        assertThat(file).startsWith("PROTO1_").endsWith(".Traite0");
        byte[] content = jdbc.queryForObject("""
                select content from store_file_queue where store_id = ?::uuid and file_name = ?""", byte[].class,
                storeId, file);
        assertThat(new String(content, StandardCharsets.ISO_8859_1)).contains("5900398100014", "5900398100038");
        assertThat(jdbc.queryForObject("select count(*) from store_file_queue where store_id = ?::uuid",
                Integer.class, storeId)).isOne();
        assertThat(macro(id)).contains(file.substring(23, 31)).containsPattern("PDFPRINTALL\\|[^|]*\\|\\d+\\|2");

        // Model w dalszej rozmowie widzi stan, a ta sama lista drugi raz ostrzega.
        propose("liquidation", "{\"code\":\"61462142\",\"quantity\":5},{\"code\":\"61462143\",\"quantity\":1.25}")
                .andExpect(jsonPath("$.answer.protocolProposals[0].protocol.warnings[1]")
                        .value(containsString("Taki sam protokół")));

        finish(id, "DONE");
        conversation(reply).andExpect(jsonPath("$.messages[1].protocolProposals[0].request.status").value("DONE"));
        act(id, "cancel").andExpect(status().isConflict());
        act(id, "retry").andExpect(status().isConflict());
    }

    @Test
    void cancelledProtocolComesBackWithoutSecondMacro() throws Exception {
        String id = JsonPath.read(create(body(null, "REPRESENTATION", 0, item(MILK, "1"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        act(id, "cancel").andExpect(jsonPath("$.status").value("CANCELLED"));
        act(id, "restore").andExpect(jsonPath("$.status").value("FAILED"));
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid",
                Integer.class, storeId)).isOne();
        finish(id, "FAILED");
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(jdbc.queryForObject("select count(*) from store_file_queue where store_id = ?::uuid",
                Integer.class, storeId)).isOne();
    }

    @Test
    void wrongProtocolsAreRefused() throws Exception {
        propose("transfer", "{\"code\":\"61462142\",\"quantity\":1}")
                .andExpect(jsonPath("$.answer.protocolProposals", hasSize(0)));
        propose("donation", "{\"code\":\"61462142\",\"quantity\":-1}")
                .andExpect(jsonPath("$.answer.protocolProposals", hasSize(0)));
        create(body(null, "TRANSFER", 0, item(MILK, "1"))).andExpect(status().isBadRequest());
        create(body(null, "DONATION", 0, item(MILK, "1") + "," + item("5900398100038", "2")))
                .andExpect(status().isBadRequest());
        create(body(null, "DONATION", 0, item(MILK, "0"))).andExpect(status().isBadRequest());
    }

    private ResultActions propose(String kind, String items) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_protocol","args":{"kind":"%s","items":[%s]}}}]}"""
                .formatted(kind, items)),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Sprawdź pozycje.\"}]}"));
        return mvc.perform(post(assistant("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Zrób protokół\"}"));
    }

    private static String item(String code, String quantity) {
        return "{\"code\":\"" + code + "\",\"quantity\":" + quantity + "}";
    }

    private static String body(String proposal, String kind, int copies, String items) {
        return "{\"proposalId\":" + (proposal == null ? "null" : "\"" + proposal + "\"") + ",\"kind\":\"" + kind
                + "\",\"copies\":" + copies + ",\"items\":[" + items + "]}";
    }

    private ResultActions conversation(String reply) throws Exception {
        return mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner));
    }

    private ResultActions create(String body) throws Exception {
        return send("", body);
    }

    private ResultActions act(String id, String action) throws Exception {
        return send("/" + id + "/" + action, "{}");
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post("/api/stores/" + storeId + "/store-protocols" + path).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String macro(String id) {
        return jdbc.queryForObject("""
                select macro from agent_macro_jobs
                where id = (select macro_job_id from store_protocols where id = ?::uuid)""", String.class, id);
    }

    private void finish(String id, String result) {
        jdbc.update("""
                update agent_macro_jobs set status = ?, started_at = now(), finished_at = now()
                where id = (select macro_job_id from store_protocols where id = ?::uuid)""", result, id);
    }

    private void product(String imported, String itm8, String ean, String name, String stock) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, vat_code, unit, purchase_price, sale_price,
                    stock, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '34 01 01', 1, 'KG', 5, 9.99, ?::numeric, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, stock, imported, imported);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private String assistant(String path) {
        return "/api/stores/" + storeId + "/assistant" + path;
    }
}
