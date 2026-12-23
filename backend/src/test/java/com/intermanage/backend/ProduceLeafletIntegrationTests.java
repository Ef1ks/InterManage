package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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
import com.intermanage.backend.produceorder.component.ProduceLeafletModel;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Zapowiedzi gazetki warzyw: osobne konto SOWA, lista IMC i PDF przez agenta, odczyt modelem (podstawiony) i łączenie
 * po nazwie; błąd modelu powtarza się przy następnym sprawdzeniu bez pobierania PDF-a.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.secret-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ProduceLeafletIntegrationTests {

    private static final String LIST = "https://www.grupamuszkieterow.pl/PL-H3408/imc.html";
    private static final String LIST_PAGE = "https://www.grupamuszkieterow.pl/go.live.php/PL-H3408/imc/-/";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ProduceLeafletModel model;

    @Test
    void agentBringsFormsAndArticlesAreLinkedByName() throws Exception {
        Cookie owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String store = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep SOWA\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String agents = mvc.perform(post("/api/stores/" + store + "/agents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Biuro\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String key = JsonPath.<List<String>>read(agents, "$.agents[?(@.key)].key").getFirst();
        mvc.perform(post("/api/store-agent/hello").header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":\"1.21.0\",\"machineName\":\"BIURO\",\"user\":\"sklep\"}"))
                .andExpect(status().isOk());
        String portal = "/api/stores/" + store + "/portal";

        save(owner, portal, "{\"login\":\"pdv\",\"password\":\"portal\",\"enabled\":true}").andExpect(status().isOk());
        mvc.perform(post(portal + "/check/PRODUCE_LEAFLETS").cookie(owner).with(csrf())).andExpect(status().isConflict());
        save(owner, portal, "{\"login\":\"pdv\",\"enabled\":true,\"sowaLogin\":\"570\"}")
                .andExpect(status().isBadRequest());
        save(owner, portal, "{\"login\":\"pdv\",\"enabled\":true,\"sowaLogin\":\"570\",\"sowaPassword\":\"tajne-sowa\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sowaLogin").value("570")).andExpect(jsonPath("$.sowaAgentReady").value(true))
                .andExpect(jsonPath("$.sowaPassword").doesNotExist());
        // Zapis bez pól SOWA (np. otwarta stara strona) zostawia konto.
        save(owner, portal, "{\"login\":\"pdv\",\"enabled\":true}").andExpect(jsonPath("$.sowaLogin").value("570"));
        assertThat(jdbc.queryForObject("select sowa_password from portal_accounts where store_id = ?::uuid", String.class,
                store)).isNotEqualTo("tajne-sowa");

        jdbc.update("""
                insert into produce_kinds (id, name, name_key, category, core, created_at)
                values (gen_random_uuid(), 'Pomarańcza', 'pomarancza', 'FRUIT', true, now())""");
        jdbc.update("""
                insert into produce_kind_names (name_key, sample_name, kind_id, created_at)
                select 'pomarancza kl1', 'POMARANCZA KL1', id, now() from produce_kinds where name_key = 'pomarancza'""");
        when(model.available()).thenReturn(true);
        when(model.read(anyString(), org.mockito.ArgumentMatchers.contains("0637820"), anyList())).thenThrow(new IllegalStateException("przeciążony"))
                .thenReturn(List.of(
                        new ProduceLeafletModel.Item("0637820", "POMARAŃCZA LUZ", "10.00", new BigDecimal("4.10"),
                                new BigDecimal("3.90"), new BigDecimal("4.99"), null, null,
                                "Cena bazowa zostanie skorygowana do 3,90 zł", "pomarańcza"),
                        new ProduceLeafletModel.Item("0637821", "KWIAT", "1", null, null, null, null, null, null,
                                "Nieznany")));
        when(model.match(anyList())).thenReturn(List.of(List.of("POMARANCZA KL1")));

        LocalDate from = LocalDate.now().plusDays(14);
        String html = "<select id=\"sa_status\"></select><table><tr><td>4035</td><td><strong>GAZETKA - POMARAŃCZA (OBOWIĄZUJE "
                + DAY.format(from) + " - " + DAY.format(from.plusDays(4)) + ")</strong></td><td><div>"
                + from.minusDays(1) + "</div></td><td>" + from.minusDays(10) + " 07:59:00</td><td><a href=\"https://www"
                + ".grupamuszkieterow.pl/go.live.php?launch_modul=sowa&amp;launch_modul_macro=imc-pdf&amp;id=4035\">"
                + "</a></td></tr></table>";

        String task = check(owner, portal, key);
        page(key, task, "<div class=\"sowa_login\"><input name=\"login\"></div>").andExpect(status().isConflict());
        String fileKey = JsonPath.read(page(key, task, html).andExpect(status().isOk())
                .andExpect(jsonPath("$.steps", hasSize(1))).andExpect(jsonPath("$.steps[0].type").value("FILE"))
                .andReturn().getResponse().getContentAsString(), "$.steps[0].key");
        file(key, task, fileKey, "<html>SOWA</html>".getBytes(StandardCharsets.UTF_8)).andExpect(status().isConflict());
        file(key, task, fileKey, pdf("49136 0637820 POMARACZA LUZ 10.00 4.10 zl 4.99 zl cena zostanie skorygowana do 3.90"))
                .andExpect(status().isNoContent());
        waitFor("select count(*) from portal_files where source_key = ? and import_error is not null", fileKey);
        finish(key, task);
        leaflets(owner, store).andExpect(jsonPath("$.forms[0].read").value(false))
                .andExpect(jsonPath("$.forms[0].lines", hasSize(0)));

        // Następne sprawdzenie: PDF już jest, więc agent nic nie pobiera, a odczyt idzie jeszcze raz.
        task = check(owner, portal, key);
        page(key, task, html).andExpect(status().isOk()).andExpect(jsonPath("$.steps", hasSize(0)));
        waitFor("select count(*) from portal_files where source_key = ? and import_error is null", fileKey);
        finish(key, task);
        leaflets(owner, store).andExpect(jsonPath("$.forms", hasSize(1)))
                .andExpect(jsonPath("$.forms[0].validFrom").value(from.toString()))
                .andExpect(jsonPath("$.forms[0].deliveries", contains(from.toString())))
                .andExpect(jsonPath("$.forms[0].lines[*].code", contains("0637820", "0637821")))
                .andExpect(jsonPath("$.forms[0].lines[0].kindName").value("Pomarańcza"))
                .andExpect(jsonPath("$.forms[0].lines[0].articles", contains("POMARANCZA KL1")))
                .andExpect(jsonPath("$.forms[0].lines[0].correctedBasePrice").value(3.90))
                .andExpect(jsonPath("$.forms[0].lines[0].note").value("Cena bazowa zostanie skorygowana do 3,90 zł"))
                .andExpect(jsonPath("$.forms[0].lines[1].kindId").isEmpty());

        // Formularz odczytany, zanim odczyt znał korekty: uzupełnia się z zapisanego PDF-a, bez zmiany rodzaju.
        jdbc.update("update produce_leaflet_lines set corrected_base_price = null, note = null");
        jdbc.update("update produce_leaflet_lines set kind_id = null where line_no = 1");
        jdbc.update("update produce_leaflet_forms set corrections_checked = false");
        task = check(owner, portal, key);
        page(key, task, html).andExpect(status().isOk()).andExpect(jsonPath("$.steps", hasSize(0)));
        waitFor("select count(*) from produce_leaflet_forms where source_key = ? and corrections_checked", fileKey);
        finish(key, task);
        leaflets(owner, store).andExpect(jsonPath("$.forms[0].lines", hasSize(2)))
                .andExpect(jsonPath("$.forms[0].lines[0].correctedBasePrice").value(3.90))
                .andExpect(jsonPath("$.forms[0].lines[0].note").value("Cena bazowa zostanie skorygowana do 3,90 zł"))
                .andExpect(jsonPath("$.forms[0].lines[0].kindId").isEmpty());

        // Odczytany formularz nie idzie do modelu drugi raz, a zmiana dat w tytule daje nowy.
        task = check(owner, portal, key);
        page(key, task, html).andExpect(jsonPath("$.steps", hasSize(0)));
        page(key, task, html.replace(DAY.format(from.plusDays(4)), DAY.format(from.plusDays(6))))
                .andExpect(jsonPath("$.steps", hasSize(1)));
        leaflets(owner, store).andExpect(jsonPath("$.forms", hasSize(1)))
                .andExpect(jsonPath("$.forms[0].validTo").value(from.plusDays(6).toString()));

        // „Odśwież” w Zamówieniu warzyw: gdy pobieranie trwa, nic nie dokłada, a komputer sklepu musi być połączony.
        String refresh = "/api/stores/" + store + "/produce-orders/leaflets/refresh";
        mvc.perform(post(refresh).cookie(owner).with(csrf())).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from portal_tasks where status = 'WAITING'", Integer.class))
                .isZero();
        leaflets(owner, store).andExpect(jsonPath("$.check.running").value(true));

        // Dalsze strony: zamknięte zamówienie z trwającą promocją bierzemy, a na samych zakończonych kończymy.
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        String next = "<a href=\"https://www.grupamuszkieterow.pl/go.live.php/PL-H3408/imc/-/%d/\">następna »</a>";
        String running = html.replace("4035", "3990").replace(DAY.format(from) + " - " + DAY.format(from.plusDays(4)),
                DAY.format(today.minusDays(3)) + " - " + DAY.format(today));
        String ended = html.replace("4035", "3950").replace(DAY.format(from) + " - " + DAY.format(from.plusDays(4)),
                DAY.format(today.minusDays(9)) + " - " + DAY.format(today.minusDays(1)));
        page(key, task, LIST_PAGE + "1/", running + next.formatted(0) + next.formatted(2))
                .andExpect(jsonPath("$.steps", hasSize(2)))
                .andExpect(jsonPath("$.steps[?(@.type == 'PAGE')].url", contains(LIST_PAGE + "2/")));
        page(key, task, LIST_PAGE + "2/", ended + next.formatted(3)).andExpect(status().isOk())
                .andExpect(jsonPath("$.steps", hasSize(0)));
        leaflets(owner, store).andExpect(jsonPath("$.forms[*].number", contains(3990, 4035)));
        finish(key, task);
        leaflets(owner, store).andExpect(jsonPath("$.check.running").value(false));
        mvc.perform(post(refresh).cookie(owner).with(csrf())).andExpect(status().isConflict());
        verify(model, times(3)).read(anyString(), anyString(), anyList());
    }

    private ResultActions save(Cookie owner, String portal, String json) throws Exception {
        return mvc.perform(put(portal).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String check(Cookie owner, String portal, String key) throws Exception {
        mvc.perform(post(portal + "/check/PRODUCE_LEAFLETS").cookie(owner).with(csrf())).andExpect(status().isOk());
        return JsonPath.read(mvc.perform(post("/api/store-agent/portal/next")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + key))
                .andExpect(jsonPath("$.task.sowaLogin").value("570"))
                .andExpect(jsonPath("$.task.sowaPassword").value("tajne-sowa"))
                .andExpect(jsonPath("$.task.steps[0].url").value(LIST))
                .andReturn().getResponse().getContentAsString(), "$.task.id");
    }

    private ResultActions page(String key, String task, String html) throws Exception {
        return page(key, task, LIST, html);
    }

    private ResultActions page(String key, String task, String url, String html) throws Exception {
        return mvc.perform(multipart("/api/store-agent/portal/tasks/" + task + "/page")
                .file(new MockMultipartFile("page", "page.html", "text/html", html.getBytes(StandardCharsets.UTF_8)))
                .param("url", url).header(HttpHeaders.AUTHORIZATION, "Bearer " + key));
    }

    private ResultActions file(String key, String task, String fileKey, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/store-agent/portal/tasks/" + task + "/file")
                .file(new MockMultipartFile("file", "imc.pdf", "application/octet-stream", content))
                .param("key", fileKey).header(HttpHeaders.AUTHORIZATION, "Bearer " + key));
    }

    private void finish(String key, String task) throws Exception {
        mvc.perform(post("/api/store-agent/portal/tasks/" + task + "/finish")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true}")).andExpect(status().isNoContent());
    }

    private ResultActions leaflets(Cookie owner, String store) throws Exception {
        return mvc.perform(get("/api/stores/" + store + "/produce-orders/leaflets").cookie(owner))
                .andExpect(status().isOk());
    }

    private void waitFor(String sql, String key) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (jdbc.queryForObject(sql, Integer.class, key) > 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Plik z portalu nie doczekał się wczytania: " + sql);
    }

    private static byte[] pdf(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                stream.newLineAtOffset(40, 700);
                stream.showText(text);
                stream.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
