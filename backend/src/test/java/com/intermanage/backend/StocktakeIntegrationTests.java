package com.intermanage.backend;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.stocktake.component.AnomalyModel;
import com.jayway.jsonpath.JsonPath;
import com.lowagie.text.Document;
import com.lowagie.text.PageSize;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfWriter;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class StocktakeIntegrationTests {

    private static final String WHOLE_STORE = "ITM8 : 0000000000000  - 9999999999999";
    private static final String DEPARTMENT = "NOMENKLATURA : 01 - 01";
    private static final float[] X = {33, 101.5f, 159, 338.6f, 380, 418, 460, 500, 541};

    @Autowired
    MockMvc mvc;

    @Autowired
    PdfFonts fonts;

    @MockitoBean
    AnomalyModel model;

    private Cookie owner;
    private String storeId;
    private String storeNumber;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        storeNumber = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber + "\",\"name\":\"Sklep inwentury\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        storeId = JsonPath.read(json, "$.id");
    }

    private String path() {
        return "/api/stores/" + storeId + "/stocktakes";
    }

    @Test
    void findsPairsAndMergesDepartmentsAndResolvesAfterWholeStoreReport() throws Exception {
        String id = upload("porownanie.pdf", report(WHOLE_STORE, "30/06/2026 - 06:58:24", "-24,00",
                row("0000000000011", "5900000000011", "PIWO KOZEL 0.5L PUSZKA - KOZEL", null, "42,000", "10,000", "32,000", "160,000", null),
                row("0000000000012", "5900000000012", "PIWO KOZEL 0.5L PUSZKA CIEMNE - KOZEL", null, "10,000", "42,000", "-32,000", "-160,000", "Stan"),
                row("0000000000013", "5900000000013", "BATON Z ORZECHAMI 40G - INNA", "BS", "0,000", "20,000", "-20,000", "-40,000", null),
                row("0000000000014", "5900000000014", "WODA GAZOWANA 1L - NALECZ", null, "5,000", "-3,000", "8,000", "16,000", "1sza inwent")));

        mvc.perform(get(path()).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("INWENT POLROCZ 2026"))
                .andExpect(jsonPath("$[0].lineCount").value(4));

        mvc.perform(get(path() + "/" + id).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.lineCount").value(4))
                .andExpect(jsonPath("$.pairs", hasSize(1)))
                .andExpect(jsonPath("$.pairs[0].plusItm8").value("0000000000011"))
                .andExpect(jsonPath("$.pairs[0].minusItm8").value("0000000000012"))
                .andExpect(jsonPath("$.pairs[0].strength").value("SWAP_STRONG"))
                .andExpect(jsonPath("$.lines[?(@.itm8 == '0000000000013')].reasons[0]").value(hasItem("NOT_COUNTED")))
                .andExpect(jsonPath("$.lines[?(@.itm8 == '0000000000013')].blockType").value(hasItem("BS")))
                .andExpect(jsonPath("$.lines[?(@.itm8 == '0000000000014')].bucket").value(hasItem("SYSTEM_STOCK")));

        // Wydruk działu poprawia jeden artykuł, ale o reszcie nic nie mówi.
        upload("dzial.pdf", report(DEPARTMENT, "30/06/2026 - 10:00:00", "-140,00",
                row("0000000000013", "5900000000013", "BATON Z ORZECHAMI 40G - INNA", null, "18,000", "20,000", "-2,000", "-140,000", null)));
        mvc.perform(get(path() + "/" + id).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(4))
                .andExpect(jsonPath("$.resolvedCount").value(0))
                .andExpect(jsonPath("$.lines[?(@.itm8 == '0000000000013')].value").value(hasItem(-140.0)))
                .andExpect(jsonPath("$.lines[?(@.itm8 == '0000000000013')].firstValue").value(hasItem(-40.0)));

        // Starszy wydruk wgrany później niczego nie cofa.
        upload("stary.pdf", report(DEPARTMENT, "30/06/2026 - 08:00:00", "-38,00",
                row("0000000000013", "5900000000013", "BATON Z ORZECHAMI 40G - INNA", null, "1,000", "20,000", "-19,000", "-38,000", null)));
        mvc.perform(get(path() + "/" + id).cookie(owner))
                .andExpect(jsonPath("$.lines[?(@.itm8 == '0000000000013')].value").value(hasItem(-140.0)));

        // Raport całego sklepu pokazuje tylko rozbieżności: artykułów, których w nim nie ma, różnica już nie dotyczy.
        upload("nowy.pdf", report(WHOLE_STORE, "01/07/2026 - 09:00:00", "16,00",
                row("0000000000014", "5900000000014", "WODA GAZOWANA 1L - NALECZ", null, "5,000", "-3,000", "8,000", "16,000", null)));
        mvc.perform(get(path() + "/" + id).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(1))
                .andExpect(jsonPath("$.resolvedCount").value(3))
                .andExpect(jsonPath("$.pairs", hasSize(0)))
                .andExpect(jsonPath("$.imports", hasSize(4)));
    }

    @Test
    void rejectsReportWithWrongTotalsOrFromAnotherStore() throws Exception {
        send("zly.pdf", report(WHOLE_STORE, "30/06/2026 - 06:58:24", "99,00",
                row("0000000000021", "5900000000021", "SOK 1L - TYMBARK", null, "1,000", "2,000", "-1,000", "-3,000", null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("nie zgadza się")));

        storeNumber = "99999";
        send("obcy.pdf", report(WHOLE_STORE, "30/06/2026 - 06:58:24", "-3,00",
                row("0000000000021", "5900000000021", "SOK 1L - TYMBARK", null, "1,000", "2,000", "-1,000", "-3,000", null)))
                .andExpect(status().isConflict());
    }

    @Test
    void deletedStocktakeCanBeRestored() throws Exception {
        String id = upload("porownanie.pdf", report(WHOLE_STORE, "30/06/2026 - 06:58:24", "-3,00",
                row("0000000000021", "5900000000021", "SOK 1L - TYMBARK", null, "1,000", "2,000", "-1,000", "-3,000", null)));
        mvc.perform(delete(path() + "/" + id).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(path()).cookie(owner)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get(path() + "/" + id).cookie(owner)).andExpect(status().isNotFound());
        mvc.perform(post(path() + "/" + id + "/restore").cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(path()).cookie(owner)).andExpect(jsonPath("$[*].id", containsInAnyOrder(id)));
    }

    /** Wydruk działu: raport powstaje sam, gdy wiadomo, kiedy była poprzednia inwentaryzacja, i tylko raz z tych danych. */
    @Test
    void departmentPrintGetsAnomalyReport() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.describe(anyString())).thenReturn(new AnomalyModel.Answer(
                List.of(new AnomalyModel.Finding("Testowa", true, List.of("J1", "J99"), "POMINIETY_PRZY_LICZENIU",
                        "Brak J1 przy czterech artykułach.", "Cofnij protokół i popraw stan.")),
                List.of(), "Zacznij od marki TESTOWA. Wycofaj dokument z systemu."));
        String[][] rows = new String[4][];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = row("000000000003" + i, "590000000003" + i, "ARTYKUL " + (char) ('A' + i) + " - TESTOWA", null,
                    "0,000", "50,000", "-50,000", "-" + (150 + i) + ",000", null);
        }
        String id = upload("dzial.pdf", report(WHOLE_STORE, "22/06/2026 - 10:00:00", "-606,00", "01", rows));
        String anomalies = "/api/stores/" + storeId + "/stocktake-anomalies/" + id;
        mvc.perform(get(anomalies).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.previousDate").isEmpty())
                .andExpect(jsonPath("$.scopes", hasSize(1)))
                .andExpect(jsonPath("$.scopes[0].regions").value("01"))
                .andExpect(jsonPath("$.scopes[0].articleCount").value(4))
                .andExpect(jsonPath("$.scopes[0].report").isEmpty());
        send("{\"regions\":\"01\"}", post(anomalies + "/reports")).andExpect(status().isConflict());
        send("{\"previousDate\":\"2026-06-22\"}", put(anomalies + "/previous-date"))
                .andExpect(status().isBadRequest());
        send("{\"previousDate\":\"2026-01-12\"}", put(anomalies + "/previous-date"))
                .andExpect(status().isNoContent());

        String report = anomalies + "/reports/" + finished(anomalies);
        mvc.perform(get(report).cookie(owner))
                .andExpect(jsonPath("$.content.summary").value("Zacznij od marki TESTOWA."))
                .andExpect(jsonPath("$.content.value").value(-606))
                .andExpect(jsonPath("$.content.shortBrands", hasSize(1)))
                .andExpect(jsonPath("$.content.shortBrands[0].name").value("TESTOWA"))
                .andExpect(jsonPath("$.content.shortBrands[0].type").value("NOT_COUNTED"))
                .andExpect(jsonPath("$.content.shortBrands[0].what").value("Brak przy czterech artykułach."))
                .andExpect(jsonPath("$.content.shortBrands[0].check").value(containsString("Policz ponownie")))
                .andExpect(jsonPath("$.content.shortBrands[0].lines[0].itm8").value("0000000000033"))
                .andExpect(jsonPath("$.content.shortBrands[0].lines[0].ean").value("5900000000033"));

        // Ten sam wydruk drugi raz i kliknięcie bez zmian: nic nowego do policzenia.
        upload("dzial.pdf", report(WHOLE_STORE, "22/06/2026 - 10:00:00", "-606,00", "01", rows));
        send("{\"regions\":\"01\"}", post(anomalies + "/reports")).andExpect(status().isNoContent());
        verify(model, times(1)).describe(anyString());

        send("{\"key\":\"B:-:TESTOWA\",\"checked\":true}", post(anomalies + "/checks"))
                .andExpect(status().isNoContent());
        mvc.perform(get(report).cookie(owner)).andExpect(jsonPath("$.checks[0].key").value("B:-:TESTOWA"))
                .andExpect(jsonPath("$.checks[0].checkedBy").isNotEmpty());
        mvc.perform(get(report + "/pdf").cookie(owner)).andExpect(status().isOk());
        send("{\"key\":\"B:-:TESTOWA\",\"checked\":false}", post(anomalies + "/checks"))
                .andExpect(status().isNoContent());
        mvc.perform(get(report).cookie(owner)).andExpect(jsonPath("$.checks", hasSize(0)));

        // Wydruk innego działu z tą samą ramką „ITM8 0-9” nie kasuje różnic pierwszego.
        rows[0] = row("0000000000041", "5900000000041", "KIELBASA - INNA", null, "1,000", "2,000", "-1,000", "-20,000", null);
        upload("wedliny.pdf", report(WHOLE_STORE, "22/06/2026 - 12:00:00", "-20,00", "20", rows[0]));
        mvc.perform(get(path() + "/" + id).cookie(owner)).andExpect(jsonPath("$.lineCount").value(5))
                .andExpect(jsonPath("$.resolvedCount").value(0));
        mvc.perform(get(anomalies).cookie(owner)).andExpect(jsonPath("$.scopes", hasSize(2)))
                .andExpect(jsonPath("$.scopes[0].report.outdated").value(false));
    }

    @Test
    void anomalyReportFailureCanBeRepeated() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.describe(anyString())).thenThrow(new GeminiJsonClient.Unavailable("Model jest przeciążony"));
        String id = upload("dzial.pdf", report(WHOLE_STORE, "22/06/2026 - 10:00:00", "-3,00", "01",
                row("0000000000021", "5900000000021", "SOK 1L - TYMBARK", null, "1,000", "2,000", "-1,000", "-3,000", null)));
        String anomalies = "/api/stores/" + storeId + "/stocktake-anomalies/" + id;
        send("{\"previousDate\":\"2026-01-12\"}", put(anomalies + "/previous-date"))
                .andExpect(status().isNoContent());
        finished(anomalies);
        mvc.perform(get(anomalies).cookie(owner)).andExpect(jsonPath("$.scopes[0].report.status").value("FAILED"))
                .andExpect(jsonPath("$.scopes[0].report.error").value(containsString("przeciążony")));
        doReturn(new AnomalyModel.Answer(List.of(), List.of(), "")).when(model).describe(anyString());
        send("{\"regions\":\"01\"}", post(anomalies + "/reports")).andExpect(status().isNoContent());
        finished(anomalies);
        mvc.perform(get(anomalies).cookie(owner)).andExpect(jsonPath("$.scopes[0].report.status").value("DONE"));
    }

    /** Czeka, aż raport pierwszego działu przestanie się liczyć, i podaje jego id. */
    private String finished(String anomalies) throws Exception {
        for (int i = 0; i < 100; i++) {
            String json = mvc.perform(get(anomalies).cookie(owner)).andReturn().getResponse().getContentAsString();
            if (!"RUNNING".equals(JsonPath.read(json, "$.scopes[0].report.status"))) {
                return JsonPath.read(json, "$.scopes[0].report.id");
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Raport nie powstał");
    }

    private ResultActions send(String json, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String upload(String name, byte[] content) throws Exception {
        String json = send(name, content).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.stocktakeId");
    }

    private ResultActions send(String name, byte[] content) throws Exception {
        return mvc.perform(multipart(path())
                .file(new MockMultipartFile("file", name, "application/pdf", content))
                .cookie(owner).with(csrf()));
    }

    private static String[] row(String... cells) {
        return cells;
    }

    /** PDF w układzie raportu: każda komórka to osobny napis, na końcu stopka z liczbą linii i wyceny z sumą. */
    private byte[] report(String selection, String generated, String sum, String[]... rows) throws Exception {
        return report(selection, generated, sum, null, rows);
    }

    /** {@code region}: rejon w tabeli wyceny na końcu wydruku, jak w wydruku działu. */
    private byte[] report(String selection, String generated, String sum, String region, String[]... rows)
            throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4);
        PdfWriter writer = PdfWriter.getInstance(document, bytes);
        document.open();
        BaseFont font = fonts.regular();
        PdfContentByte canvas = writer.getDirectContent();
        text(canvas, font, 20, 817, "mar. " + generated + " Strona: 1 / 2");
        text(canvas, font, 22, 802, "TRYTOMA  Sp. z o.o. : " + storeNumber);
        text(canvas, font, 22, 791, "PORÓWNANIE STANÓW RZECZYWISTYCH I TEORETYCZNYCH WG.ART.");
        text(canvas, font, 22, 780, "INWENT POLROCZ 2026  Numer : 100  22/06/2026 - Z art. wyzerowanymi");
        text(canvas, font, 195, 752, "Ramka wyboru - WG ITM8 (posort. wg. Nomen/Ranga/ITM8 prio)");
        text(canvas, font, 230, 745, selection);
        text(canvas, font, 357, 727, "St.Rzecz.Il.(JS)");
        text(canvas, font, 481, 727, "Niezg.Wart.Zak.");
        text(canvas, font, 46, 723, "ITM8");
        float y = 710;
        for (String[] row : rows) {
            for (int column = 0; column < row.length; column++) {
                if (row[column] != null) {
                    text(canvas, font, X[column], y, row[column]);
                }
            }
            y -= 10;
        }
        text(canvas, font, 22, y - 10, rows.length + " linie");
        document.newPage();
        canvas = writer.getDirectContent();
        text(canvas, font, 20, 817, "mar. " + generated + " Strona: 2 / 2");
        text(canvas, font, 22, 752, "Wycena w cenach zakupu");
        text(canvas, font, 304, 752, "Wycena w cenach sprzedaży");
        if (region != null) {
            text(canvas, font, 22, 700, region);
            text(canvas, font, 40, 700, region + "_DZIAL");
        }
        text(canvas, font, 22, 690, "SUMA");
        text(canvas, font, 129, 691, sum);
        text(canvas, font, 195, 691, "0,00");
        document.close();
        return bytes.toByteArray();
    }

    private static void text(PdfContentByte canvas, BaseFont font, float x, float y, String value) {
        canvas.beginText();
        canvas.setFontAndSize(font, 7);
        canvas.setTextMatrix(x, y);
        canvas.showText(value);
        canvas.endText();
    }
}
