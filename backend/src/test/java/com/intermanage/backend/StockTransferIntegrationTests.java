package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Przeniesienie stanu między artykułami: proporcja i cena jednostki w propozycji asystenta, każda para osobnym
 * przesunięciem, a po błędzie żadna para nie idzie do Mercalys drugi raz.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class StockTransferIntegrationTests {

    private static final String CARTON = "0000006745431";
    private static final String PIECE = "0000061462142";
    private static final String OTHER = "0000061462143";
    private static final String TRANSFER = "$.answer.transferProposals[0].transfer.";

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

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep stanów\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 3, 3, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(imported, CARTON, "5901752110083", "CIASTKA KARTON", "100", "3");
        product(imported, PIECE, "5900000000001", "CIASTKA 100G", "5.10", "0");
        product(imported, OTHER, "5900000000002", "CIASTKA KAKAO 100G", "5", "-2");
        when(model.configured()).thenReturn(true);
    }

    @Test
    void cartonGoesToPiecesWithItsCostAndOneYesMakesOneMacro() throws Exception {
        String reply = propose("{\"from\":\"5901752110083\",\"from_quantity\":1,\"to\":\"61462142\",\"to_quantity\":20}",
                "{\"from\":\"6745431\",\"to\":\"61462143\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.transferProposals", hasSize(2)))
                .andExpect(jsonPath(TRANSFER + "from.itm8").value(CARTON))
                .andExpect(jsonPath(TRANSFER + "to.quantity").value(20))
                .andExpect(jsonPath(TRANSFER + "value").value(100))
                .andExpect(jsonPath(TRANSFER + "unitCost").value(5))
                .andExpect(jsonPath(TRANSFER + "warnings", hasSize(0)))
                // Bez ilości: cały stan 1:1, a sztuka po 100 zł zamiast 5 zł wygląda na pomyłkę.
                .andExpect(jsonPath("$.answer.transferProposals[1].transfer.from.quantity").value(3))
                .andExpect(jsonPath("$.answer.transferProposals[1].transfer.to.quantity").value(3))
                .andExpect(jsonPath("$.answer.transferProposals[1].transfer.warnings", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        String items = "[" + ordered(reply, 0) + "," + ordered(reply, 1) + "]";
        String id = JsonPath.read(create(owner, items).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING")).andExpect(jsonPath("$.lines", hasSize(2)))
                .andReturn().getResponse().getContentAsString(), "$.id");
        create(owner, items).andExpect(status().isConflict());
        assertThat(macro(id)).containsSubsequence("#STEP|", "txtZ1_CodeArticle_TxtBox|^a5901752110083{Enter}",
                "txnZ2_Quantite_TxtBox|^a-1{Enter}", "txtZ1_CodeArticle_TxtBox|^a5900000000001{Enter}",
                "txnZ2_Quantite_TxtBox|^a20{Enter}", "btnB4_TranfertStock_LnkBouton", "|zmieni|", "#STEP|",
                "WEBCLICK|Les Mousquetaires|Oui", "|wydrukowa|", "WEBCLICK|Les Mousquetaires|Non",
                "#STEP|", "^a-3{Enter}", "^a3{Enter}",
                "btnB4_TranfertStock_LnkBouton", "#STEP|", "#ENDSTEPS", "WINMIN|")
                .doesNotContain("PDFPRINTALL", "WINCLOSEALL");

        // Druga para stanęła przy potwierdzaniu: pierwszej nie ruszamy, o drugą pytamy osobę.
        finish(id, "FAILED", 3);
        conversation(reply).andExpect(jsonPath("$.messages[1].transferProposals[0].request.status").value("CHECK"))
                .andExpect(jsonPath("$.messages[1].transferProposals[0].request.lines[0].state").value("DONE"))
                .andExpect(jsonPath("$.messages[1].transferProposals[0].request.lines[1].state").value("UNKNOWN"));
        act(id, "retry").andExpect(status().isConflict());
        act(id, "cancel").andExpect(status().isConflict());
        resolve(id, 0, false).andExpect(status().isConflict());
        resolve(id, 1, false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"));
        act(id, "retry").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.lines[0].state").value("DONE"))
                .andExpect(jsonPath("$.lines[1].state").value("PENDING"));
        assertThat(macro(id)).contains("^a-3{Enter}").doesNotContain("^a-1{Enter}");

        // Komputer przestał odpowiadać: nie wiadomo, ile kroków zrobił.
        finish(id, "FAILED", null);
        resolve(id, 1, true).andExpect(jsonPath("$.status").value("DONE"));
        act(id, "retry").andExpect(status().isConflict());
        act(id, "cancel").andExpect(status().isConflict());
    }

    @Test
    void cancelledTransferReturnsAsTheSameMacro() throws Exception {
        String reply = propose("{\"from\":\"6745431\",\"from_quantity\":1,\"to\":\"61462142\",\"to_quantity\":20}")
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(create(owner, "[" + ordered(reply, 0) + "]").andReturn().getResponse()
                .getContentAsString(), "$.id");
        String job = job(id);
        act(id, "cancel").andExpect(jsonPath("$.status").value("CANCELLED"));
        act(id, "restore").andExpect(jsonPath("$.status").value("FAILED"));
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        // Drugie zlecenie obok anulowanego mogłoby po „Przywróć” w panelu przenieść stan dwa razy.
        assertThat(job(id)).isEqualTo(job);
        // Błąd przy wpisywaniu (przed pytaniem Mercalys): nic nie przeszło, więc „Ponów” od razu.
        finish(id, "FAILED", 0);
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(job(id)).isNotEqualTo(job);
        finish(id, "DONE", null);
        conversation(reply).andExpect(jsonPath("$.messages[1].transferProposals[0].request.status").value("DONE"));
    }

    /** „Z wydrukiem”: Tak na pytanie Mercalys, PDF idzie do drukarki i się zamyka; „Ponów” o tym pamięta. */
    @Test
    void askedPrintPrintsAndClosesPdf() throws Exception {
        String reply = proposeWith(",\"print\":true",
                "{\"from\":\"6745431\",\"from_quantity\":1,\"to\":\"61462142\",\"to_quantity\":20}")
                .andExpect(jsonPath("$.answer.transferProposals[0].print").value(true))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(send(owner, "/stock-transfers",
                "{\"items\":[" + ordered(reply, 0) + "],\"print\":true}").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(), "$.id");
        assertThat(macro(id)).containsSubsequence("WINCLOSEALL|", "|zmieni|", "WEBCLICK|Les Mousquetaires|Oui",
                "|wydrukowa|", "WEBCLICK|Les Mousquetaires|Oui", "#ENDSTEPS", "PDFPRINTALL|", "WINMIN|");
        finish(id, "FAILED", 0);
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(macro(id)).contains("PDFPRINTALL|").doesNotContain("WEBCLICK|Les Mousquetaires|Non");
    }

    /** Gratisy: jeden artykuł na minus i kilka na plus w jednym przesunięciu, a nie osobne pary. */
    @Test
    void gratisIsOneTransferWithManyTargets() throws Exception {
        String reply = propose("{\"from\":\"6745431\",\"from_quantity\":1,\"targets\":["
                + "{\"code\":\"61462142\",\"quantity\":10},{\"code\":\"5900000000002\",\"quantity\":30}]}")
                .andExpect(jsonPath("$.answer.transferProposals", hasSize(1)))
                .andExpect(jsonPath(TRANSFER + "to.quantity").value(10))
                .andExpect(jsonPath(TRANSFER + "others", hasSize(1)))
                .andExpect(jsonPath(TRANSFER + "others[0].itm8").value(OTHER))
                .andExpect(jsonPath(TRANSFER + "unitCost").value(2.5))
                .andExpect(jsonPath(TRANSFER + "warnings", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        String item = ordered(reply, 0);
        String id = JsonPath.read(create(owner, "[" + item.substring(0, item.length() - 1)
                + ",\"others\":[{\"code\":\"" + OTHER + "\",\"quantity\":30}]}]").andExpect(status().isOk())
                .andExpect(jsonPath("$.lines", hasSize(1))).andReturn().getResponse().getContentAsString(), "$.id");
        for (int round = 0; round < 2; round++) {
            assertThat(macro(id)).containsSubsequence("^a5901752110083{Enter}", "^a-1{Enter}",
                    "^a5900000000001{Enter}", "^a10{Enter}", "^a5900000000002{Enter}", "^a30{Enter}",
                    "btnB4_TranfertStock_LnkBouton").containsOnlyOnce("btnB4_TranfertStock_LnkBouton");
            finish(id, "FAILED", 0);
            act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        }
        // Bez ilości przy którymś artykule, z powtórzonym albo z tym samym po obu stronach: bez propozycji.
        propose("{\"from\":\"6745431\",\"targets\":[{\"code\":\"61462142\",\"quantity\":1},"
                        + "{\"code\":\"61462143\",\"quantity\":1}]}",
                "{\"from\":\"6745431\",\"from_quantity\":1,\"targets\":[{\"code\":\"61462142\",\"quantity\":1},"
                        + "{\"code\":\"5900000000001\",\"quantity\":1}]}",
                "{\"from\":\"6745431\",\"from_quantity\":1,\"targets\":[{\"code\":\"61462142\",\"quantity\":1},"
                        + "{\"code\":\"6745431\",\"quantity\":1}]}")
                .andExpect(jsonPath("$.answer.transferProposals", hasSize(0)));
    }

    @Test
    void wrongPairsAreRefused() throws Exception {
        propose("{\"from\":\"6745431\",\"to\":\"5901752110083\"}", "{\"from\":\"61462143\",\"to\":\"61462142\"}",
                "{\"from\":\"6745431\",\"from_quantity\":-1,\"to\":\"61462142\"}", "{\"from\":\"999\",\"to\":\"61462142\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer.transferProposals", hasSize(0)));
        propose("{\"from\":\"6745431\",\"from_quantity\":5,\"to\":\"61462142\",\"to_quantity\":100}")
                .andExpect(jsonPath(TRANSFER + "warnings[0]").value(containsString("poniżej zera")));
    }

    @Test
    void dataEntryTableRunsOnStoreComputerOnlyWithBothSides() throws Exception {
        String minus = "{\"ean\":\"5901752110083\",\"quantity\":-1}";
        String plus = "{\"ean\":\"5900000000001\",\"quantity\":2.5}";
        String body = table(owner, minus + "," + plus).andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("STOCK_TRANSFER")).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.stepsTotal").value(2)).andReturn().getResponse().getContentAsString();
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                JsonPath.<String>read(body, "$.id"))).contains("^a-1{Enter}", "^a2,5{Enter}");
        table(owner, plus + "," + plus).andExpect(status().isBadRequest());
        table(owner, minus + "," + minus).andExpect(status().isBadRequest());
        table(owner, minus + ",{\"ean\":\"59|1\",\"quantity\":1}").andExpect(status().isBadRequest());
        table(owner, minus + ",{\"ean\":\"5900000000001\",\"quantity\":0}").andExpect(status().isBadRequest());

        Cookie worker = worker();
        table(worker, minus + "," + plus).andExpect(status().isForbidden());
        create(worker, "[{\"from\":\"6745431\",\"fromQuantity\":1,\"to\":\"61462142\",\"toQuantity\":1}]")
                .andExpect(status().isForbidden());
    }

    private Cookie worker() throws Exception {
        String roleId = TestRanks.role(jdbc, "{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"VIEW\"}");
        String username = "st" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class, username,
                passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        return login(username, "haslo-pracownika");
    }

    private ResultActions propose(String... items) throws Exception {
        return proposeWith("", items);
    }

    private ResultActions proposeWith(String options, String... items) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_stock_transfer","args":{"items":[%s]%s}}}]}"""
                .formatted(String.join(",", items), options)),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Sprawdź propozycję.\"}]}"));
        return mvc.perform(post(assistant("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Przenieś 1 szt. kartonu na 20 szt.\"}"));
    }

    private static String ordered(String reply, int index) {
        String proposal = "$.answer.transferProposals[" + index + "]";
        return "{\"proposalId\":\"" + JsonPath.read(reply, proposal + ".id") + "\",\"from\":\""
                + JsonPath.read(reply, proposal + ".transfer.from.itm8") + "\",\"fromQuantity\":"
                + JsonPath.read(reply, proposal + ".transfer.from.quantity") + ",\"to\":\""
                + JsonPath.read(reply, proposal + ".transfer.to.itm8") + "\",\"toQuantity\":"
                + JsonPath.read(reply, proposal + ".transfer.to.quantity") + "}";
    }

    private ResultActions conversation(String reply) throws Exception {
        return mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner));
    }

    private ResultActions create(Cookie who, String items) throws Exception {
        return send(who, "/stock-transfers", "{\"items\":" + items + "}");
    }

    private ResultActions table(Cookie who, String items) throws Exception {
        return send(who, "/agent-macros/stock-transfer", "{\"items\":[" + items + "]}");
    }

    private ResultActions act(String id, String action) throws Exception {
        return send(owner, "/stock-transfers/" + id + "/" + action, "{}");
    }

    private ResultActions resolve(String id, int position, boolean moved) throws Exception {
        String line = jdbc.queryForObject("""
                select id::text from stock_transfer_lines where transfer_id = ?::uuid and position = ?""",
                String.class, id, position + 1);
        return send(owner, "/stock-transfers/" + id + "/lines/" + line + "/resolve", "{\"moved\":" + moved + "}");
    }

    private ResultActions send(Cookie who, String path, String body) throws Exception {
        return mvc.perform(post("/api/stores/" + storeId + path).cookie(who).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String job(String id) {
        return jdbc.queryForObject("select macro_job_id::text from stock_transfers where id = ?::uuid", String.class, id);
    }

    private String macro(String id) {
        return jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job(id));
    }

    private void finish(String id, String result, Integer stepsDone) {
        jdbc.update("""
                update agent_macro_jobs set status = ?, started_at = now(), finished_at = now(), steps_done = ?
                where id = ?::uuid""", result, stepsDone, job(id));
    }

    private void product(String imported, String itm8, String ean, String name, String purchasePrice, String stock) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, vat_code, unit, purchase_price, sale_price,
                    stock, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '34 01 01', 1, 'szt.', ?::numeric, 199.99, ?::numeric, true, ?::uuid,
                    ?::uuid)""", storeId, itm8, ean, name, purchasePrice, stock, imported, imported);
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private String assistant(String path) {
        return "/api/stores/" + storeId + "/assistant" + path;
    }
}
