package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Promocje z asystenta (Kierownik i wyżej) oraz pytania nad polem tekstu: za niska marża wymaga potwierdzenia, jedno
 * „Tak” robi jedno makro, „Nie” zostaje w historii rozmowy, a pytanie z przyciskami obywa się bez tekstu.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AssistantPromotionIntegrationTests {

    private static final String BUTTER = "0000061462142";
    private static final String MILK = "0000061462143";
    private static final String RIGHTS = "{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"EDIT\"}";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    JsonMapper json;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    AssistantModel model;

    private final LocalDate today = LocalDate.now(StoreTime.ZONE);
    private final LocalDate end = today.plusDays(7);
    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep promocji\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 2, 2, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(productImport, BUTTER, "5900000000001", "MASLO EXTRA 200G");
        product(productImport, MILK, "5900000000018", "MLEKO 3,2% 1L");
        when(model.configured()).thenReturn(true);
    }

    @Test
    void lowMarginNeedsConfirmationAndOneYesMakesOneMacro() throws Exception {
        required("01", 60);
        required("0101", 10);
        // (8,99 / 1,23 - 7) / 8,99 = 3,44%, a (11,54 / 1,23 - 7) / 11,54 = 20,64%.
        String reply = propose(owner, item("5900000000001", "11.54"), item("61462143", "8.99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.promoProposals", hasSize(2)))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.itm8").value(BUTTER))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.marginPercent").value(20.64))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.warning").doesNotExist())
                .andExpect(jsonPath("$.answer.promoProposals[1].promotion.marginPercent").value(3.44))
                .andExpect(jsonPath("$.answer.promoProposals[1].promotion.requiredMargin").value(10))
                .andExpect(jsonPath("$.answer.promoProposals[1].promotion.warning").value("LOW_MARGIN"))
                .andReturn().getResponse().getContentAsString();
        String items = "[" + ordered(reply, 0, "11.54") + "," + ordered(reply, 1, "8.99") + "]";

        create(owner, items, false).andExpect(status().isConflict())
                .andExpect(content -> assertThat(content.getResponse().getContentAsString()).contains("3,44%", "wymagana 10"));
        assertThat(jobs()).isZero();

        String created = create(owner, items, true).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].status").value("WAITING"))
                .andExpect(jsonPath("$[0].itemCount").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(jobs()).isEqualTo(1);
        String id = JsonPath.read(created, "$[0].id");
        assertThat(macro(id)).contains("^a5900000000001{Enter}", "^a11,54{Enter}", "^a5900000000018{Enter}",
                "^a8,99{Enter}");
        create(owner, items, true).andExpect(status().isConflict());

        // Błąd na komputerze: „Ponów” w tej samej operacji Mercalys, potem udane makro daje cenówki.
        jdbc.update("update agent_macro_jobs set status = 'FAILED', finished_at = now() "
                + "where store_id = ?::uuid", storeId);
        String code = operation(macro(id));
        act(owner, id, "retry").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(operation(macro(id))).isEqualTo(code);
        assertThat(jobs()).isEqualTo(2);
        UUID job = UUID.fromString(jobOf(id));
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?", job);
        transaction.executeWithoutResult(status -> events.publishEvent(new AgentMacroService.MacroEnded(
                UUID.fromString(storeId), job, AgentMacroKind.PROMO_ENTRY, AgentMacroStatus.DONE)));
        String file = null;
        for (int i = 0; i < 50 && file == null; i++) {
            Thread.sleep(100);
            file = jdbc.query("""
                    select convert_from(q.content, 'UTF8') from promotion_requests p
                    join store_file_queue q on q.id = p.labels_file_id where p.id = ?::uuid""",
                    rs -> rs.next() ? rs.getString(1) : null, id);
        }
        assertThat(file).contains("5900000000001", "5900000000018");
        conversation(owner, reply).andExpect(jsonPath("$.messages[1].promoProposals[1].request.status").value("DONE"));
        act(owner, id, "cancel").andExpect(status().isConflict());
    }

    /** Próg jak we wprowadzaniu danych: stała marża dostawcy przed nomenklaturą, a bez progu ostrzega tylko strata. */
    @Test
    void marginLimitComesFromDataEntry() throws Exception {
        warning("8.99").doesNotExist();
        warning("8.00").value("LOW_MARGIN");

        required("010101", 3);
        warning("8.99").doesNotExist();
        String supplier = jdbc.queryForObject("""
                insert into suppliers (store_id, code, name) values (?::uuid, '538', 'ITM') returning id::text""",
                String.class, storeId);
        jdbc.update("""
                insert into supplier_margins (store_id, supplier_id, nomenclature_code, margin_percent)
                values (?::uuid, ?::uuid, null, 15)""", storeId, supplier);
        warning("8.99").doesNotExist();
        purchase("0538");
        warning("8.99").value("LOW_MARGIN");
    }

    private org.springframework.test.web.servlet.result.JsonPathResultMatchers path() {
        return jsonPath("$.answer.promoProposals[0].promotion.warning");
    }

    private Check warning(String price) throws Exception {
        ResultActions reply = propose(owner, item("61462142", price));
        return new Check(reply);
    }

    private final class Check {

        private final ResultActions reply;

        private Check(ResultActions reply) {
            this.reply = reply;
        }

        private void doesNotExist() throws Exception {
            reply.andExpect(path().doesNotExist());
        }

        private void value(String expected) throws Exception {
            reply.andExpect(path().value(expected));
        }
    }

    private void required(String code, int percent) {
        jdbc.update("insert into nomenclature_margins (store_id, code, margin_percent) values (?::uuid, ?, ?)",
                storeId, code, percent);
    }

    /** Przyjęcie PZ po 7 zł od dostawcy. */
    private void purchase(String supplierCode) {
        String imported = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'dokumenty.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, storeId);
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', '1', ?, 1, 70, 0, ?::uuid, ?::uuid) returning id::text""", String.class,
                storeId, today.minusDays(2).atTime(8, 0), imported, imported);
        jdbc.update("""
                insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value,
                    supplier_code, supplier_name)
                values (gen_random_uuid(), ?::uuid, 1, ?, '5900000000001', 'MASLO', 10, 70, ?, 'ITM')""", document,
                BUTTER, supplierCode);
    }

    @Test
    void differentStartsAreSeparateOperationsAndCancelCanBeRestored() throws Exception {
        LocalDate later = today.plusDays(2);
        String items = """
                [{"code":"61462142","price":11.54,"dateTo":"%1$s"},
                 {"code":"61462143","price":11.54,"dateFrom":"%2$s","dateTo":"%1$s"}]""".formatted(end, later);
        String created = create(owner, items, false).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].startDate").doesNotExist())
                .andExpect(jsonPath("$[1].startDate").value(later.toString()))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$[1].id");
        act(owner, id, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbc.queryForObject("select status from agent_macro_jobs where id = ?::uuid", String.class,
                jobOf(id))).isEqualTo("CANCELLED");
        act(owner, id, "restore").andExpect(jsonPath("$.status").value("FAILED"));
        act(owner, id, "retry").andExpect(jsonPath("$.status").value("WAITING"));

        create(owner, "[{\"code\":\"61462142\",\"price\":11.54,\"dateTo\":\"" + today.minusDays(1) + "\"}]", true)
                .andExpect(status().isBadRequest());
        create(owner, "[{\"code\":\"999\",\"price\":11.54,\"dateTo\":\"" + end + "\"}]", true)
                .andExpect(status().isNotFound());
    }

    /** Zmiana ceny: taryfa sprzedaży od dziś bez Promo (makro ceny zwykłej), osobno od promocji z tego samego „Tak”. */
    @Test
    void priceChangeGoesToSalesTariffWithoutPromo() throws Exception {
        String reply = changePrice(owner, "{\"code\":\"5900000000001\",\"price\":17.99}",
                "{\"code\":\"61462143\",\"price\":16.49}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.promoProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.itm8").value(BUTTER))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.dateTo").doesNotExist())
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.regularPrice").value(16.49))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.warning").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        // Ta sama cena co obecna to błąd dla modelu, nie propozycja.
        assertThat(lastContents().toString()).contains("już kosztuje 16,49 zł");
        String proposal = JsonPath.read(reply, "$.answer.promoProposals[0].id");

        String items = """
                [{"proposalId":"%s","code":"%s","price":17.99},
                 {"code":"61462143","price":11.54,"dateTo":"%s"}]""".formatted(proposal, BUTTER, end);
        String created = create(owner, items, false).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$[1].id");
        assertThat(jobs()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select kind from agent_macro_jobs where id = ?::uuid", String.class,
                jobOf(id))).isEqualTo("REGULAR_PRICE");
        assertThat(macro(id)).contains("txtZ1_CodeITM_TxtBox|^a61462142{Enter}", "BanniereTarifVente_LnkAviso", "^a17,99{Tab}",
                "chkZ4_Promo_CheckBox1|^nie$").doesNotContain("txdZ11_DateFin_TxtBox");
        create(owner, items, false).andExpect(status().isConflict());

        // „Ponów” po błędzie: to samo makro od nowa, a udane nie daje pliku cenówek promocji.
        jdbc.update("update agent_macro_jobs set status = 'FAILED', finished_at = now() where id = ?::uuid",
                jobOf(id));
        act(owner, id, "retry").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"));
        UUID job = UUID.fromString(jobOf(id));
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?", job);
        transaction.executeWithoutResult(status -> events.publishEvent(new AgentMacroService.MacroEnded(
                UUID.fromString(storeId), job, AgentMacroKind.REGULAR_PRICE, AgentMacroStatus.DONE)));
        conversation(owner, reply).andExpect(jsonPath("$.messages[1].promoProposals[0].request.status").value("DONE"));
        act(owner, id, "cancel").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select labels_file_id is null from promotion_requests where id = ?::uuid",
                Boolean.class, id)).isTrue();
    }

    /** Cena zakupu na karcie: sama albo z ceną sprzedaży; zablokowane pole zostaje i widać to pod zleceniem. */
    @Test
    void purchasePriceChangesOnCardAndLockedFieldIsReported() throws Exception {
        String reply = changePrice(owner, "{\"code\":\"5900000000001\",\"purchase_price\":6.5}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.promoProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.price").doesNotExist())
                .andExpect(jsonPath("$.answer.promoProposals[0].promotion.newPurchasePrice").value(6.5))
                .andReturn().getResponse().getContentAsString();
        String proposal = JsonPath.read(reply, "$.answer.promoProposals[0].id");

        create(owner, "[{\"code\":\"61462142\"}]", true).andExpect(status().isBadRequest());
        String created = create(owner, "[{\"proposalId\":\"" + proposal + "\",\"code\":\"" + BUTTER
                + "\",\"newPurchasePrice\":6.5}]", true).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$[0].id");
        assertThat(macro(id)).contains("WEBIFENABLED|Mercalys|txmZ17_PABrut_TxtBox|", "txmZ17_PABrut_TxtBox|^a6,50{Tab}")
                .doesNotContain("BanniereTarifVente_LnkAviso")
                .containsSubsequence("WEBLABELS|", "WEBTILLS|");

        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now(), result_message = ? "
                + "where id = ?::uuid",
                "Pominięto 61462142: ceny zakupu nie da się zmienić, pole na karcie jest zablokowane", jobOf(id));
        conversation(owner, reply)
                .andExpect(jsonPath("$.messages[1].promoProposals[0].request.status").value("DONE"))
                .andExpect(jsonPath("$.messages[1].promoProposals[0].request.note",
                        org.hamcrest.Matchers.containsString("pole na karcie jest zablokowane")));
    }

    /** „Zmień cenę” na karcie artykułu: bez propozycji asystenta, jedna zmiana naraz, a pomyłkę da się od razu cofnąć. */
    @Test
    void priceChangesFromArticleCard() throws Exception {
        priceArticle(owner).andExpect(status().isOk()).andExpect(jsonPath("$.salePrice").value(16.49))
                .andExpect(jsonPath("$.allowed").value(true)).andExpect(jsonPath("$.order").doesNotExist());
        priceArticle(employee(false)).andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(false));

        String created = create(owner, "[{\"code\":\"" + BUTTER + "\",\"price\":17.99}]", false)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$[0].id");
        assertThat(jdbc.queryForObject("select title from agent_macro_jobs where id = ?::uuid", String.class, jobOf(id)))
                .isEqualTo("Zmiana ceny: MASLO EXTRA 200G");
        priceArticle(owner).andExpect(jsonPath("$.salePrice").value(16.49))
                .andExpect(jsonPath("$.order.price").value(17.99))
                .andExpect(jsonPath("$.order.request.status").value("WAITING"));
        create(owner, "[{\"code\":\"" + BUTTER + "\",\"price\":18.99}]", true).andExpect(status().isConflict())
                .andExpect(content -> assertThat(content.getResponse().getContentAsString()).contains("już zmieniana"));

        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?::uuid", jobOf(id));
        // Raport z ceną sprzed zmiany: obowiązuje cena ze zlecenia, a starą można wpisać z powrotem.
        priceArticle(owner).andExpect(jsonPath("$.salePrice").value(17.99))
                .andExpect(jsonPath("$.order.request.status").value("DONE"));
        create(owner, "[{\"code\":\"" + BUTTER + "\",\"price\":17.99}]", true).andExpect(status().isConflict());
        create(owner, "[{\"code\":\"" + BUTTER + "\",\"price\":16.49}]", true).andExpect(status().isOk());
    }

    private ResultActions priceArticle(Cookie cookie) throws Exception {
        return mvc.perform(get("/api/stores/" + storeId + "/promotion-requests/article").param("itm8", BUTTER)
                .cookie(cookie));
    }

    @Test
    void onlyManagerAndAboveSetPromotions() throws Exception {
        String items = "[{\"code\":\"61462142\",\"price\":11.54,\"dateTo\":\"" + end + "\"}]";
        Cookie worker = employee(false);
        propose(worker, item("61462142", "11.54")).andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.promoProposals", hasSize(0)));
        assertThat(lastContents().toString()).contains("Kierownik albo wyższa ranga");
        create(worker, items, true).andExpect(status().isForbidden());

        Cookie manager = employee(true);
        propose(manager, item("61462142", "11.54")).andExpect(jsonPath("$.answer.promoProposals", hasSize(1)));
        create(manager, items, false).andExpect(status().isOk());
        String id = jdbc.queryForObject("select id::text from promotion_requests where store_id = ?::uuid",
                String.class, storeId);
        act(worker, id, "cancel").andExpect(status().isForbidden());
    }

    @Test
    void declinedQuestionStaysInHistoryAndCanComeBack() throws Exception {
        String reply = propose(owner, item("61462142", "11.54")).andReturn().getResponse().getContentAsString();
        String message = JsonPath.read(reply, "$.answer.id");
        String conversation = JsonPath.read(reply, "$.conversation.id");
        answer(owner, conversation, message, "PROMOTIONS", true).andExpect(status().is2xxSuccessful());
        conversation(owner, reply).andExpect(jsonPath("$.messages[1].answered[0]").value("PROMOTIONS"));

        // Pytanie z przyciskami bez tekstu odpowiedzi; model widzi, że osoba odpowiedziała „Nie”.
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"ask_choice","args":{
                  "question":"Czy ma być na wagę?","options":["Tak, na wagę","Nie, na sztuki"]}}}]}"""),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"\"}]}"),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"\"}]}"));
        ask(owner, "{\"question\":\"Dalej\",\"conversationId\":\"" + conversation + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.choice.question").value("Czy ma być na wagę?"))
                .andExpect(jsonPath("$.answer.choice.options", hasSize(2)));
        assertThat(lastContents().path(1).toString()).contains("odpowiedziała „Nie”");

        answer(owner, conversation, message, "PROMOTIONS", false).andExpect(status().is2xxSuccessful());
        conversation(owner, reply).andExpect(jsonPath("$.messages[1].answered", hasSize(0)));
        answer(employee(true), conversation, message, "PROMOTIONS", true).andExpect(status().isNotFound());
    }

    private ResultActions propose(Cookie who, String... items) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_promotions","args":{"items":[%s]}}}]}"""
                .formatted(String.join(",", items))),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Gotowe do zatwierdzenia.\"}]}"));
        return ask(who, "{\"question\":\"Chcę założyć promocję\"}");
    }

    private ResultActions changePrice(Cookie who, String... items) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_price_changes","args":{"items":[%s]}}}]}"""
                .formatted(String.join(",", items))),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Gotowe do zatwierdzenia.\"}]}"));
        return ask(who, "{\"question\":\"Zmień cenę\"}");
    }

    private String item(String code, String price) {
        return "{\"code\":\"" + code + "\",\"price\":" + price + ",\"to\":\"" + end + "\"}";
    }

    private String ordered(String reply, int index, String price) {
        String proposal = JsonPath.read(reply, "$.answer.promoProposals[" + index + "].id");
        String itm8 = JsonPath.read(reply, "$.answer.promoProposals[" + index + "].promotion.itm8");
        return "{\"proposalId\":\"" + proposal + "\",\"code\":\"" + itm8 + "\",\"price\":" + price + ",\"dateTo\":\""
                + end + "\"}";
    }

    private ResultActions ask(Cookie who, String body) throws Exception {
        return mvc.perform(post(assistant("/ask")).cookie(who).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions create(Cookie who, String items, boolean confirmed) throws Exception {
        return mvc.perform(post(promotions("")).cookie(who).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":" + items + ",\"confirmed\":" + confirmed + "}"));
    }

    private ResultActions act(Cookie who, String id, String action) throws Exception {
        return mvc.perform(post(promotions("/" + id + "/" + action)).cookie(who).with(csrf()));
    }

    private ResultActions answer(Cookie who, String conversation, String message, String kind, boolean answered)
            throws Exception {
        return mvc.perform(put(assistant("/conversations/" + conversation + "/messages/" + message + "/answered"))
                .cookie(who).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"" + kind + "\",\"answered\":" + answered + "}"));
    }

    private ResultActions conversation(Cookie who, String reply) throws Exception {
        return mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(who))
                .andExpect(status().isOk());
    }

    private JsonNode lastContents() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        return json.valueToTree(bodies.getValue()).path("contents");
    }

    private int jobs() {
        return jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid and kind = "
                + "'PROMO_ENTRY'", Integer.class, storeId);
    }

    private String jobOf(String id) {
        return jdbc.queryForObject("select macro_job_id::text from promotion_requests where id = ?::uuid",
                String.class, id);
    }

    private String macro(String id) {
        return jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, jobOf(id));
    }

    private static String operation(String macro) {
        String start = "lstZ1_CodeOp_TxtBox|^a";
        String code = macro.substring(macro.indexOf(start) + start.length());
        return code.substring(0, code.indexOf('{'));
    }

    private void product(String productImport, String itm8, String ean, String name) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, vat_code, purchase_price, sale_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '01 01 01', 1, 7, 16.49, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, productImport, productImport);
    }

    private Cookie employee(boolean manager) throws Exception {
        String roleId = TestRanks.role(jdbc, RIGHTS);
        String username = "pr" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class, username,
                passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        if (manager) {
            String rank = TestRanks.defaultRank(jdbc, storeId, "MANAGER");
            for (List<String> right : List.of(List.of("ASSISTANT", "VIEW"), List.of("DATA_ENTRY", "EDIT"))) {
                jdbc.update("delete from store_role_permissions where store_role_id = ?::uuid and category = ?", rank,
                        right.get(0));
                jdbc.update("insert into store_role_permissions (store_role_id, category, level) "
                        + "values (?::uuid, ?, ?)", rank, right.get(0), right.get(1));
            }
            TestRanks.assign(jdbc, userId, storeId, rank);
        }
        return login(username, "haslo-pracownika");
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

    private String promotions(String path) {
        return "/api/stores/" + storeId + "/promotion-requests" + path;
    }
}
