package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Raporty z portalu przez agenta sklepu: logowanie w ustawieniach (hasło nie wraca do przeglądarki), „Sprawdź teraz”,
 * agent dostaje stronę, serwer wybiera z niej nowe pliki tego sklepu, plik się zapisuje raz i wczytuje do incydentów
 * ze wszystkimi kolumnami.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        // Hasło portalu (i sekret TOTP) jest szyfrowane; w CI nie ma APP_SECRET_KEY (lokalnie bywa w backend/.env).
        "app.secret-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PortalIntegrationTests {

    private static final String INCIDENTS_PAGE = "https://www.grupamuszkieterow.pl/PL-H5656/wykaz-incydentow-test.html";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void agentDownloadsNewIncidentFilesOfItsStoreOnce() throws Exception {
        Cookie owner = login();
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String storeId = createStore(owner, number);
        String key = addAgent(owner, storeId);
        hello(key, "1.20.0");

        // Bez logowania do portalu nie ma czego sprawdzać.
        mvc.perform(post("/api/stores/" + storeId + "/portal/check/INCIDENTS").cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/stores/" + storeId + "/portal").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"pdv_" + number + "\",\"password\":\"tajne-haslo\",\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.login").value("pdv_" + number))
                .andExpect(jsonPath("$.agentReady").value(true))
                .andExpect(jsonPath("$.password").doesNotExist());
        String stored = jdbc.queryForObject("select password from portal_accounts where store_id = ?::uuid",
                String.class, storeId);
        assertThat(stored).isNotEqualTo("tajne-haslo");

        mvc.perform(post("/api/stores/" + storeId + "/portal/check/INCIDENTS").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[0].status").value("WAITING"));
        mvc.perform(post("/api/stores/" + storeId + "/portal/check/INCIDENTS").cookie(owner).with(csrf()))
                .andExpect(status().isConflict());

        String next = mvc.perform(post("/api/store-agent/portal/next").header(HttpHeaders.AUTHORIZATION, bearer(key)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.task.kind").value("INCIDENTS"))
                .andExpect(jsonPath("$.task.login").value("pdv_" + number))
                .andExpect(jsonPath("$.task.password").value("tajne-haslo"))
                .andExpect(jsonPath("$.task.steps[0].type").value("PAGE"))
                .andExpect(jsonPath("$.task.steps[0].url").value(INCIDENTS_PAGE))
                .andReturn().getResponse().getContentAsString();
        String taskId = JsonPath.read(next, "$.task.id");

        String mine = "data/raporty/wykazincydentow/" + number + "_261209_261209_W_NS_INCYDENTY.xlsx";
        String pdf = "data/raporty/wykazincydentow/" + number + "_261209_261209_W_NS_INCYDENTY.pdf";
        String other = "data/raporty/wykazincydentow/1_261209_261209_W_NS_INCYDENTY.xlsx";
        String html = "<html><body><div class=\"sca-wyloguj\">Wyloguj</div>" + link(mine, "NS CYDENTY.xlsx")
                + link(mine, "Pobierz") + link(pdf, "NS CYDENTY.pdf") + link(other, "obcy") + "</body></html>";
        String steps = page(key, taskId, INCIDENTS_PAGE, html).andExpect(status().isOk())
                .andExpect(jsonPath("$.steps.length()").value(1))
                .andExpect(jsonPath("$.steps[0].type").value("FILE"))
                .andExpect(jsonPath("$.steps[0].key").value(mine))
                .andReturn().getResponse().getContentAsString();
        String fileUrl = JsonPath.read(steps, "$.steps[0].url");
        assertThat(fileUrl).startsWith("https://www.grupamuszkieterow.pl/?launch_macro=download-file&idpage=5656&file=");

        // Plik, o który serwer nie prosił, nie przejdzie.
        file(key, taskId, other, incidents(number)).andExpect(status().isConflict());
        file(key, taskId, mine, incidents(number)).andExpect(status().isNoContent());
        mvc.perform(post("/api/store-agent/portal/tasks/" + taskId + "/finish")
                        .header(HttpHeaders.AUTHORIZATION, bearer(key)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ok\":true}"))
                .andExpect(status().isNoContent());

        Map<String, Object> incident = waitForIncident(storeId);
        assertThat(incident).containsEntry("itm8", "0000000000101").containsEntry("base_code", "095")
                .containsEntry("equivalent_itm8", "0000000000202").containsEntry("should_order", true);
        assertThat(incident.get("packaging").toString()).isEqualTo("20.000");

        mvc.perform(get("/api/stores/" + storeId + "/portal").cookie(owner))
                .andExpect(jsonPath("$.tasks[0].status").value("DONE"))
                .andExpect(jsonPath("$.tasks[0].filesNew").value(1))
                .andExpect(jsonPath("$.tasks[0].message").value("Nowe pliki: 1"));

        // Następne sprawdzenie nie prosi drugi raz o ten sam plik.
        mvc.perform(post("/api/stores/" + storeId + "/portal/check/INCIDENTS").cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        String again = mvc.perform(post("/api/store-agent/portal/next").header(HttpHeaders.AUTHORIZATION, bearer(key)))
                .andReturn().getResponse().getContentAsString();
        page(key, JsonPath.read(again, "$.task.id"), INCIDENTS_PAGE, html)
                .andExpect(jsonPath("$.steps.length()").value(0));
        // Strona logowania zamiast raportów to błąd, nie „brak plików”.
        page(key, JsonPath.read(again, "$.task.id"), INCIDENTS_PAGE,
                "<form><input name=\"f_usr_login_nick\"></form>").andExpect(status().isConflict());
    }

    private Map<String, Object> waitForIncident(String storeId) throws InterruptedException {
        Instant until = Instant.now().plus(Duration.ofSeconds(20));
        while (Instant.now().isBefore(until)) {
            List<Map<String, Object>> rows = jdbc.queryForList("select itm8, base_code, packaging, equivalent_itm8, "
                    + "should_order from order_incidents where store_id = ?::uuid", storeId);
            if (!rows.isEmpty()) {
                return rows.getFirst();
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Incydenty z portalu nie wczytały się");
    }

    private static String link(String path, String text) {
        String encoded = Base64.getEncoder().encodeToString(path.getBytes(StandardCharsets.UTF_8));
        return "<a href=\"?launch_macro=download-file&amp;idpage=5656&amp;file=" + encoded + "\" class=\"submit2\">"
                + "<strong>" + text + "</strong></a>";
    }

    private org.springframework.test.web.servlet.ResultActions page(String key, String taskId, String url,
            String html) throws Exception {
        return mvc.perform(multipart("/api/store-agent/portal/tasks/" + taskId + "/page")
                .file(new MockMultipartFile("page", "page.html", "text/html", html.getBytes(StandardCharsets.UTF_8)))
                .param("url", url).header(HttpHeaders.AUTHORIZATION, bearer(key)));
    }

    private org.springframework.test.web.servlet.ResultActions file(String key, String taskId, String fileKey,
            byte[] content) throws Exception {
        return mvc.perform(multipart("/api/store-agent/portal/tasks/" + taskId + "/file")
                .file(new MockMultipartFile("file", "plik.xlsx", "application/octet-stream", content))
                .param("key", fileKey).header(HttpHeaders.AUTHORIZATION, bearer(key)));
    }

    private static String bearer(String key) {
        return "Bearer " + key;
    }

    private void hello(String key, String version) throws Exception {
        mvc.perform(post("/api/store-agent/hello").header(HttpHeaders.AUTHORIZATION, bearer(key))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"" + version + "\",\"machineName\":\"BIURO\",\"user\":\"sklep\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leader").value(true));
    }

    private String addAgent(Cookie owner, String storeId) throws Exception {
        String body = mvc.perform(post("/api/stores/" + storeId + "/agents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Biuro\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> keys = JsonPath.read(body, "$.agents[?(@.key)].key");
        return keys.getFirst();
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String createStore(Cookie cookie, String number) throws Exception {
        String body = mvc.perform(post("/api/settings/stores").cookie(cookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep portalu\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    /** Plik incydentów w układzie z portalu (wszystkie 15 kolumn). */
    private static byte[] incidents(String storeNumber) throws IOException {
        return workbook(List.of(
                new String[] {"Baza", "Sklep", "Nazwa Sklepu", "Przyczyna", "Komentarz", "ITM8", "Marka", "Nazwa",
                        "EAN", "Pakow", "Zamówiono", "Dostarczono", "ITM8 Odpowiednika", "Kod Incydentu",
                        "Czy Zamawiać"},
                new String[] {"095", storeNumber, "IM TEST", "Chwilowy brak w magazynie centralnym",
                        "prosimy o ponowienie zamówienia", "00000101", "MARKA", "ARTYKUŁ", "5900000000101", "20",
                        "1", "0", "00000202", "007", "TAK"}));
    }

    private static byte[] workbook(List<String[]> rows) throws IOException {
        List<String> shared = new ArrayList<>();
        StringBuilder sheet = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            String[] cells = rows.get(r);
            for (int c = 0; c < cells.length; c++) {
                sheet.append("<c r=\"").append((char) ('A' + c)).append(r + 1).append("\" t=\"s\"><v>")
                        .append(shared.size()).append("</v></c>");
                shared.add(cells[c]);
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");
        StringBuilder strings = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        shared.forEach(s -> strings.append("<si><t xml:space=\"preserve\">").append(s).append("</t></si>"));
        strings.append("</sst>");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            entry(zip, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Niedostarczone\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(zip, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" Target=\"sharedStrings.xml\"/>"
                    + "</Relationships>");
            entry(zip, "xl/worksheets/sheet1.xml", sheet.toString());
            entry(zip, "xl/sharedStrings.xml", strings.toString());
        }
        return bytes.toByteArray();
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
