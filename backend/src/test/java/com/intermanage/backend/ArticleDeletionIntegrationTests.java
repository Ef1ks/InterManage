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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.articledelete.service.ArticleDeletionService;
import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Usunięcie artykułu z asystenta: propozycja, makro Karty Artykułu, a po udanym usunięciu (i tylko wtedy) dopięcie jego
 * kodów do innego artykułu.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.agent.plu-priority-macro.enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ArticleDeletionIntegrationTests {

    private static final String OLD = "0000006745431";
    private static final String GOOD = "0000061462142";
    private static final String OTHER = "0000061462143";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ArticleDeletionService service;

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
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep usuwania\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 3, 3, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(imported, OLD, "5901234123457", "CIASTKA KARTON", "100", "0");
        product(imported, GOOD, "5900398100014", "CIASTKA 100G", "5.10", "0");
        product(imported, OTHER, "5900398100038", "CIASTKA KAKAO 100G", "5", "-2");
        when(model.configured()).thenReturn(true);
    }

    @Test
    void deletedArticleGivesItsCodeToTheOther() throws Exception {
        String reply = propose("{\"code\":\"5901234123457\",\"link_to\":\"61462142\"}", "{\"code\":\"61462143\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.deleteProposals", hasSize(2)))
                .andExpect(jsonPath("$.answer.deleteProposals[0].deletion.itm8").value(OLD))
                .andExpect(jsonPath("$.answer.deleteProposals[0].deletion.link.itm8").value(GOOD))
                .andExpect(jsonPath("$.answer.deleteProposals[0].deletion.link.codes[0]").value("5901234123457"))
                .andExpect(jsonPath("$.answer.deleteProposals[0].deletion.warnings", hasSize(0)))
                .andExpect(jsonPath("$.answer.deleteProposals[1].deletion.link").value(nullValue()))
                .andExpect(jsonPath("$.answer.deleteProposals[1].deletion.warnings[0]").value(containsString("stan -2")))
                .andReturn().getResponse().getContentAsString();
        String items = "[" + item(reply, 0, ",\"linkTo\":\"" + GOOD + "\",\"linkCodes\":[\"5901234123457\"]") + ","
                + item(reply, 1, "") + "]";
        String id = JsonPath.read(create(items).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING")).andReturn().getResponse().getContentAsString(),
                "$.id");
        create(items).andExpect(status().isConflict());
        assertThat(macro(id)).containsSubsequence("#STEP|", "txtZ1_CodeITM_TxtBox|^a6745431{Enter}",
                "WEBVALUE|Mercalys|txtZ1_CodeITM_TxtBox|^0*6745431$|",
                "WEBIFVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^0*5901234123457$|",
                "WEBIFVALUE|Mercalys|txtZ6_Libelle_TxtBox|(?i)^[^A-Za-z0-9]*CIASTKA[^A-Za-z0-9]+KARTON|", "WEBCLICK|Mercalys|btnB4_Supprimer_LnkBouton",
                "WEBALERT|Les Mousquetaires|usunąć wpis;", "WEBVALUE|Mercalys|txtZ6_Libelle_TxtBox|^$|", "#STEP|",
                "^a61462143{Enter}", "#ENDSTEPS").doesNotContain("^a5901234123457");
        String[] lines = macro(id).split("\r\n");
        for (int i = 0; i < lines.length; i++) {
            String[] parts = lines[i].split("\\|", -1);
            String label = switch (parts[0]) {
                case "WEBIFSEEN" -> parts[3];
                case "WEBIFVALUE", "IFDIALOG" -> parts[4];
                default -> null;
            };
            if (label != null) {
                assertThat(java.util.List.of(lines).subList(i, lines.length)).contains("LABEL|" + label);
            }
        }
        assertThat(links()).isZero();

        // Drugi artykuł stanął na nieznanym komunikacie: pierwszy jest usunięty, więc jego kod idzie do dopięcia.
        finish(id, "FAILED", 1, "Usunięto 6745431\nNieznany komunikat");
        await(() -> links() == 1);
        assertThat(jdbc.queryForObject("select itm8 from product_code_links where store_id = ?::uuid and ean like "
                + "'%5901234123457'", String.class, storeId)).isEqualTo(GOOD);
        conversation(reply)
                .andExpect(jsonPath("$.messages[1].deleteProposals[0].request.status").value("FAILED"))
                .andExpect(jsonPath("$.messages[1].deleteProposals[0].request.failure")
                        .value(containsString("Nieznany komunikat")))
                .andExpect(jsonPath("$.messages[1].deleteProposals[0].request.lines[0].state").value("DELETED"))
                .andExpect(jsonPath("$.messages[1].deleteProposals[0].request.lines[0].codes[0].ean")
                        .value(containsString("5901234123457")))
                .andExpect(jsonPath("$.messages[1].deleteProposals[0].request.lines[1].state").value("NOT_DONE"));

        act(id, "retry").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(macro(id)).contains("^a61462143{Enter}").doesNotContain("5901234123457");
        finish(id, "DONE", null, "Nie było w Mercalys 61462143");
        await(() -> "ABSENT".equals(jdbc.queryForObject("""
                select outcome from article_deletion_lines where deletion_id = ?::uuid and position = 2""",
                String.class, id)));
        act(id, "cancel").andExpect(status().isConflict());
        act(id, "retry").andExpect(status().isConflict());
        assertThat(links()).isEqualTo(1);
    }

    /** Przeniesienie stanu i usunięcie zatwierdzone od razu: usunięcie rusza samo, ale tylko po udanym przeniesieniu. */
    @Test
    void deletionWaitsForStockTransfer() throws Exception {
        String transfer = transfer();
        String id = JsonPath.read(create("[{\"code\":\"6745431\",\"linkTo\":\"61462142\"}]").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.waitsForTransfer").value(true)).andReturn().getResponse()
                .getContentAsString(), "$.id");
        assertThat(job(id)).isNull();

        finishTransfer(transfer, "FAILED");
        await(() -> failure(id) != null);
        assertThat(job(id)).isNull();
        assertThat(failure(id)).contains("nie jest przeniesiony");
        act(id, "retry").andExpect(jsonPath("$.status").value("FAILED"));

        send("stock-transfers", "/" + transfer + "/retry", "{}").andExpect(jsonPath("$.status").value("WAITING"));
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.waitsForTransfer").value(true));
        finishTransfer(transfer, "DONE");
        await(() -> job(id) != null);
        assertThat(macro(id)).contains("^a6745431{Enter}");
    }

    /** Makra tego samego artykułu idą po kolei, a inny artykuł nie czeka na nie. */
    @Test
    void macrosOfTheSameArticleGoOneAfterAnother() throws Exception {
        transfer();
        send("product-code-links", "/batch", "{\"codes\":[{\"itm8\":\"" + GOOD
                + "\",\"ean\":\"5901234123457\",\"moved\":true}]}").andExpect(status().isCreated());
        create("[{\"code\":\"61462143\"}]").andExpect(status().isOk());
        assertThat(waitReason("CODE_LINK")).contains("tego samego artykułu");
        assertThat(waitReason("ARTICLE_DELETE")).doesNotContain("tego samego artykułu");
    }

    private String waitReason(String kind) {
        return jdbc.queryForObject("select wait_reason from agent_macro_jobs where store_id = ?::uuid and kind = ?",
                String.class, storeId, kind);
    }

    private String transfer() throws Exception {
        return JsonPath.read(send("stock-transfers", "", "{\"items\":[{\"from\":\"6745431\",\"fromQuantity\":1,"
                + "\"to\":\"61462142\",\"toQuantity\":1}]}").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
    }

    private void finishTransfer(String id, String result) {
        String job = jdbc.queryForObject("select macro_job_id::text from stock_transfers where id = ?::uuid",
                String.class, id);
        jdbc.update("update agent_macro_jobs set status = ?, started_at = now(), finished_at = now(), steps_done = 0 "
                + "where id = ?::uuid", result, job);
        service.afterMacro(new AgentMacroService.MacroEnded(UUID.fromString(storeId), UUID.fromString(job),
                AgentMacroKind.STOCK_TRANSFER, AgentMacroStatus.valueOf(result)));
    }

    private String failure(String id) {
        return jdbc.queryForObject("select failure from article_deletions where id = ?::uuid", String.class, id);
    }

    @Test
    void failedDeletionLinksNothingAndCancelComesBack() throws Exception {
        String reply = propose("{\"code\":\"6745431\",\"link_to\":\"5900398100014\"}").andReturn().getResponse()
                .getContentAsString();
        String id = JsonPath.read(create("[" + item(reply, 0, ",\"linkTo\":\"" + GOOD + "\"") + "]").andReturn()
                .getResponse().getContentAsString(), "$.id");
        act(id, "cancel").andExpect(jsonPath("$.status").value("CANCELLED"));
        act(id, "restore").andExpect(jsonPath("$.status").value("FAILED"));
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        finish(id, "FAILED", 0, "Nie pojawiło się okno komunikatu");
        act(id, "cancel").andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(links()).isZero();
    }

    @Test
    void wrongTargetsAreRefused() throws Exception {
        propose("{\"code\":\"6745431\",\"link_to\":\"5901234123457\"}", "{\"code\":\"999\"}",
                "{\"code\":\"6745431\",\"link_to\":\"61462142\",\"link_eans\":[\"5900398100038\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer.deleteProposals", hasSize(0)));
        // Artykuł, który też znika, nie dostanie kodów.
        create("[{\"code\":\"6745431\",\"linkTo\":\"61462142\"},{\"code\":\"61462142\"}]")
                .andExpect(status().isBadRequest());
    }

    private int links() {
        return jdbc.queryForObject("select count(*) from product_code_links where store_id = ?::uuid", Integer.class,
                storeId);
    }

    private ResultActions propose(String... items) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_article_delete","args":{"items":[%s]}}}]}"""
                .formatted(String.join(",", items))),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Sprawdź propozycję.\"}]}"));
        return mvc.perform(post(assistant("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Usuń ten artykuł\"}"));
    }

    private static String item(String reply, int index, String link) {
        String proposal = "$.answer.deleteProposals[" + index + "]";
        return "{\"proposalId\":\"" + JsonPath.read(reply, proposal + ".id") + "\",\"code\":\""
                + JsonPath.read(reply, proposal + ".deletion.itm8") + "\"" + link + "}";
    }

    private ResultActions conversation(String reply) throws Exception {
        return mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner));
    }

    private ResultActions create(String items) throws Exception {
        return send("", "{\"items\":" + items + "}");
    }

    private ResultActions act(String id, String action) throws Exception {
        return send("/" + id + "/" + action, "{}");
    }

    private ResultActions send(String path, String body) throws Exception {
        return send("article-deletions", path, body);
    }

    private ResultActions send(String module, String path, String body) throws Exception {
        return mvc.perform(post("/api/stores/" + storeId + "/" + module + path).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String job(String id) {
        return jdbc.queryForObject("select macro_job_id::text from article_deletions where id = ?::uuid", String.class,
                id);
    }

    private String macro(String id) {
        return jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job(id));
    }

    private void finish(String id, String result, Integer stepsDone, String message) {
        String job = job(id);
        jdbc.update("""
                update agent_macro_jobs set status = ?, started_at = now(), finished_at = now(), steps_done = ?,
                    result_message = ? where id = ?::uuid""", result, stepsDone, message, job);
        service.afterMacro(new AgentMacroService.MacroEnded(UUID.fromString(storeId), UUID.fromString(job),
                AgentMacroKind.ARTICLE_DELETE, AgentMacroStatus.valueOf(result)));
    }

    private static void await(java.util.function.BooleanSupplier ready) throws InterruptedException {
        for (int i = 0; i < 100 && !ready.getAsBoolean(); i++) {
            Thread.sleep(100);
        }
        assertThat(ready.getAsBoolean()).isTrue();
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
