package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.plucard.component.PluLabelReader;
import com.intermanage.backend.plucard.entity.PluProductType;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Karta PLU ze zdjęcia etykiety: pewny odczyt od razu zleca makro, niepewny czeka na wybór artykułu, teksty są
 * oczyszczone, a po udanym makrze ruszają oczekujące etykiety i ceny na kasy.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PluCardIntegrationTests {

    /** Najmniejszy nagłówek JPEG: serwer rozpoznaje typ po pierwszych bajtach. */
    private static final byte[] PHOTO = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    PluLabelReader reader;

    private Cookie owner;
    private String storeId;
    private String salad;
    private String ham;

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
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 3, 3, 0, 0, 0) returning id""", String.class, storeId);
        // Kolejność listy dla AI: po nazwie, więc 1 = SALATKA, 2 = SZYNKA Z SER; artykuł bez kodu 24 poza listą.
        salad = product(productImport, "0000099045865", "2405760000000", "SALATKA SLEDZIOWA BIALA");
        ham = product(productImport, "0000099045866", "2405770000000", "SZYNKA Z SER");
        product(productImport, "0000099045867", "5900000000001", "SZYNKA PAKOWANA");
    }

    @Test
    void certainReadingStartsMacroAndLabelsFollow() throws Exception {
        when(reader.read(any(), anyString(), anyList())).thenReturn(new PluLabelReader.Reading(
                "Szynka ze szpinakiem i fetą", "wieprzowina 80%,\nszpinak, ser feta (mleko) | sól",
                "Wartość odżywcza w 100 g:\nenergia 1046 kJ/250 kcal,\ntłuszcz 18 g",
                "Zakład Mięsny Łąka, ul. Polna 1", "Przechowywać w temp. 0-6°C", PluProductType.COLD_CUT, 2,
                new BigDecimal("0.95"), List.of(1), List.of()));
        String agent = addAgent("Biuro");
        poll(agent);

        String body = scan().andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.certain").value(true))
                .andExpect(jsonPath("$.article.id").value(ham))
                .andExpect(jsonPath("$.candidates[0].id").value(ham))
                .andExpect(jsonPath("$.candidates[1].id").value(salad))
                .andExpect(jsonPath("$.candidates.length()").value(2))
                .andExpect(jsonPath("$.composition").value("wieprzowina 80%, szpinak, ser feta (mleko) sol. "
                        + "Wartosc odzywcza w 100 g: energia 1046 kJ/250 kcal, tluszcz 18 g"))
                .andExpect(jsonPath("$.producer").value("Zaklad Miesny Laka, ul. Polna 1"))
                .andExpect(jsonPath("$.storage").value("Przechowywac w temp. 0-6 st. C"))
                .andExpect(jsonPath("$.shelfLifeDays").value(4))
                .andExpect(jsonPath("$.macro.status").value("OFFERED"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        String job = JsonPath.read(body, "$.macro.id");
        assertThat(jdbc.queryForObject("select kind from agent_macro_jobs where id = ?::uuid", String.class, job))
                .isEqualTo("PLU_CARD");

        String macro = JsonPath.read(agentPost(agent, "/macro-jobs/" + job + "/start", "")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(macro).contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a2405770000000{Enter}")
                .contains("WEBSET|Mercalys|txtZ16_Fabricant_TxtBox|Zaklad Miesny Laka, ul. Polna 1|30000")
                .contains("WEBKEY|Mercalys|txtZ10_DateLimiteConso_TxtBox|^a4");
        mvc.perform(get(url("/" + id)).cookie(owner)).andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.pluCode").doesNotExist());

        // Druga zmiana w trakcie: karta jest już wysłana.
        confirm(id, salad, "OTHER").andExpect(status().isConflict());

        // RetiloDo oddaje odczytany kod PLU (pusty z pierwszego odczytu, potem nadany numer klawisza wagi).
        agentPost(agent, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"\",\"codes\":[\"0\",\"137\"]}")
                .andExpect(status().isNoContent());
        String labels = null;
        for (int i = 0; i < 50 && labels == null; i++) {
            Thread.sleep(100);
            labels = jdbc.queryForObject("select labels_job_id::text from plu_card_requests where id = ?::uuid",
                    String.class, id);
        }
        assertThat(labels).isNotNull();
        assertThat(jdbc.queryForObject("select kind from agent_macro_jobs where id = ?::uuid", String.class, labels))
                .isEqualTo("PENDING_LABELS");
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.status").value("LABELS"))
                .andExpect(jsonPath("$.pluCode").value("137"))
                .andExpect(jsonPath("$.labels.id").value(labels));
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?::uuid", labels);
        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].status").value("DONE"));

        // AI pomyliło artykuł mimo pewności: po skończonym makrze kartę można poprawić i wysłać jeszcze raz.
        confirm(id, salad, "OTHER").andExpect(status().isOk())
                .andExpect(jsonPath("$.article.id").value(salad))
                .andExpect(jsonPath("$.labels").doesNotExist());
    }

    @Test
    void uncertainReadingWaitsForChoiceAndCanBeCancelled() throws Exception {
        when(reader.read(any(), anyString(), anyList())).thenReturn(new PluLabelReader.Reading(
                "Sałatka", "śledź, majonez", null, null, null, PluProductType.OTHER, 1, new BigDecimal("0.6"),
                List.of(2, 7, 1), List.of()));
        String id = JsonPath.read(scan().andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TO_CONFIRM"))
                .andExpect(jsonPath("$.certain").value(false))
                .andExpect(jsonPath("$.candidates.length()").value(2))
                .andExpect(jsonPath("$.shelfLifeDays").doesNotExist())
                .andExpect(jsonPath("$.macro").doesNotExist())
                .andReturn().getResponse().getContentAsString(), "$.id");

        // Żadna propozycja nie pasuje: wyszukiwarka tylko wśród artykułów wagowych, każde słowo, bez polskich liter.
        mvc.perform(get(url("/articles")).param("query", "szynka ser").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(ham));
        mvc.perform(get(url("/articles")).param("query", "sałatka").cookie(owner))
                .andExpect(jsonPath("$[0].id").value(salad));
        mvc.perform(get(url("/articles")).param("query", "szynka").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1));

        // Artykuł bez kodu wagi 24 nie przejdzie; ser dostaje 10 dni.
        String other = jdbc.queryForObject("select id::text from products where store_id = ?::uuid and ean = ?",
                String.class, storeId, "5900000000001");
        confirm(id, other, "CHEESE").andExpect(status().isBadRequest());
        String job = JsonPath.read(confirm(id, salad, "CHEESE").andExpect(status().isOk())
                .andExpect(jsonPath("$.article.id").value(salad))
                .andExpect(jsonPath("$.shelfLifeDays").value(10))
                .andExpect(jsonPath("$.composition").value("sledz, majonez z jajami"))
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andReturn().getResponse().getContentAsString(), "$.macro.id");
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job))
                .contains("WEBKEY|Mercalys|txtZ10_DateLimiteConso_TxtBox|^a10");

        mvc.perform(post(url("/" + id + "/cancel")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbc.queryForObject("select status from agent_macro_jobs where id = ?::uuid", String.class, job))
                .isEqualTo("CANCELLED");
        mvc.perform(post(url("/" + id + "/restore")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
    }

    @Test
    void labelBarcodeFindsArticleBeforeAiProposals() throws Exception {
        // AI wskazało sałatkę, ale kod wagowy z etykiety (2405770 + waga + cyfra kontrolna) to szynka; kod ze złą
        // cyfrą kontrolną i za krótki odpadają.
        when(reader.read(any(), anyString(), anyList())).thenReturn(new PluLabelReader.Reading(
                "Szynka", null, null, null, null, PluProductType.COLD_CUT, 1, new BigDecimal("0.5"), List.of(),
                List.of("2 405770 012341", "2405770012342", "12")));
        scan().andExpect(status().isOk())
                .andExpect(jsonPath("$.barcodeMatch").value(true))
                .andExpect(jsonPath("$.barcodes.length()").value(1))
                .andExpect(jsonPath("$.barcodes[0]").value("2405770012341"))
                .andExpect(jsonPath("$.article.id").value(ham))
                .andExpect(jsonPath("$.candidates.length()").value(1))
                .andExpect(jsonPath("$.confidence").value(1));

        // Kod producenta z multikodów prowadzi przez ITM8 do artykułu wagowego (aktywność w kartotece bez znaczenia).
        String pate = product("0000061665465", "2421880000000", "*PASZTET ZAPI Z  3XOK 1,2KG", false);
        String codeImport = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows)
                values (?::uuid, 'multikody.xlsx', 1) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, first_import_id, last_import_id)
                values (?::uuid, '0000061665465', '5901234123457', false, ?::uuid, ?::uuid)""",
                storeId, codeImport, codeImport);
        when(reader.read(any(), anyString(), anyList())).thenReturn(new PluLabelReader.Reading(
                "Pasztet", null, null, null, null, PluProductType.COLD_CUT, 0, new BigDecimal("0.2"), List.of(),
                List.of("5901234123457")));
        scan().andExpect(status().isOk())
                .andExpect(jsonPath("$.barcodeMatch").value(true))
                .andExpect(jsonPath("$.article.id").value(pate));

        // Wyszukiwarka: pełny kod z etykiety, kod producenta, początek EAN-u, nazwa (także nieaktywnego).
        mvc.perform(get(url("/articles")).param("query", "pasztet zapi").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(pate));
        mvc.perform(get(url("/articles")).param("query", "2421880045673").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(pate));
        mvc.perform(get(url("/articles")).param("query", "5901234123457").cookie(owner))
                .andExpect(jsonPath("$[0].id").value(pate));
        mvc.perform(get(url("/articles")).param("query", "242188").cookie(owner))
                .andExpect(jsonPath("$[0].id").value(pate));
        mvc.perform(get(url("/articles")).param("query", "s").cookie(owner))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(pate));
    }

    private ResultActions scan() throws Exception {
        return mvc.perform(multipart(url("/scan"))
                .file(new MockMultipartFile("file", "etykieta.jpg", "image/jpeg", PHOTO))
                .cookie(owner).with(csrf()));
    }

    private ResultActions confirm(String id, String productId, String type) throws Exception {
        return mvc.perform(put(url("/" + id)).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"productId":"%s","composition":"śledź, majonez\\nz jajami","producer":"","storage":null,
                         "productType":"%s"}""".formatted(productId, type)));
    }

    private String url() {
        return "/api/stores/" + storeId + "/plu-cards";
    }

    @Test
    void producerBrandGoesFirstInProposalsAndSearch() throws Exception {
        // Po nazwie Sokołów jest pierwszy (1 = KIELBASA A, 2 = KIELBASA B), etykieta jest Pekpolu.
        String sokolow = product("0000099045870", "2405800000000", "KIELBASA A", true);
        String pekpol = product("0000099045871", "2405810000000", "KIELBASA B", true);
        jdbc.update("update products set brand = 'SOKOLOW' where id = ?::uuid", sokolow);
        jdbc.update("update products set brand = 'PEKPOL' where id = ?::uuid", pekpol);
        when(reader.read(any(), anyString(), anyList())).thenReturn(new PluLabelReader.Reading(
                "Kiełbasa", null, null, "Pekpol Ostrołęka S.A., ul. Kołobrzeska 1", null, PluProductType.COLD_CUT, 1,
                new BigDecimal("0.6"), List.of(2), List.of()));
        scan().andExpect(status().isOk())
                .andExpect(jsonPath("$.candidates[0].id").value(pekpol))
                .andExpect(jsonPath("$.candidates[1].id").value(sokolow));

        mvc.perform(get(url("/articles")).param("query", "kielbasa").cookie(owner))
                .andExpect(jsonPath("$[0].id").value(sokolow));
        mvc.perform(get(url("/articles")).param("query", "kielbasa").param("producer", "PEKPOL Ostrołęka")
                        .cookie(owner))
                .andExpect(jsonPath("$[0].id").value(pekpol))
                .andExpect(jsonPath("$[1].id").value(sokolow));
    }

    private String url(String path) {
        return url() + path;
    }

    private String product(String productImport, String itm8, String ean, String name) {
        return product(productImport, itm8, ean, name, true);
    }

    private String product(String itm8, String ean, String name, boolean active) {
        String productImport = jdbc.queryForObject(
                "select id::text from product_imports where store_id = ?::uuid", String.class, storeId);
        return product(productImport, itm8, ean, name, active);
    }

    private String product(String productImport, String itm8, String ean, String name, boolean active) {
        return jdbc.queryForObject("""
                insert into products (store_id, itm8, ean, name, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, ?::uuid, ?::uuid) returning id::text""",
                String.class, storeId, itm8, ean, name, active, productImport, productImport);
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
                + "\"busy\":false,\"playerVersion\":\"1.01\"}").andExpect(status().isOk());
    }

    private ResultActions agentPost(String key, String path, String body) throws Exception {
        var request = post("/api/store-agent" + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + key);
        if (!body.isEmpty()) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }
}
