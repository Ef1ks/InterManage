package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.sales.component.PlacedOrderParser;
import com.intermanage.backend.sales.component.SalesReportParser;
import com.intermanage.backend.sales.dto.ParsedPlacedOrders;
import com.jayway.jsonpath.JsonPath;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import jakarta.servlet.http.Cookie;

/** Raport zerówek: cadencier, stan 0, aktywność w kartotece i wybrana nomenklatura. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ZeroStockIntegrationTests {

    private static final Path REAL_FILE = Path.of("../pliki/Zeszyt1.xlsx");

    private static final String ZERO = "0000000000401";
    private static final String NO_STOCK = "0000000000402";
    private static final String OTHER_FAMILY = "0000000000403";
    private static final String OTHER_REGION = "0000000000404";
    private static final String ON_SHELF = "0000000000405";
    private static final String NEGATIVE = "0000000000406";
    private static final String INACTIVE = "0000000000407";
    private static final String NOT_IN_CADENCIER = "0000000000408";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private Cookie owner;
    private String store;
    private String storeNumber;
    private String productImport;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        store = createStore();
        productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'BAZA.xlsx', '2026-11-05 06:30', 1, 1, 0, 0, 0) returning id""",
                String.class, store);
        createNomenclature();
        String cadencier = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, report_generated_at, total_rows)
                values (?::uuid, 'obecne w cad.xlsx', '2026-11-04 15:02', 7) returning id""", String.class, store);
        for (String itm8 : List.of(ZERO, NO_STOCK, OTHER_FAMILY, OTHER_REGION, ON_SHELF, NEGATIVE, INACTIVE)) {
            jdbc.update("insert into cadencier_items (store_id, itm8, ean, import_id) values (?::uuid, ?, null, ?::uuid)",
                    store, itm8, cadencier);
        }
        product(ZERO, "5900000000017", "BUDYN", "01 01 01", "0", true);
        product(NO_STOCK, "2404140000000", "ARBUZ", "01 01 02", null, true);
        product(OTHER_FAMILY, "5900000000024", "CHLEB", "01 02 01", "0", true);
        product(OTHER_REGION, "5900000000031", "SER", "02 01 01", "0", true);
        product(ON_SHELF, "5900000000048", "NA POLCE", "01 01 01", "3", true);
        product(NEGATIVE, "5900000000055", "UJEMNY", "01 01 01", "-2", true);
        product(INACTIVE, "5900000000062", "NIEAKTYWNY", "01 01 01", "0", false);
        product(NOT_IN_CADENCIER, "5900000000079", "POZA", "01 01 01", "0", true);
    }

    @Test
    void listsActiveCadencierArticlesWithoutStockByFamily() throws Exception {
        mvc.perform(get(url()).param("nomenclatures", "010101", "010102", "0102").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.selection[*].code", contains("010101", "010102", "0102")))
                .andExpect(jsonPath("$.groups[*].code", contains("0101", "0102")))
                .andExpect(jsonPath("$.groups[0].name").value("Pozycja 0101"))
                .andExpect(jsonPath("$.groups[0].items[*].name", contains("BUDYN", "ARBUZ")))
                .andExpect(jsonPath("$.groups[1].items[0].ean").value("5900000000024"));
    }

    /** Zablokowany artykuł nie trafia do zerówek; po przywróceniu wraca. */
    @Test
    void blockedArticleLeavesReportUntilRestored() throws Exception {
        String excluded = "/api/stores/" + store + "/reports/excluded-articles/ZERO_STOCK";
        String created = mvc.perform(post(excluded).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + ZERO + "\"],\"reason\":\"BLOCKED\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get(url()).param("nomenclatures", "01").cookie(owner))
                .andExpect(jsonPath("$.itemCount").value(2))
                .andExpect(jsonPath("$.groups[0].items[*].name", contains("ARBUZ")));

        mvc.perform(delete(excluded + "/" + JsonPath.read(created, "$[0].id")).cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(url()).param("nomenclatures", "01").cookie(owner))
                .andExpect(jsonPath("$.itemCount").value(3));
    }

    @Test
    void regionCoversItsFamilies() throws Exception {
        mvc.perform(get(url()).param("nomenclatures", "01").cookie(owner))
                .andExpect(jsonPath("$.itemCount").value(3));
        mvc.perform(get(url()).param("nomenclatures", "02").cookie(owner))
                .andExpect(jsonPath("$.groups[0].items[*].itm8", contains(OTHER_REGION)));
    }

    @Test
    void withoutNomenclatureReportIsEmpty() throws Exception {
        mvc.perform(get(url()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0))
                .andExpect(jsonPath("$.groups", hasSize(0)));
    }

    @Test
    void printsPdfWithBarcodes() throws Exception {
        byte[] pdf = mvc.perform(get(url() + "/pdf").param("nomenclatures", "01").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andReturn().getResponse().getContentAsByteArray();
        try (PdfReader reader = new PdfReader(pdf)) {
            assertThat(reader.getNumberOfPages()).isEqualTo(1);
        }
    }

    /** Plik zamówień dzieli zerówki na zamówione i bez zamówienia; usunięty przestaje się liczyć, przywrócony wraca. */
    @Test
    void placedOrdersSplitReport() throws Exception {
        mvc.perform(get(url() + "/placed-orders").cookie(owner)).andExpect(status().isNoContent());

        String created = importOrders(orderReport(storeNumber, "Zamówienie", 4,
                new String[] {ZERO, "5900000000017", "6"}, new String[] {ZERO, "5900000000017", "6.5"},
                // Ten sam EAN producenta pod innym ITM8 to ten sam towar, a kod wagowy od 2 już nie.
                new String[] {"0000000009999", "5900000000031", "2"},
                new String[] {"0000000009998", "2404140000000", "3"}))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineCount").value(3))
                .andExpect(jsonPath("$.periodFrom").value("2026-12-14"))
                .andExpect(jsonPath("$.periodTo").value("2026-12-15"))
                .andExpect(jsonPath("$.reportGeneratedAt").value("2026-12-15T10:25:33"))
                .andReturn().getResponse().getContentAsString();

        mvc.perform(get(url()).param("nomenclatures", "01", "02").cookie(owner))
                .andExpect(jsonPath("$.itemCount").value(4))
                .andExpect(jsonPath("$.groups[0].items[0].orderedQuantity").value(12.5))
                .andExpect(jsonPath("$.groups[0].items[1].orderedQuantity").doesNotExist())
                .andExpect(jsonPath("$.groups[1].items[0].orderedQuantity").doesNotExist())
                .andExpect(jsonPath("$.groups[2].items[0].orderedQuantity").value(2));

        String one = url() + "/placed-orders/" + JsonPath.read(created, "$.id");
        mvc.perform(delete(one).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(url() + "/placed-orders").cookie(owner)).andExpect(status().isNoContent());
        mvc.perform(get(url()).param("nomenclatures", "01").cookie(owner))
                .andExpect(jsonPath("$.groups[0].items[0].orderedQuantity").doesNotExist());
        mvc.perform(post(one + "/restore").cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(url() + "/placed-orders").cookie(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fileName").value("Zeszyt1.xlsx"));
    }

    /** Wydruk z filtrem zamówień; każdy dział od nowej kartki, dział bez pozycji po filtrze bez kartki. */
    @Test
    void printsRegionsOnSeparatePagesWithOrderFilter() throws Exception {
        importOrders(orderReport(storeNumber, "Zamówienie", 1, new String[] {OTHER_REGION, "5900000000031", "2"}))
                .andExpect(status().isOk());

        assertThat(pages("ALL", false)).hasSize(1);
        assertThat(pages("ALL", true)).hasSize(2).satisfies(pages -> {
            assertThat(pages.get(0)).contains("BUDYN", "CHLEB").doesNotContain("SER");
            assertThat(pages.get(1)).contains("SER", "Raport zerówek").doesNotContain("BUDYN");
        });
        assertThat(pages("NOT_ORDERED", true)).singleElement().asString()
                .contains("bez zamówienia", "BUDYN", "ARBUZ", "CHLEB").doesNotContain("SER");
        assertThat(pages("ORDERED", true)).singleElement().asString()
                .contains("SER", "zamówione: 2").doesNotContain("BUDYN");
    }

    @Test
    void rejectsOtherMovementStoreAndIncompleteOrderFile() throws Exception {
        String[] row = {ZERO, "5900000000017", "6"};
        importOrders(orderReport(storeNumber, "Sprzedaż", 1, row)).andExpect(status().isBadRequest());
        importOrders(orderReport("10999", "Zamówienie", 1, row)).andExpect(status().isConflict());
        importOrders(orderReport(storeNumber, "Zamówienie", 5, row)).andExpect(status().isBadRequest());
        mvc.perform(get(url() + "/placed-orders").cookie(owner)).andExpect(status().isNoContent());
    }

    /** Raport zamówień ma kolumny jak raport sprzedaży: wgrany tam nie może podmienić sprzedaży. */
    @Test
    void salesImportRejectsOrderReport() throws Exception {
        Path file = Files.createTempFile("orders", ".xlsx");
        try {
            Files.write(file, orderReport("10023", "Zamówienie", 1, new String[] {ZERO, "5900000000017", "6"}));
            assertThatThrownBy(() -> new SalesReportParser(new XlsxReader()).parse(file, 100, null))
                    .isInstanceOf(InvalidReportException.class).hasMessageContaining("To raport zamówień");
        } finally {
            Files.delete(file);
        }
    }

    static boolean realFileExists() {
        return Files.exists(REAL_FILE);
    }

    /** Prawdziwy raport z Mercalys; nie ma go w repozytorium, więc test działa tylko tam, gdzie leży na dysku. */
    @Test
    @EnabledIf("realFileExists")
    void readsRealOrderReport() throws Exception {
        ParsedPlacedOrders report = new PlacedOrderParser(new XlsxReader()).parse(REAL_FILE);
        assertThat(report.storeNumber()).isEqualTo("10023");
        assertThat(report.periodFrom()).isEqualTo("2026-12-15");
        assertThat(report.lines()).hasSizeBetween(390, 402);
        assertThat(report.lines().stream().map(ParsedPlacedOrders.Line::quantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("7329.7");
    }

    @Test
    void writesOrderFile() throws Exception {
        String file = mvc.perform(post(url() + "/order").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"ean\":\"5900000000017\",\"quantity\":1},"
                                + "{\"ean\":\"2404140000000\",\"quantity\":12}]}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.US_ASCII);
        assertThat(file).isEqualTo("590000000001701\r\n240414000000012\r\n");
    }

    /** Kod ITM8 z wydruku skanowany do tabeli wprowadzania danych: krótki od 21-29 byłby kodem z etykiety wagi. */
    @Test
    void printedItm8FindsArticleInDataEntryTable() throws Exception {
        product("0000002984140", "5900000000086", "BISZKOPTY", "01 01 01", "0", true);
        mvc.perform(get("/api/stores/" + store + "/data-entry/products").param("ean", "0000002984140").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].itm8").value("0000002984140"))
                .andExpect(jsonPath("$[0].catalogEan").value("5900000000086"))
                .andExpect(jsonPath("$[0].byItm8").value(true));
    }

    private String url() {
        return "/api/stores/" + store + "/reports/zero-stock";
    }

    private ResultActions importOrders(byte[] file) throws Exception {
        return mvc.perform(multipart(url() + "/placed-orders")
                .file(new MockMultipartFile("file", "Zeszyt1.xlsx", null, file)).cookie(owner).with(csrf()));
    }

    /** Teksty kolejnych stron wydruku rejonów 01 i 02. */
    private List<String> pages(String orders, boolean separateRegions) throws Exception {
        byte[] pdf = mvc.perform(get(url() + "/pdf").param("nomenclatures", "01", "02").param("orders", orders)
                        .param("separateRegions", String.valueOf(separateRegions)).cookie(owner))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        List<String> pages = new ArrayList<>();
        try (PdfReader reader = new PdfReader(pdf)) {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                pages.add(extractor.getTextFromPage(page));
            }
        }
        return pages;
    }

    /** Układ zestawienia "Wejścia/Wyjścia" z Mercalys; wiersze: ITM8, EAN, ilość. */
    private static byte[] orderReport(String number, String movement, int declaredLines, String[]... rows) {
        List<XlsxWriter.Row> intro = List.of(
                XlsxWriter.Row.of("PDV: " + number + " - TRYTOMA  Sp. z o.o.        Data: 15/12/2026   Godzina: 10:25:33"),
                XlsxWriter.Row.of("Zestawienie : Wejścia/Wyjścia: Poziom szczegółu: wg.artykułu, Szczegóły Zakres: "
                        + "wg.dnia, Ruch: " + movement + ", Typ wyceny: FIFO"),
                XlsxWriter.Row.of("Wybór Danych:  Od 14/12/2026 do 15/12/2026"));
        List<XlsxWriter.Column> columns = Stream.of("ITM8 Prio", "EAN Prio", "Nazwa", "Marka", "Data", "Ilość",
                "Wartosc FIFO").map(header -> new XlsxWriter.Column(header, 12)).toList();
        List<XlsxWriter.Row> lines = new ArrayList<>();
        for (String[] row : rows) {
            lines.add(XlsxWriter.Row.of(row[0], row[1], "TOWAR", "MARKA", "15/12/2026", new BigDecimal(row[2]), 1));
        }
        lines.add(XlsxWriter.Row.of(null, null, null, null, null, 100, 100));
        lines.add(XlsxWriter.Row.of("Ilość linii:" + declaredLines));
        return new XlsxWriter().writeRows("Mercalys", intro, columns, lines);
    }

    private void product(String itm8, String ean, String name, String nomenclature, String stock, boolean active) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, stock, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, ?::numeric, ?, ?::uuid, ?::uuid)""",
                store, itm8, ean, name, nomenclature, stock, active, productImport, productImport);
    }

    private void createNomenclature() {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 6, 6, 0, 0) returning id""", String.class, store);
        for (String code : List.of("01", "0101", "010101", "010102", "0102", "010201", "02", "0201", "020101")) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                    values (?::uuid, ?, ?, (select id from nomenclatures where store_id = ?::uuid and code = ?), ?,
                        ?::uuid)""", store, code,
                    code.length() == 2 ? "REGION" : code.length() == 4 ? "FAMILY" : "SUBFAMILY", store,
                    code.substring(0, code.length() - 2), "Pozycja " + code, nomenclatureImport);
        }
    }

    private String createStore() throws Exception {
        String number = storeNumber = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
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
