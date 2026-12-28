package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.service.TodaySalesMacroService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.staff.component.ScheduleCalendar;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.sales.component.SalesReportParser;
import com.intermanage.backend.sales.dto.SalesReportBatch;
import com.intermanage.backend.sales.dto.SalesReportHeader;
import com.intermanage.backend.sales.entity.Sale;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.jayway.jsonpath.JsonPath;

import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;

/** Sprzedaż trwającego dnia: osobny zapis bez historii importów, raport po nomenklaturze, panel i makro co godzinę. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.agent.sales-today.enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class TodaySalesIntegrationTests {

    private static final String[] HEADER = {"ITM8 Prio", "EAN Prio", "Nazwa", "Marka", "Data", "Ilość",
            "Wartosc FIFO", "Wartość ceny sprzedaży", "Wartość VAT", "Wart.Marza FIFO", "% Marża"};
    private static final String EAN = "5900983014894";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final LocalDate TODAY = LocalDate.now(StoreTime.ZONE);
    private static final String DAY = DATE.format(TODAY);
    private static final String WEEK_AGO = DATE.format(TODAY.minusWeeks(1));
    private static final String MEAT = "0000000000001";
    private static final String BREAD = "0000000000002";
    private static final String DEPOSIT = "0000000000003";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TodaySalesMacroService macros;

    @Test
    void todayIsReplacedByNewerReadingAndComparedByShare() throws Exception {
        Cookie owner = login();
        String number = storeNumber();
        String store = createStore(owner, number);
        product(store, MEAT, "SCHAB", "120101");
        product(store, BREAD, "CHLEB", "350201");
        product(store, DEPOSIT, "BUTELKA", "900101");
        upload(owner, store, report(number, DAY + "   Godzina: 06:20:00", WEEK_AGO, WEEK_AGO,
                row(MEAT, WEEK_AGO, "10", "50", "100", "5", "45", "45"),
                row(BREAD, WEEK_AGO, "30", "150", "300", "15", "135", "45"))).andExpect(status().isCreated());

        // Dwa EAN-y jednego artykułu to jedna pozycja; opakowania zwrotne się nie liczą.
        upload(owner, store, report(number, DAY + "   Godzina: 10:03:00", DAY, DAY,
                row(MEAT, DAY, "1", "10", "20", "1", "9", "45"),
                row(MEAT, "5900983014900", DAY, "1", "10", "20", "1", "9", "45"),
                row(BREAD, DAY, "4", "30", "60", "3", "27", "45"),
                row(DEPOSIT, DAY, "9", "9", "9", "0", "0", "0"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.incompleteCount").value(4));

        // Dzień trwający nie jest w sprzedaży ani w historii importów: codzienna aktualizacja dalej jest potrzebna.
        assertThat(count("sales", store)).isEqualTo(2);
        assertThat(count("sales_imports", store)).isEqualTo(1);

        String url = "/api/stores/" + store + "/reports";
        mvc.perform(get(url + "/today-sales").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.day").value(TODAY.toString()))
                .andExpect(jsonPath("$.generatedAt").value(TODAY + "T10:03:00"))
                .andExpect(jsonPath("$.previousAvailable").value(true))
                .andExpect(jsonPath("$.total.gross").value(100.0))
                .andExpect(jsonPath("$.total.previousGross").value(400.0))
                .andExpect(jsonPath("$.regions.length()").value(2))
                .andExpect(jsonPath("$.regions[0].code").value("12"))
                .andExpect(jsonPath("$.regions[0].gross").value(40.0))
                .andExpect(jsonPath("$.regions[0].share").value(40.0))
                .andExpect(jsonPath("$.regions[0].previousShare").value(25.0))
                .andExpect(jsonPath("$.regions[0].marginPercent").value(45.0))
                .andExpect(jsonPath("$.regions[0].children[0].children[0].code").value("120101"));
        mvc.perform(get(url + "/today-sales/articles?code=120101").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("SCHAB"))
                .andExpect(jsonPath("$[0].quantity").value(2.0))
                .andExpect(jsonPath("$[0].previousGross").value(100.0));
        mvc.perform(get(url + "/today").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.expected").value(true))
                .andExpect(jsonPath("$.tills").doesNotExist())
                .andExpect(jsonPath("$.departments[0].code").value("35"))
                .andExpect(jsonPath("$.departments[0].marginValue").doesNotExist());

        // Starszy plik niczego nie cofa, nowszy (tu codzienny, z wczoraj i dziś) zastępuje cały odczyt.
        upload(owner, store, report(number, DAY + "   Godzina: 09:00:00", DAY, DAY,
                row(MEAT, DAY, "1", "1", "1", "0", "0", "0"))).andExpect(status().isCreated());
        mvc.perform(get(url + "/today-sales").cookie(owner)).andExpect(jsonPath("$.total.gross").value(100.0));
        upload(owner, store, report(number, DAY + "   Godzina: 11:03:00", DATE.format(TODAY.minusDays(1)), DAY,
                row(MEAT, DATE.format(TODAY.minusDays(1)), "1", "10", "20", "1", "9", "45"),
                row(MEAT, DAY, "5", "50", "120", "6", "64", "53"))).andExpect(status().isCreated());
        mvc.perform(get(url + "/today-sales").cookie(owner)).andExpect(jsonPath("$.total.gross").value(120.0))
                .andExpect(jsonPath("$.regions[0].share").value(100.0))
                // Działu bez sprzedaży dziś nie ukrywamy: tydzień temu sprzedawał.
                .andExpect(jsonPath("$.regions[1].gross").value(0))
                .andExpect(jsonPath("$.regions[1].previousShare").value(75.0));
        assertThat(count("sales", store)).isEqualTo(3);

        // Plik z makra ma też wczoraj: bierzemy tylko trwający dzień, bez sprzedaży i bez wpisu w historii.
        String before = DATE.format(TODAY.minusDays(1));
        upload(owner, store, "SPRZEDAZ dzis.xlsx", report(number, DAY + "   Godzina: 12:03:00", before, DAY,
                row(BREAD, before, "7", "70", "140", "7", "63", "45"),
                row(MEAT, DAY, "6", "60", "150", "7", "83", "55"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").doesNotExist());
        mvc.perform(get(url + "/today-sales").cookie(owner)).andExpect(jsonPath("$.total.gross").value(150.0));
        assertThat(count("sales", store)).isEqualTo(3);
        assertThat(count("sales_imports", store)).isEqualTo(2);
    }

    @Test
    void storeWithoutReadingsHasNoPanel() throws Exception {
        Cookie owner = login();
        String url = "/api/stores/" + createStore(owner, storeNumber()) + "/reports";
        mvc.perform(get(url + "/today").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.expected").value(false));
        mvc.perform(get(url + "/today-sales").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.day").doesNotExist()).andExpect(jsonPath("$.regions.length()").value(0));
    }

    @Test
    void macroGoesOncePerHourAndGivesWayToOthers() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(ScheduleCalendar.isClosed(TODAY), "święto");
        Cookie owner = login();
        String store = createStore(owner, storeNumber());
        send(owner, put("/api/stores/" + store + "/agents/settings"), "{\"enabled\":true}").andExpect(status().isOk());
        List<String> keys = JsonPath.read(send(owner, post("/api/stores/" + store + "/agents"), "{\"name\":\"Biuro\"}")
                .andReturn().getResponse().getContentAsString(), "$.agents[?(@.key)].key");
        mvc.perform(post("/api/store-agent/macro-jobs/poll").header("Authorization", "Bearer " + keys.getFirst())
                .contentType(MediaType.APPLICATION_JSON).content("{\"idleSeconds\":900,\"locked\":false,"
                        + "\"playerRunning\":true,\"busy\":false,\"playerVersion\":\"1.49\"}"))
                .andExpect(status().isOk());
        send(owner, put("/api/stores/" + store + "/agents/features/SALES_TODAY_MACRO"), "{\"enabled\":true}")
                .andExpect(status().isOk());
        Instant noon = TODAY.atTime(LocalTime.of(12, 30)).atZone(StoreTime.ZONE).toInstant();

        send(owner, put("/api/stores/" + store + "/file-locations"),
                "{\"locations\":{\"import:SALES:path\":\"P:\\\\IMPORT\\\\SPRZEDAZ.xlsx\"}}")
                .andExpect(status().isOk());
        // Za wcześnie rano i po zamknięciu.
        macros.tryDispatch(UUID.fromString(store), TODAY.atTime(7, 0).atZone(StoreTime.ZONE).toInstant());
        macros.tryDispatch(UUID.fromString(store), TODAY.atTime(23, 5).atZone(StoreTime.ZONE).toInstant());
        assertThat(jobs(store)).isEmpty();

        macros.tryDispatch(UUID.fromString(store), noon);
        assertThat(jobs(store)).hasSize(1);
        String macro = jobs(store).getFirst();
        DateTimeFormatter typed = DateTimeFormatter.ofPattern("ddMMyyyy");
        assertThat(macro).contains("EXCELSAVE|P:\\IMPORT\\SPRZEDAZ dzis.xlsx|")
                .containsSubsequence("Dattyp1Min_TxtBox|^a" + typed.format(TODAY.minusDays(1)),
                        "Dattyp1Max_TxtBox|^a" + typed.format(TODAY));
        // Drugie w tym czasie nie powstaje.
        macros.tryDispatch(UUID.fromString(store), noon.plusSeconds(60));
        assertThat(jobs(store)).hasSize(1);
        send(owner, post("/api/stores/" + store + "/reports/today-sales/run"), "").andExpect(status().isConflict());

        // Skończone w tej godzinie: następne dopiero po kolejnej minucie sklepu.
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now(), created_at = ? "
                + "where store_id = ?::uuid", java.sql.Timestamp.from(noon), store);
        macros.tryDispatch(UUID.fromString(store), noon.plusSeconds(600));
        assertThat(jobs(store)).hasSize(1);
        macros.tryDispatch(UUID.fromString(store), noon.plusSeconds(3600));
        assertThat(jobs(store)).hasSize(2);
    }

    private List<String> jobs(String store) {
        return jdbc.queryForList("select macro from agent_macro_jobs where store_id = ?::uuid and kind = 'SALES_TODAY'",
                String.class, store);
    }

    private int count(String table, String store) {
        return jdbc.queryForObject("select count(*) from " + table + " where store_id = ?::uuid", Integer.class, store);
    }

    private ResultActions send(Cookie owner,
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void product(String store, String itm8, String name, String code) {
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count, unchanged_count, missing_count)
                values (?::uuid, 'kartoteka.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, '5900983014894', ?, ?, 'szt', true, ?::uuid, ?::uuid)""", store, itm8, name,
                code.replaceAll("(..)(..)(..)", "$1 $2 $3"), imported, imported);
    }

    private ResultActions upload(Cookie owner, String storeId, byte[] content) throws Exception {
        return upload(owner, storeId, "sprzedaz.xlsx", content);
    }

    private ResultActions upload(Cookie owner, String storeId, String name, byte[] content) throws Exception {
        String started = mvc.perform(post("/api/stores/" + storeId + "/imports/uploads").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"" + name + "\",\"size\":" + content.length + "}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String uploadId = com.jayway.jsonpath.JsonPath.read(started, "$.id");
        int half = content.length / 2;
        byte[][] chunks = {java.util.Arrays.copyOfRange(content, 0, half),
                java.util.Arrays.copyOfRange(content, half, content.length)};
        for (int index = 0; index < chunks.length; index++) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .put("/api/stores/" + storeId + "/imports/uploads/" + uploadId + "/chunks/" + index)
                            .cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(chunks[index]))
                    .andExpect(status().isNoContent());
        }
        return mvc.perform(post("/api/stores/" + storeId + "/imports/sales/uploads/"
                + uploadId).cookie(owner).with(csrf()));
    }


    private static String storeNumber() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    }

    private String createStore(Cookie owner, String number) throws Exception {
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep sprzedaży\",\"active\":true}"))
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

    private static String[] row(String itm8, String date, String quantity, String cost, String gross, String vat,
            String margin, String marginPercent) {
        return row(itm8, EAN, date, quantity, cost, gross, vat, margin, marginPercent);
    }

    private static String[] row(String itm8, String ean, String date, String quantity, String cost, String gross,
            String vat, String margin, String marginPercent) {
        // "96 LINIA" w nazwie nie może wyglądać jak stopka z liczbą linii.
        return new String[] {itm8, ean, "BRULION A4 96 LINIA PSH", "", date, quantity, cost,
                gross, vat, margin, marginPercent};
    }

    /**
     * Raport w układzie z prawdziwego pliku (sprzedaz.xlsx, "baza od … do ….xlsx"): nagłówek sklepu, opis, zakres
     * dat, kolumny, wiersze, suma z pustym ITM8 i na końcu "Ilość linii:N" w kolumnie ITM8.
     */
    private static byte[] report(String storeNumber, String generated, String from, String to, String[]... rows)
            throws IOException {
        List<String[]> all = reportLines(storeNumber, generated, from, to, rows);
        all.add(new String[] {"", "", "", "", "", "1604606", "7701358.01", "11018729.21", "1080600.95", "2236770.25",
                "20.3"});
        all.add(new String[] {});
        all.add(new String[] {"Ilość linii:" + rows.length});
        return workbook(all);
    }

    private static List<String[]> reportLines(String storeNumber, String generated, String from, String to,
            String[]... rows) {
        List<String[]> all = new ArrayList<>();
        all.add(new String[] {"PDV: " + storeNumber + " - TRYTOMA  Sp. z o.o.                    Data: " + generated});
        all.add(new String[] {"Zestawienie : Wejścia/Wyjścia: Poziom szczegółu: wg.artykułu, Szczegóły Zakres: wg.dnia, "
                + "Ruch: Sprzedaż po rabacie, Typ wyceny: FIFO"});
        all.add(new String[] {});
        all.add(new String[] {"Wybór Danych:  Od " + from + " do " + to});
        all.add(new String[] {"Kryteria wyboru:"});
        all.add(new String[] {});
        all.add(HEADER);
        all.addAll(List.of(rows));
        return all;
    }

    /** Minimalny skoroszyt .xlsx, wszystkie wartości jako teksty z tabeli współdzielonej. */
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
        shared.forEach(s -> strings.append("<si><t xml:space=\"preserve\">").append(s.replace("&", "&amp;")
                .replace("<", "&lt;").replace(">", "&gt;")).append("</t></si>"));
        strings.append("</sst>");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            putEntry(zip, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Arkusz1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            putEntry(zip, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" Target=\"sharedStrings.xml\"/>"
                    + "</Relationships>");
            putEntry(zip, "xl/worksheets/sheet1.xml", sheet.toString());
            putEntry(zip, "xl/sharedStrings.xml", strings.toString());
        }
        return bytes.toByteArray();
    }

    private static void putEntry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
