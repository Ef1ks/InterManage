package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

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

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.product.service.ProductCodeLinkMacroService;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Makro dopięcia kodu: „Tak” w czacie zleca je od razu na komputer sklepu, wynik każdego kodu wraca z podsumowania
 * makra, a pusta karta artykułu w Mercalys kończy się plikiem CADBEZP na dostawcę 538 i kolejnym makrem dopięcia.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.agent.plu-priority-macro.enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ProductCodeLinkMacroIntegrationTests {

    private static final String MIX = "0000061000001";
    private static final String MIX_EAN = "5900398100014";
    private static final String CHERRY = "5900398100038";
    private static final String LEMON = "5900398100045";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProductCodeLinkMacroService macroService;

    @Autowired
    ProductCodeLinkService codeLinks;

    private Cookie owner;
    private String storeId;
    private String agent;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep kodów\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        storeId = JsonPath.read(json, "$.id");
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 2, 2, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(productImport, MIX, MIX_EAN, "WODKA SMAKOWA MIX 0,5L", "9.50", "29.99");
        product(productImport, "0000061000002", "5900398100106", "WODKA CYTRYNA 0,5L", "10.20", "31.99");
        agent = addAgent("Biuro");
        mvc.perform(put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        poll(agent);
    }

    @Test
    void yesInChatStartsMacroAndOutcomeComesFromSummary() throws Exception {
        String linkId = JsonPath.read(mvc.perform(post(links("")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"" + MIX + "\",\"ean\":\"" + CHERRY + "\",\"noDeposit\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.inMacro").value(true))
                .andExpect(jsonPath("$.noDeposit").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String job = jobOf(linkId);
        assertThat(jdbc.queryForObject("select kind from agent_macro_jobs where id = ?::uuid", String.class, job))
                .isEqualTo("CODE_LINK");
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                job);
        assertThat(macro).contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a" + MIX_EAN + "{Enter}")
                .contains("IFDIALOG|Les Mousquetaires|historii|Non|")
                .contains("WEBIFVALUE|Mercalys|txtZ1_CodeITM_TxtBox|^0*61000001$|")
                .contains("WEBREAD|Mercalys|txtZ4_CodeEAN_TxtBox|PRIO|")
                .contains("WEBIFDBLROW|Mercalys|dgDetail|%PRIO%|")
                .contains("WEBREAD|Mercalys|lstZ05_Unite_TxtBox|JEDN|")
                .contains("WEBKEY|Mercalys|txtZ02_CodeEAN_TxtBox|^a" + CHERRY + "{Tab}")
                .contains("WEBKEY|Mercalys|lstZ05_Unite_TxtBox|^a%JEDN%{Tab}")
                // Towar bez kaucji: kaucja z kodu priorytetowego nie jest przepisywana.
                .contains("WEBVALUE|Mercalys|lstZ06_Consigne_TxtBox|^\\s*0*\\s*$")
                .doesNotContain("^a%KAUCJA%")
                .contains("IFDIALOG|Les Mousquetaires|Utworzy|Oui|")
                .contains("WEBLABELS|Mercalys|").contains("WEBTILLS|Mercalys|SEND|");

        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Dopięto 5900398100038\"}")
                .andExpect(status().isNoContent());
        await(() -> jdbc.queryForObject("select done_at is not null from product_code_links where id = ?::uuid",
                Boolean.class, linkId));
        mvc.perform(get(links("")).cookie(owner))
                .andExpect(jsonPath("$[0].status").value("DONE"))
                .andExpect(jsonPath("$[0].inMacro").value(false))
                .andExpect(jsonPath("$[0].confirmed").value(false));
    }

    @Test
    void severalCodesOfOneArticleGoToOneMacro() throws Exception {
        String body = mvc.perform(post(links("/batch")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"" + MIX + "\",\"ean\":\"" + CHERRY + "\"},"
                                + "{\"itm8\":\"" + MIX + "\",\"ean\":\"" + LEMON + "\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].inMacro").value(true))
                .andExpect(jsonPath("$[1].inMacro").value(true))
                .andReturn().getResponse().getContentAsString();
        String job = jobOf(JsonPath.read(body, "$[0].id"));
        assertThat(jobOf(JsonPath.read(body, "$[1].id"))).isEqualTo(job);
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                job);
        // Jedna karta artykułu, oba kody na niej.
        assertThat(macro.split("txtZ4_CodeEAN_TxtBox\\|\\^a", -1)).hasSize(2);
        assertThat(macro).contains("^a" + CHERRY + "{Tab}").contains("^a" + LEMON + "{Tab}");
        assertThat(jdbc.queryForObject("select title from agent_macro_jobs where id = ?::uuid", String.class, job))
                .isEqualTo("Dopięcie kodów (2) → WODKA SMAKOWA MIX 0,5L");
    }

    /** Przeniesienie: makro usuwa kod ze starego artykułu, a dopiero potem dopina do właściwego. */
    @Test
    void movedCodeIsRemovedFromOldArticleFirst() throws Exception {
        String other = "5900398100106";
        String body = mvc.perform(post(links("/batch")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"" + MIX + "\",\"ean\":\"" + other + "\",\"moved\":true}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].inMacro").value(true))
                .andReturn().getResponse().getContentAsString();
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                jobOf(JsonPath.read(body, "$[0].id")));
        assertThat(macro).containsSubsequence(
                "WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a" + other + "{Enter}",
                "WEBIFVALUE|Mercalys|txtZ1_CodeITM_TxtBox|^0*61000002$|",
                "WEBIFVALUE|Mercalys|chkZ04_Prioritaire_CheckBox1|^tak$|",
                "WEBKEY|Mercalys|txtZ02_CodeEAN_TxtBox|^a17",
                "|0|Nowy priorytet zamiast " + other + ": 17",
                "WEBCLICK|Mercalys|btnB2_Supprimer_LnkBouton",
                "IFDIALOG|Les Mousquetaires|usun|Oui|",
                "WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a" + MIX_EAN + "{Enter}",
                "WEBKEY|Mercalys|txtZ02_CodeEAN_TxtBox|^a" + other + "{Tab}");
        // Każdy przeskok ma swoją etykietę dalej w makrze.
        String[] lines = macro.split("\r\n");
        for (int i = 0; i < lines.length; i++) {
            String[] parts = lines[i].split("\\|", -1);
            String label = switch (parts[0]) {
                case "WEBIFSEEN" -> parts[3];
                case "WEBIFVALUE", "IFDIALOG", "WEBIFDBLROW" -> parts[4];
                default -> null;
            };
            if (label != null) {
                assertThat(java.util.List.of(lines).subList(i, lines.length)).contains("LABEL|" + label);
            }
        }
    }

    /** Usunięcie kodu priorytetowego: najpierw priorytet na inny kod, potem kod znika, a kartoteka zna nowy główny. */
    @Test
    void removedPriorityCodeGivesPriorityToOtherCode() throws Exception {
        String codes = codeImport();
        code(codes, MIX, MIX_EAN, true, "1", "1");
        code(codes, MIX, CHERRY, false, "1", "1");
        String linkId = JsonPath.read(mvc.perform(post(links("/batch")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"" + MIX + "\",\"ean\":\"" + MIX_EAN + "\",\"removal\":true}]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$[0].removal").value(true))
                .andExpect(jsonPath("$[0].inMacro").value(true))
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        String job = jobOf(linkId);
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job);
        assertThat(macro).containsSubsequence("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a" + MIX_EAN + "{Enter}",
                "WEBIFDBLROW|Mercalys|dgDetail|" + CHERRY + "|", "Nowy priorytet zamiast " + MIX_EAN + ": " + CHERRY,
                "WEBCLICK|Mercalys|btnB2_Supprimer_LnkBouton", "Usunięto " + MIX_EAN)
                .doesNotContain("^a" + MIX_EAN + "{Tab}");
        // Każdy przeskok ma etykietę dalej w makrze.
        List<String> lines = List.of(macro.split("\r\n"));
        for (int i = 0; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\|", -1);
            String label = switch (parts[0]) {
                case "WEBIFSEEN" -> parts[3];
                case "WEBIFVALUE", "IFDIALOG", "WEBIFDBLROW" -> parts[4];
                default -> null;
            };
            if (label != null) {
                assertThat(lines.subList(i, lines.size())).contains("LABEL|" + label);
            }
        }

        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Nowy priorytet zamiast " + MIX_EAN
                + ": " + CHERRY + "\\r\\nUsunięto " + MIX_EAN + "\"}").andExpect(status().isNoContent());
        await(() -> jdbc.queryForObject("select done_at is not null from product_code_links where id = ?::uuid",
                Boolean.class, linkId));
        assertThat(jdbc.queryForObject("select ean from products where store_id = ?::uuid and itm8 = ?", String.class,
                storeId, MIX)).isEqualTo(CHERRY);
    }

    @Test
    void skippedCodeWaitsForRetryWithReason() throws Exception {
        String linkId = create(CHERRY);
        String job = jobOf(linkId);
        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Pominięto 5900398100038: "
                + "Mercalys nie przyjął kodu 5900398100038 (komunikat po wpisaniu)\"}")
                .andExpect(status().isNoContent());
        await(() -> jdbc.queryForObject("select failure is not null from product_code_links where id = ?::uuid",
                Boolean.class, linkId));
        mvc.perform(get(links("")).cookie(owner))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[0].failure").value("Mercalys nie przyjął kodu 5900398100038 (komunikat po "
                        + "wpisaniu)"));

        // „Ponów”: nowe makro z tym kodem.
        poll(agent);
        mvc.perform(post(links("/" + linkId + "/retry")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.inMacro").value(true));
        assertThat(jobOf(linkId)).isNotEqualTo(job);
    }

    /** Przerwane makro kilku kodów: „Ponów wszystkie” zleca je razem jednym makrem. */
    @Test
    void interruptedCodesRetryTogether() throws Exception {
        String body = mvc.perform(post(links("/batch")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"" + MIX + "\",\"ean\":\"" + CHERRY + "\"},"
                                + "{\"itm8\":\"" + MIX + "\",\"ean\":\"" + LEMON + "\"}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String first = JsonPath.read(body, "$[0].id");
        String second = JsonPath.read(body, "$[1].id");
        String job = jobOf(first);
        String ids = "{\"ids\":[\"" + first + "\",\"" + second + "\"]}";
        // Makro jeszcze trwa: nie ma czego ponawiać.
        mvc.perform(post(links("/retry")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(ids)).andExpect(status().isConflict());

        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":false,\"message\":\"Przerwane\"}")
                .andExpect(status().isNoContent());
        await(() -> jdbc.queryForObject("select count(*) = 2 from product_code_links where store_id = ?::uuid "
                + "and failure is not null and job_id is null", Boolean.class, storeId));

        poll(agent);
        mvc.perform(post(links("/retry")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(ids))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].inMacro").value(true))
                .andExpect(jsonPath("$[1].inMacro").value(true));
        assertThat(jobOf(first)).isEqualTo(jobOf(second)).isNotEqualTo(job);
    }

    @Test
    void emptyArticleCardGoesThroughProductFileAndLinksAgain() throws Exception {
        String linkId = create(LEMON);
        String job = jobOf(linkId);
        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Brak artykułu "
                + "5900398100045\"}").andExpect(status().isNoContent());
        await(() -> jdbc.queryForObject("select no_article_at is not null from product_code_links "
                + "where id = ?::uuid", Boolean.class, linkId));
        mvc.perform(get(links("")).cookie(owner)).andExpect(jsonPath("$[0].status").value("NO_ARTICLE"));

        // Bez dostawcy 538 pliku nie ma na kogo zrobić; podpowiedź cen z innej odmiany tej marki.
        mvc.perform(get(links("/" + linkId + "/article")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ean").value(MIX_EAN))
                .andExpect(jsonPath("$.vatPercent").value(23))
                .andExpect(jsonPath("$.supplierCode").doesNotExist())
                .andExpect(jsonPath("$.siblings[0].name").value("WODKA CYTRYNA 0,5L"))
                .andExpect(jsonPath("$.siblings[0].salePrice").value(31.99));
        String prices = "{\"purchasePrice\":9.80,\"salePrice\":29.99}";
        mvc.perform(post(links("/" + linkId + "/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(prices))
                .andExpect(status().isConflict());
        jdbc.update("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '538',
                    'SCAPR BAZA', '5252248481')""", storeId);
        mvc.perform(post(links("/" + linkId + "/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(prices))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_ARTICLE"))
                .andExpect(jsonPath("$.articleQueued").value(true));
        String item = jdbc.queryForObject("select file_item_id::text from product_code_links where id = ?::uuid",
                String.class, linkId);
        assertThat(jdbc.queryForObject("select file_name from store_file_queue where id = ?::uuid", String.class,
                item)).contains("DOPIECIE");

        // Makro nowych artykułów wczytało plik: kod idzie do makra dopięcia jeszcze raz.
        UUID fileJob = UUID.fromString(job);
        jdbc.update("update store_file_queue set macro_job_id = ? where id = ?::uuid", fileJob, item);
        poll(agent);
        macroService.afterMacro(new AgentMacroService.MacroEnded(UUID.fromString(storeId), fileJob,
                AgentMacroKind.PRODUCT_FILES, AgentMacroStatus.DONE));
        await(() -> jdbc.queryForObject("select job_id is not null and no_article_at is null from product_code_links "
                + "where id = ?::uuid", Boolean.class, linkId));
        assertThat(jobOf(linkId)).isNotEqualTo(job);
    }

    @Test
    void promoCodesSkipExistingAndCarryPackAndFactor() throws Exception {
        String codes = codeImport();
        code(codes, MIX, MIX_EAN, true, "1", "1");
        // Kod -30% już jest: zostają -50% i -70%.
        code(codes, MIX, "3000398100013", false, "1", "0.7");

        ProductCodeLinkService.PromoPlan plan = codeLinks.promoPlan(UUID.fromString(storeId), MIX_EAN, List.of(),
                null);
        assertThat(plan.product().itm8()).isEqualTo(MIX);
        assertThat(plan.packs()).isEmpty();
        assertThat(plan.codes()).extracting(ProductCodeLinkService.PromoCode::ean)
                .containsExactly("3000398100013", "5000398100011", "7000398100019");
        assertThat(plan.codes()).extracting(ProductCodeLinkService.PromoCode::state).containsExactly(
                ProductCodeLinkService.PromoState.PRESENT, ProductCodeLinkService.PromoState.NEW,
                ProductCodeLinkService.PromoState.NEW);
        assertThat(plan.codes().get(2).priceFactor()).isEqualByComparingTo("0.3");

        // Współczynnik niezgodny z początkiem kodu (50… = 0,5).
        mvc.perform(post(links("/batch")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"" + MIX + "\",\"ean\":\"5000398100011\","
                                + "\"salePack\":1,\"priceFactor\":0.7}]}"))
                .andExpect(status().isBadRequest());
        String body = mvc.perform(post(links("/batch")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codes\":[{\"itm8\":\"" + MIX + "\",\"ean\":\"5000398100011\","
                                + "\"salePack\":1,\"priceFactor\":0.5},{\"itm8\":\"" + MIX + "\","
                                + "\"ean\":\"7000398100019\",\"salePack\":1,\"priceFactor\":0.3}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].priceFactor").value(0.5))
                .andExpect(jsonPath("$[1].salePack").value(1))
                .andReturn().getResponse().getContentAsString();
        String job = jobOf(JsonPath.read(body, "$[0].id"));
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                job);
        assertThat(macro).contains("WEBKEY|Mercalys|txnZ08_Conditionnement_TxtBox|^a1{Tab}")
                .contains("WEBKEY|Mercalys|txnZ09_Coefficient_TxtBox|^a0,5{Tab}")
                .contains("WEBVALUE|Mercalys|txnZ09_Coefficient_TxtBox|^\\s*0*[,.]50*\\s*$|")
                .contains("WEBKEY|Mercalys|txnZ09_Coefficient_TxtBox|^a0,3{Tab}")
                // Kaucja zawsze z kodu priorytetowego.
                .contains("^a%KAUCJA%");

        // Po dopięciu: multikody z Mercalys, żeby kolektor i zlecenia dostały nowe kody.
        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + job + "/finish",
                "{\"ok\":true,\"message\":\"Dopięto 5000398100011\\nDopięto 7000398100019\"}")
                .andExpect(status().isNoContent());
        await(() -> jdbc.queryForObject("select count(*) = 1 from agent_macro_jobs where store_id = ?::uuid "
                + "and kind = 'DATA_UPDATE' and title = 'Multikody po dopięciu kodów'", Boolean.class, storeId));
    }

    /** Komputer po makrze ma jeszcze zgłoszony stan „zajęty”: multikody idą na niego, a nie na dłużej wolną kasę. */
    @Test
    void productCodesRunOnComputerThatLinkedCodes() throws Exception {
        String job = jobOf(create(CHERRY));
        String kasa = addAgent("Kasa");
        agentPost(agent, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        report(agent, 0, true);
        report(kasa, 3000, false);
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Dopięto 5900398100038\"}")
                .andExpect(status().isNoContent());
        await(() -> productCodesJob() != null);
        assertThat(productCodesJob()).isEqualTo("OFFERED Biuro");
    }

    /** Między wynikiem a zleceniem multikodów ten komputer dostał następne makro: multikody czekają na niego. */
    @Test
    void productCodesWaitInQueueForBusyComputer() throws Exception {
        String first = jobOf(create(CHERRY));
        agentPost(agent, "/macro-jobs/" + first + "/start", "").andExpect(status().isOk());
        report(agent, 0, true);
        String second = jobOf(create(LEMON));
        agentPost(agent, "/macro-jobs/" + first + "/finish",
                "{\"ok\":true,\"message\":\"Dopięto 5900398100038\"}").andExpect(status().isNoContent());
        await(() -> productCodesJob() != null);
        assertThat(productCodesJob()).isEqualTo("QUEUED -");

        agentPost(agent, "/macro-jobs/" + second + "/start", "").andExpect(status().isOk());
        agentPost(agent, "/macro-jobs/" + second + "/finish",
                "{\"ok\":true,\"message\":\"Dopięto 5900398100045\"}").andExpect(status().isNoContent());
        await(() -> "OFFERED Biuro".equals(productCodesJob()));
    }

    /** Stan i komputer zlecenia multikodów; {@code null} = jeszcze go nie ma. */
    private String productCodesJob() {
        return jdbc.queryForList("select j.status || ' ' || coalesce(a.name, '-') from agent_macro_jobs j "
                + "left join store_agents a on a.id = j.agent_id where j.store_id = ?::uuid "
                + "and j.kind = 'DATA_UPDATE' order by j.created_at", String.class, storeId)
                .stream().findFirst().orElse(null);
    }

    private void report(String key, int idle, boolean busy) throws Exception {
        agentPost(key, "/macro-jobs/poll", ("{\"idleSeconds\":%d,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":%s,\"playerVersion\":\"1.05\"}").formatted(idle, busy)).andExpect(status().isOk());
    }

    @Test
    void promoCodesAskWhichPackWhenCodesDiffer() {
        String codes = codeImport();
        code(codes, MIX, MIX_EAN, true, "1", "1");
        code(codes, MIX, "5900398100205", false, "0.25", "1");
        UUID store = UUID.fromString(storeId);

        ProductCodeLinkService.PromoPlan choice = codeLinks.promoPlan(store, MIX, List.of(30), null);
        assertThat(choice.codes()).isEmpty();
        assertThat(choice.packs()).extracting(ProductCodeLinkService.PackOption::ean)
                .containsExactly(MIX_EAN, "5900398100205");

        ProductCodeLinkService.PromoPlan single = codeLinks.promoPlan(store, MIX, List.of(30),
                new BigDecimal("0.25"));
        assertThat(single.baseEan()).isEqualTo("5900398100205");
        assertThat(single.pack()).isEqualByComparingTo("0.25");
        assertThat(single.codes().getFirst().ean()).startsWith("300039810020");
    }

    private String codeImport() {
        return jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, missing_count)
                values (?::uuid, 'multikody.xlsx', now(), 1, 1, 0, 0) returning id::text""", String.class, storeId);
    }

    private void code(String codeImport, String itm8, String ean, boolean prio, String pack, String factor) {
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, name, prio, sale_pack, price_factor, deposit_code,
                    first_import_id, last_import_id)
                values (?::uuid, ?, ?, 'WODKA', ?, ?::numeric, ?::numeric, 30, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, prio, pack, factor, codeImport, codeImport);
    }

    private String create(String ean) throws Exception {
        return JsonPath.read(mvc.perform(post(links("")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"" + MIX + "\",\"ean\":\"" + ean + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String jobOf(String linkId) {
        return jdbc.queryForObject("select job_id::text from product_code_links where id = ?::uuid", String.class,
                linkId);
    }

    private static void await(Supplier<Boolean> condition) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            if (Boolean.TRUE.equals(condition.get())) {
                return;
            }
            Thread.sleep(100);
        }
        assertThat(condition.get()).as("warunek po makrze").isTrue();
    }

    private String links(String path) {
        return "/api/stores/" + storeId + "/product-code-links" + path;
    }

    private void product(String productImport, String itm8, String ean, String name, String purchase, String sale) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, brand, nomenclature, vat_code,
                    deposit_code, purchase_price, sale_price, active, priority_ean, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, ?, ?, 'OGINSKI', '12 01 01', 1, 30, ?::numeric, ?::numeric, true, true,
                    ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, purchase, sale, productImport, productImport);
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
