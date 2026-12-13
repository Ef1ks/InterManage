package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import jakarta.servlet.http.Cookie;

/** Wspólny Excel i wydruk tabeli raportu z danymi z ekranu. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ReportTableIntegrationTests {

    private static final String TABLE = """
            {"title":"Ujemne stany","notes":["Bez dostawy od 14 dni"],
             "columns":[{"header":"EAN","kind":"TEXT","width":15},{"header":"Stan","kind":"NUMBER","width":8},
                        {"header":"Wartość","kind":"MONEY","width":10},{"header":"Marża","kind":"PERCENT","width":8}],
             "rows":[["0590000000017","-12.5","-1234.5","23.89"],["5900000000024",null,"0","-1"]]}""";

    @Autowired
    MockMvc mvc;

    private Cookie owner;
    private String store;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        store = createStore();
    }

    @Test
    void excelKeepsTextAndWritesNumbers() throws Exception {
        byte[] file = mvc.perform(post("/api/stores/" + store + "/reports/table/xlsx").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(TABLE))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("ujemne-stany-")))
                .andReturn().getResponse().getContentAsByteArray();
        String sheet = entry(file, "xl/worksheets/sheet1.xml");
        assertThat(sheet).contains("Ujemne stany", "0590000000017", "Bez dostawy od 14 dni");
        assertThat(sheet).contains("<v>-12.5</v>", "<v>-1234.5</v>", "<v>23.89</v>");
    }

    @Test
    void pdfShowsTitleAndFormattedNumbers() throws Exception {
        byte[] file = mvc.perform(post("/api/stores/" + store + "/reports/table/pdf").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(TABLE))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        String text = new PdfTextExtractor(new PdfReader(file)).getTextFromPage(1);
        assertThat(text).contains("Ujemne stany", "0590000000017", "-12,5", "23,89%");
    }

    @Test
    void rejectsRowsWithWrongCellCount() throws Exception {
        mvc.perform(post("/api/stores/" + store + "/reports/table/xlsx").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"X","columns":[{"header":"A","kind":"TEXT","width":10}],
                                 "rows":[["a","b"]]}"""))
                .andExpect(status().isBadRequest());
    }

    private static String entry(byte[] zip, String name) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                if (entry.getName().equals(name)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("Brak " + name);
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
