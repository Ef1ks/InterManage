package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.assistant.component.AssistantPhotoReader;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.plucard.component.PluLabelReader;
import com.intermanage.backend.plucard.entity.PluProductType;
import com.intermanage.backend.plucard.service.PluCodeService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kody wagi i PLU z asystenta: kod wagi producenta (29…) dopina się jako wzór z zerami, „dodaj kod PLU” bierze wolny
 * kod 24, dopina go, zakłada PLU makrem Karty PLU ze składem z etykiety i oddaje numer PLU.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PluCodeIntegrationTests {

    private static final String CURD = "0000099006878";
    private static final String CURD_EAN = "5903154000078";
    private static final String HAM = "0000099045866";
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    PluCodeService pluCodes;

    @MockitoBean
    AssistantModel model;

    @MockitoBean
    AssistantPhotoReader photoReader;

    @MockitoBean
    PluLabelReader labelReader;

    private Cookie owner;
    private String storeId;
    private String agent;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep wagi\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 2, 2, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(productImport, CURD, CURD_EAN, "SER TWAROGOWY POLTLUSTY KRAJ");
        product(productImport, HAM, "2405770000000", "SZYNKA Z SER");
        String codeImport = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, missing_count)
                values (?::uuid, 'multikody.xlsx', now(), 1, 1, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, name, prio, first_import_id, last_import_id)
                values (?::uuid, ?, '2962526000000', 'SER', false, ?::uuid, ?::uuid)""", storeId, CURD, codeImport,
                codeImport);
        mvc.perform(put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}")).andExpect(status().isOk());
        List<String> keys = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/agents").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Biuro\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.agents[?(@.key)].key");
        agent = keys.getFirst();
        poll();
        when(model.configured()).thenReturn(true);
    }

    @Test
    void producerWeightCodeIsLinkedAsTemplate() throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[
                  {"functionCall":{"name":"check_code","args":{"ean":"2962525006449"}}},
                  {"functionCall":{"name":"propose_code_link","args":{"itm8":"99006878","ean":"2962525006449"}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"To twaróg, mogę dopiąć kod."}]}"""));
        ask("Dopnij 2962525006449").andExpect(jsonPath("$.answer.codeProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.codeProposals[0].itm8").value(CURD))
                .andExpect(jsonPath("$.answer.codeProposals[0].ean").value("2962525000000"));

        String link = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/product-code-links").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"" + CURD + "\",\"ean\":\"2962525000000\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ean").value("2962525000000"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("""
                select j.macro from agent_macro_jobs j join product_code_links l on l.job_id = j.id
                where l.id = ?::uuid""", String.class, link)).contains("^a2962525000000{Tab}");
    }

    @Test
    void pluForArticleWithoutScaleCodeLinksFreeCodeThenCreatesPlu() throws Exception {
        when(photoReader.read(any())).thenReturn(List.of());
        when(labelReader.read(any(), anyString(), anyList())).thenReturn(new PluLabelReader.Reading("Twaróg",
                "mleko, śmietanka", null, "OSM Śrem", "Przechowywać w temp. 2-8°C", PluProductType.CHEESE, 1,
                new BigDecimal("0.9"), List.of(), List.of()));
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_plu_code","args":{"itm8":"99006878"}}}]}"""),
                response("""
                        {"role":"model","parts":[{"text":"Pokazuję propozycję."}]}"""));
        String reply = mvc.perform(multipart(assistant("/ask"))
                        .file(new MockMultipartFile("files", "a.png", "image/png", PNG))
                        .param("question", "Dodaj kod PLU do twarogu").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.pluProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.pluProposals[0].scaleEan").doesNotExist())
                .andExpect(jsonPath("$.answer.pluProposals[0].composition").value("mleko, smietanka"))
                .andExpect(jsonPath("$.answer.pluProposals[0].producer").value("OSM Srem"))
                .andExpect(jsonPath("$.answer.pluProposals[0].shelfLifeDays").value(4))
                .andReturn().getResponse().getContentAsString();
        String proposal = JsonPath.read(reply, "$.answer.pluProposals[0].id");

        String body = """
                {"proposalId":"%s","itm8":"%s","composition":"mleko, smietanka","producer":"OSM Srem",
                 "shelfLifeDays":4}""".formatted(proposal, CURD);
        String id = JsonPath.read(create(body).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LINKING"))
                .andExpect(jsonPath("$.newScaleCode").value(true))
                .andExpect(jsonPath("$.scaleEan").value("2400010000000"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        create(body).andExpect(status().isConflict());

        String linkJob = jdbc.queryForObject("""
                select l.job_id::text from plu_code_requests r join product_code_links l on l.id = r.code_link_id
                where r.id = ?::uuid""", String.class, id);
        finish(linkJob, "{\"ok\":true,\"message\":\"Dopięto 2400010000000\"}");
        await(() -> macroJob(id) != null);
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                macroJob(id));
        // Kod 24 jest dodatkowym kodem: karta po ITM8, PLU na wierszu kodu 24.
        assertThat(macro).contains("txtZ1_CodeITM_TxtBox|^a99006878{Enter}").contains("^0*99006878$")
                .contains("WEBDBLROW|Mercalys|dgDetail|2400010000000|")
                .contains("WEBSET|Mercalys|txtZ15_Composition_TxtBox|mleko, smietanka|");

        takeTurn(macroJob(id));
        finish(macroJob(id), "{\"ok\":true,\"message\":\"\",\"codes\":[\"0\",\"137\"]}");
        mvc.perform(get(plu("/" + id)).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.pluCode").value("137"));
        mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner))
                .andExpect(jsonPath("$.messages[1].pluProposals[0].request.pluCode").value("137"))
                .andExpect(jsonPath("$.messages[1].pluProposals[0].request.scaleEan").value("2400010000000"));

        // Pytanie o numer: jest w historii, w wyszukiwaniu i na karcie, zanim przyjdzie w raporcie kartoteki.
        String details = """
                {"role":"model","parts":[
                  {"functionCall":{"name":"find_articles","args":{"query":"TWAROGOWY"}}},
                  {"functionCall":{"name":"article_details","args":{"itm8":"99006878"}}}]}""";
        String text = "{\"role\":\"model\",\"parts\":[{\"text\":\"PLU 137\"}]}";
        when(model.generate(any())).thenReturn(response(details), response(text));
        String next = "{\"question\":\"Jaki numer?\",\"conversationId\":\""
                + JsonPath.read(reply, "$.conversation.id") + "\"}";
        mvc.perform(post(assistant("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(next)).andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.articles[0].pluCode").value("137"))
                .andExpect(jsonPath("$.answer.articles[0].scaleCode").value("2400010000000"));
        JsonNode contents = lastContents();
        assertThat(contents.path(1).toString()).contains("stan: założony, numer PLU 137, kod 24: 2400010000000");
        JsonNode results = contents.path(contents.size() - 1).path("parts");
        assertThat(results.path(0).toString()).contains("\"pluCode\":\"137\"");
        assertThat(results.path(1).toString()).contains("\"pluCode\":\"137\"");

        // Nowszy raport z innym numerem wygrywa, pusty niczego nie kasuje.
        jdbc.update("""
                update product_imports set report_generated_at = localtimestamp + interval '2 days'
                where store_id = ?::uuid""", storeId);
        jdbc.update("update products set plu = '' where store_id = ?::uuid and itm8 = ?", storeId, CURD);
        assertThat(pluCodes.forArticles(UUID.fromString(storeId), List.of(CURD)).get(CURD).pluCode()).isEqualTo("137");
        jdbc.update("update products set plu = '0205' where store_id = ?::uuid and itm8 = ?", storeId, CURD);
        assertThat(pluCodes.forArticles(UUID.fromString(storeId), List.of(CURD)).get(CURD).pluCode()).isEqualTo("205");
        jdbc.update("update products set plu = '' where store_id = ?::uuid and itm8 = ?", storeId, HAM);
        assertThat(pluCodes.forArticles(UUID.fromString(storeId), List.of(HAM)).get(HAM).state()).isEqualTo("NONE");
    }

    /**
     * Pięć artykułów jednym „Tak”: wolne kody 24 jednym makrem bez cen, potem jedno makro PLU z cenami na końcu. Makro
     * staje na trzecim: gotowe są gotowe i dostają ceny, a resztę ponawia jedno makro.
     */
    @Test
    void severalArticlesGoTogetherAndPricesGoOnceAtTheEnd() throws Exception {
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "0000099000001", "5903154000108", "SER EDAMSKI");
        product(productImport, "0000099000002", "5903154000115", "SER GOUDA");
        product(productImport, "0000099000003", "5903154000122", "SER SALAMI");
        List<String> itm8 = List.of(CURD, HAM, "0000099000001", "0000099000002", "0000099000003");
        List<String> calls = itm8.stream().map(code -> """
                {"functionCall":{"name":"propose_plu_code","args":{"itm8":"%s"}}}""".formatted(code)).toList();
        when(model.generate(any())).thenReturn(
                response("{\"role\":\"model\",\"parts\":[" + String.join(",", calls) + "]}"),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Pokazuję propozycje.\"}]}"));
        ask("Załóż PLU dla tych pięciu").andExpect(jsonPath("$.answer.pluProposals", hasSize(5)));

        String items = String.join(",", itm8.stream().map(code -> "{\"itm8\":\"" + code + "\"}").toList());
        String created = batch("/batch", "{\"items\":[" + items + "]}").andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[?(@.status != 'LINKING')]", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(created, "$[*].id");
        List<String> codes = JsonPath.read(created, "$[*].scaleEan");
        batch("/batch", "{\"items\":[" + items + "]}").andExpect(status().isConflict());

        List<String> linkJobs = jdbc.queryForList("""
                select distinct job_id::text from product_code_links where store_id = ?::uuid""", String.class,
                storeId);
        assertThat(linkJobs).hasSize(1);
        assertThat(macro(linkJobs.getFirst())).contains("^a" + codes.get(0) + "{Tab}", "^a" + codes.get(4) + "{Tab}")
                .doesNotContain("WEBLABELS", "WEBTILLS");
        // Kod czwartego artykułu się nie dopiął: reszta idzie bez niego.
        finish(linkJobs.getFirst(), "{\"ok\":true,\"message\":\"Dopięto " + codes.get(0) + "\\nDopięto "
                + codes.get(2) + "\\nPominięto " + codes.get(3) + ": powód\\nDopięto " + codes.get(4) + "\"}");
        await(() -> macroJob(ids.get(0)) != null);
        String job = macroJob(ids.get(0));
        assertThat(List.of(macroJob(ids.get(1)), macroJob(ids.get(2)), macroJob(ids.get(4)))).containsOnly(job);
        assertThat(macroJob(ids.get(3))).isNull();
        assertThat(macro(job).split("WEBTILLS\\|", -1)).hasSize(2);
        assertThat(macro(job).indexOf("WEBLABELS|")).isGreaterThan(macro(job).lastIndexOf("dgDetail"));

        // Pierwszy ma linię podsumowania, drugi sam skończony krok.
        takeTurn(job);
        finish(job, "{\"ok\":false,\"message\":\"#DONE|2\\nKod PLU " + codes.get(0) + ": 137\\nbłąd\"}");
        await(() -> jdbc.queryForObject("select failure is not null from plu_code_requests where id = ?::uuid",
                Boolean.class, ids.get(4)));
        mvc.perform(get(plu("/" + ids.get(0))).cookie(owner)).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.pluCode").value("137"));
        mvc.perform(get(plu("/" + ids.get(1))).cookie(owner)).andExpect(jsonPath("$.status").value("DONE"));
        mvc.perform(get(plu("/" + ids.get(2))).cookie(owner)).andExpect(jsonPath("$.status").value("FAILED"));
        await(() -> jdbc.queryForObject("""
                select count(*) = 1 from agent_macro_jobs where store_id = ?::uuid and kind = 'PENDING_LABELS'""",
                Boolean.class, storeId));

        // Cenówki z telefonu: tylko gotowych kodów, w jednym pliku dla komputera sklepu.
        batch("/labels", "{\"ids\":[\"" + ids.get(0) + "\",\"" + ids.get(2) + "\"]}").andExpect(status().isConflict());
        batch("/labels", "{\"ids\":[\"" + ids.get(0) + "\",\"" + ids.get(1) + "\"]}").andExpect(status().isNoContent());
        assertThat(jdbc.queryForList("""
                select convert_from(content, 'UTF8') from store_file_queue
                where store_id = ?::uuid and file_name like 'ETIQUETTE%'""", String.class, storeId))
                .containsExactly(codes.get(0) + "0001\r\n" + codes.get(1) + "0001\r\n");

        batch("/retry", "{\"ids\":[\"" + ids.get(0) + "\"]}").andExpect(status().isConflict());
        batch("/retry", "{\"ids\":[\"" + ids.get(2) + "\",\"" + ids.get(4) + "\"]}").andExpect(status().isOk());
        String again = macroJob(ids.get(2));
        assertThat(again).isNotNull().isNotEqualTo(job).isEqualTo(macroJob(ids.get(4)));
        assertThat(macro(again)).doesNotContain(codes.get(0));

        // Anulowanie jednego nie zatrzymuje drugiego z tego samego makra.
        if ("QUEUED".equals(jobStatus(again)) || "OFFERED".equals(jobStatus(again))) {
            batch("/" + ids.get(2) + "/cancel", "").andExpect(jsonPath("$.status").value("CANCELLED"));
            String last = macroJob(ids.get(4));
            assertThat(last).isNotNull().isNotEqualTo(again);
            assertThat(macro(last)).contains(codes.get(4)).doesNotContain(codes.get(2));
        }
    }

    private String macro(String job) {
        return jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job);
    }

    private String jobStatus(String job) {
        return jdbc.queryForObject("select status from agent_macro_jobs where id = ?::uuid", String.class, job);
    }

    private ResultActions batch(String path, String body) throws Exception {
        return mvc.perform(post(plu(path)).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    void cakeIsReplacedInItsOwnScaleSection() throws Exception {
        jdbc.update("""
                update products set plu = '205', nomenclature = '35 01 02', name = 'SERNIK'
                where store_id = ?::uuid and itm8 = ?""", storeId, HAM);
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_plu_code",
                  "args":{"itm8":"99045866","replace":true}}}]}"""),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Pokazuję.\"}]}"));
        ask("Usuń PLU sernika i załóż od nowa").andExpect(jsonPath("$.answer.pluProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.pluProposals[0].replacedPlu").value("205"))
                .andExpect(jsonPath("$.answer.pluProposals[0].section").value("2"));

        create("{\"itm8\":\"" + HAM + "\"}").andExpect(status().isConflict());
        create("{\"itm8\":\"" + CURD + "\",\"replace\":true}").andExpect(status().isConflict());
        String id = JsonPath.read(create("{\"itm8\":\"" + HAM + "\",\"replace\":true}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(macro(macroJob(id))).contains("btnB7_SupprimerPLU_LnkBouton",
                "lstZ11_SectionPLUCode_TxtBox|^a2{Tab}").doesNotContain("lstZ11_SectionPLUCode_TxtBox|^a1{Tab}");
    }

    @Test
    void assistantChangesOnlyGivenFieldsOfExistingPluCard() throws Exception {
        jdbc.update("update products set plu = '205' where store_id = ?::uuid and itm8 = ?", storeId, HAM);
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_plu_code",
                  "args":{"itm8":"99045866","producer":"Zakłady Mięsne Łuków","shelf_life_days":7}}}]}"""),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Pokazuję.\"}]}"));
        ask("Zmień producenta szynki na Zakłady Mięsne Łuków i termin na 7 dni")
                .andExpect(jsonPath("$.answer.pluProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.pluProposals[0].editedPlu").value("205"))
                .andExpect(jsonPath("$.answer.pluProposals[0].replacedPlu").doesNotExist())
                .andExpect(jsonPath("$.answer.pluProposals[0].producer").value("Zaklady Miesne Lukow"))
                .andExpect(jsonPath("$.answer.pluProposals[0].composition").doesNotExist())
                .andExpect(jsonPath("$.answer.pluProposals[0].shelfLifeDays").value(7));

        // Wyrób na sztuki z kodem PLU też: zmiana tekstów nie rusza jednostki, więc bez pytania o wagę.
        jdbc.update("update products set unit = 'szt' where store_id = ?::uuid and itm8 = ?", storeId, HAM);
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_plu_code",
                  "args":{"itm8":"99045866","composition":"panga 52,6%, wloszczyzna 8,6%","shelf_life_days":5}}}]}"""),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Pokazuję.\"}]}"));
        ask("Ustaw 5 dni terminu i dodaj skład")
                .andExpect(jsonPath("$.answer.pluProposals", hasSize(1)))
                .andExpect(jsonPath("$.answer.pluProposals[0].editedPlu").value("205"))
                .andExpect(jsonPath("$.answer.pluProposals[0].shelfLifeDays").value(5));

        // Sam termin też jest zmianą; bez żadnego pola nie ma czego zmieniać.
        create("{\"itm8\":\"" + HAM + "\"}").andExpect(status().isConflict());
        String id = JsonPath.read(create("{\"itm8\":\"" + HAM + "\",\"shelfLifeDays\":7}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.textsOnly").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(macro(macroJob(id))).contains("txtZ10_DateLimiteConso_TxtBox|^a7")
                .doesNotContain("lstZ16_TypePLU", "lstZ11_SectionPLUCode", "lstZ28_Unite");
        // Artykuł bez kodu PLU dostaje zwykłe zlecenie z kodem.
        String other = JsonPath.read(create("{\"itm8\":\"" + CURD + "\",\"shelfLifeDays\":4}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.textsOnly").value(false))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(other).isNotEqualTo(id);
    }

    /** „Zmień Kartę PLU” na karcie artykułu: teksty wpisane ostatnio z programu i nigdy nowy kod PLU. */
    @Test
    void pluCardChangesFromArticleCard() throws Exception {
        create("{\"itm8\":\"" + CURD + "\",\"shelfLifeDays\":4,\"textsOnly\":true}").andExpect(status().isConflict());
        cardArticle().andExpect(status().isOk()).andExpect(jsonPath("$.pluCode").doesNotExist());

        jdbc.update("update products set plu = '205' where store_id = ?::uuid and itm8 = ?", storeId, HAM);
        cardArticle().andExpect(jsonPath("$.pluCode").value("205"))
                .andExpect(jsonPath("$.scaleEan").value("2405770000000"))
                .andExpect(jsonPath("$.composition").doesNotExist()).andExpect(jsonPath("$.order").doesNotExist());

        changeCard("\"composition\":\"Mięso, sól\",\"producer\":\"Zakład A\"", false);
        changeCard("\"producer\":\"Zakład B\",\"shelfLifeDays\":7,\"clear\":[\"COMPOSITION\"]", true);
        cardArticle().andExpect(jsonPath("$.composition").doesNotExist())
                .andExpect(jsonPath("$.producer.value").value("Zaklad B"))
                .andExpect(jsonPath("$.producer.sentAt").isNotEmpty())
                .andExpect(jsonPath("$.shelfLifeDays.value").value("7"))
                .andExpect(jsonPath("$.storage").doesNotExist())
                .andExpect(jsonPath("$.order.status").value("DONE"));
    }

    private void changeCard(String fields, boolean knownText) throws Exception {
        if (knownText) {
            cardArticle().andExpect(jsonPath("$.composition.value").value("Mieso, sol"));
        }
        String id = JsonPath.read(create("{\"itm8\":\"" + HAM + "\",\"textsOnly\":true," + fields + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.textsOnly").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cardArticle().andExpect(jsonPath("$.order.status").value("WAITING"));
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?::uuid", macroJob(id));
        jdbc.update("update plu_code_requests set done_at = now() where id = ?::uuid", id);
    }

    private ResultActions cardArticle() throws Exception {
        return mvc.perform(get("/api/stores/" + storeId + "/plu-codes/article").param("itm8", HAM).cookie(owner));
    }

    /** „Usuń PLU” bez nowego i „wyczyść Kartę PLU”: obie zmiany z rozmowy do makra. */
    @Test
    void pluIsRemovedOrItsCardCleared() throws Exception {
        create("{\"itm8\":\"" + HAM + "\",\"remove\":true}").andExpect(status().isConflict());
        jdbc.update("update products set plu = '205' where store_id = ?::uuid and itm8 = ?", storeId, HAM);
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_plu_code",
                  "args":{"itm8":"99045866","clear":["COMPOSITION","SHELF_LIFE"]}}}]}"""),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Pokazuję.\"}]}"));
        ask("Wyczyść skład i termin szynki")
                .andExpect(jsonPath("$.answer.pluProposals[0].editedPlu").value("205"))
                .andExpect(jsonPath("$.answer.pluProposals[0].clear", hasSize(2)));
        String cleared = JsonPath.read(create("{\"itm8\":\"" + HAM + "\",\"clear\":[\"COMPOSITION\",\"SHELF_LIFE\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.textsOnly").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(macro(macroJob(cleared))).contains("txtZ15_Composition_TxtBox", "txtZ10_DateLimiteConso_TxtBox")
                .doesNotContain("txtZ16_Fabricant", "txtZ17_MsgConservation", "btnB7_SupprimerPLU");
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where store_id = ?::uuid", storeId);
        jdbc.update("update plu_code_requests set cancelled_at = now() where id = ?::uuid", cleared);

        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_plu_code",
                  "args":{"itm8":"99045866","remove":true}}}]}"""),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Pokazuję.\"}]}"));
        ask("Usuń PLU szynki").andExpect(jsonPath("$.answer.pluProposals[0].removedPlu").value("205"));
        String removed = JsonPath.read(create("{\"itm8\":\"" + HAM + "\",\"remove\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.removePlu").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(macro(macroJob(removed))).contains("btnB7_SupprimerPLU_LnkBouton")
                .doesNotContain("lstZ11_SectionPLUCode", "btnB6_FichePLU");
    }

    @Test
    void failedLinkOfScaleCodeStopsPluUntilRetry() throws Exception {
        String id = JsonPath.read(create("{\"itm8\":\"" + CURD + "\"}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String linkJob = jdbc.queryForObject("""
                select l.job_id::text from plu_code_requests r join product_code_links l on l.id = r.code_link_id
                where r.id = ?::uuid""", String.class, id);
        finish(linkJob, "{\"ok\":true,\"message\":\"Pominięto 2400010000000: Mercalys nie przyjął kodu\"}");
        await(() -> jdbc.queryForObject("select failure is not null from plu_code_requests where id = ?::uuid",
                Boolean.class, id));
        assertThat(macroJob(id)).isNull();
        mvc.perform(get(plu("/" + id)).cookie(owner)).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failure").value(org.hamcrest.Matchers.containsString("nie przyjął kodu")));
        poll();
        mvc.perform(post(plu("/" + id + "/retry")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LINKING"));
    }

    @Test
    void existingScaleCodeGoesStraightToPluAndCanBeCancelledAndRestored() throws Exception {
        String id = JsonPath.read(create("{\"itm8\":\"" + HAM + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.newScaleCode").value(false))
                .andExpect(jsonPath("$.scaleEan").value("2405770000000"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("select count(*) from product_code_links where store_id = ?::uuid",
                Integer.class, storeId)).isZero();
        String job = macroJob(id);
        mvc.perform(post(plu("/" + id + "/cancel")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbc.queryForObject("select status from agent_macro_jobs where id = ?::uuid", String.class, job))
                .isEqualTo("CANCELLED");
        mvc.perform(post(plu("/" + id + "/restore")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));
        poll();
        mvc.perform(post(plu("/" + id + "/retry")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(macroJob(id)).isNotEqualTo(job);
    }

    private JsonNode lastContents() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodies = ArgumentCaptor.forClass(Map.class);
        verify(model, atLeastOnce()).generate(bodies.capture());
        return json.valueToTree(bodies.getValue()).path("contents");
    }

    private String macroJob(String id) {
        return jdbc.queryForObject("select macro_job_id::text from plu_code_requests where id = ?::uuid",
                String.class, id);
    }

    /** Po dopięciu kodu w kolejce są też multikody: jedyny komputer kończy je, jeśli dostał je przed kodem PLU. */
    private void takeTurn(String job) throws Exception {
        for (int i = 0; i < 50; i++) {
            poll();
            List<String> offered = jdbc.queryForList("select id::text from agent_macro_jobs where store_id = ?::uuid "
                    + "and status = 'OFFERED'", String.class, storeId);
            if (offered.contains(job)) {
                return;
            }
            for (String other : offered) {
                finish(other, "{\"ok\":true,\"message\":\"\"}");
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Komputer nie dostał makra kodu PLU");
    }

    private void finish(String job, String body) throws Exception {
        agentPost("/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost("/macro-jobs/" + job + "/finish", body).andExpect(status().isNoContent());
    }

    private void poll() throws Exception {
        agentPost("/macro-jobs/poll", "{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"1.36\"}").andExpect(status().isOk());
    }

    private ResultActions agentPost(String path, String body) throws Exception {
        var request = post("/api/store-agent" + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + agent);
        return mvc.perform(body.isEmpty() ? request : request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions create(String body) throws Exception {
        return mvc.perform(post(plu("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions ask(String question) throws Exception {
        return mvc.perform(post(assistant("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"" + question + "\"}")).andExpect(status().isOk());
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private String assistant(String path) {
        return "/api/stores/" + storeId + "/assistant" + path;
    }

    private String plu(String path) {
        return "/api/stores/" + storeId + "/plu-codes" + path;
    }

    private void product(String productImport, String itm8, String ean, String name) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, unit, purchase_price, sale_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, 'KG', 12.78, 19.99, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, productImport, productImport);
    }

    private static void await(Supplier<Boolean> condition) throws InterruptedException {
        for (int i = 0; i < 50 && !Boolean.TRUE.equals(condition.get()); i++) {
            Thread.sleep(100);
        }
        assertThat(condition.get()).as("warunek po makrze").isTrue();
    }
}
