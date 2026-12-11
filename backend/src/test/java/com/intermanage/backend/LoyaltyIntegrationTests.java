package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Wierność liczona u nas: obrót z bazą = PZ od 538 i 88110 (bez korekt), obrót z DDD = dostawcy z NIP-em z szablonu
 * obrotów (zapamiętanym przy „Uzupełnij plik obrotów”, z korektami), 16538 w bazie, FIFO = koszt sprzedaży; wskaźnik
 * departamentu i całości z sum.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class LoyaltyIntegrationTests {

    private static final Charset CP1250 = Charset.forName("windows-1250");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void loyaltyIsComputedFromBaseDddPurchasesAndFifoSales() throws Exception {
        Cookie owner = login();
        UUID store = createStore(owner);
        UUID importId = UUID.randomUUID();
        jdbc.update("insert into document_imports (id, store_id, file_name, total_lines, saved_lines, created_count, "
                + "updated_count, skipped_lines) values (?, ?, 'test.xlsx', 0, 0, 0, 0, 0)", importId, store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '538', 'BAZA', '0000005380')", store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '501', 'WALDI', '788-001-25-12')",
                store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '777', 'NIE DDD', '1234563218')",
                store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '16538', 'SCAPR DDD16538 BAZA "
                + "REFAKTURA', '7821977018')", store);

        LocalDateTime november = LocalDateTime.of(2026, 11, 5, 0, 0);
        document(store, importId, "PZ", "538", november, line("010101", "300.00"), line("240101", "20.00"));
        // Korekta bazy nie wchodzi (obrót z bazą to same przyjęcia PZ).
        document(store, importId, "WZ", "538", november, line("010101", "-5.00"));
        // DDD z korektą, jak w pliku obrotów.
        document(store, importId, "PZ", "501", november, line("010101", "50.00"));
        document(store, importId, "WZ", "501", november, line("010101", "-10.00"));
        document(store, importId, "PZ", "16538", november, line("240101", "80.00"));
        // Dostawca spoza szablonu nie jest DDD.
        document(store, importId, "PZ", "777", november, line("010101", "1000.00"));
        // Refaktury 16538 to obrót z bazą we wszystkich rejonach (także ciastka 35).
        document(store, importId, "PZ", "16538", november, line("350101", "30.00"));
        // Waldi także w wędlinach (20) i napojach (66): po kategoriach jedno czeka na wybór sklepu, drugie na odpowiedź.
        document(store, importId, "PZ", "501", november, line("200101", "25.00"), line("660101", "15.00"));

        // Kategorie pliku obrotów (wspólne dla sklepów, nazwy unikalne w bazie testów).
        String suffix = String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000));
        String delicatessen = category(owner, "Wierność delikatesy " + suffix, "0101");
        String mixed = category(owner, "Wierność wędliny i mięso " + suffix, "2001", "2401");
        String drinksA = category(owner, "Wierność napoje A " + suffix, "6601");
        category(owner, "Wierność napoje B " + suffix, "6601");

        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, store);
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?, 'sprzedaz.xlsx', timestamp '2026-11-30 07:00:00', date '2026-11-01', date '2026-11-30',
                    3, 3, 0, 0) returning id""", String.class, store);
        sale(store, salesImport, product(store, productImport, "01 01 01"), "400.00");
        sale(store, salesImport, product(store, productImport, "24 01 01"), "200.00");
        sale(store, salesImport, product(store, productImport, "35 01 01"), "60.00");

        String url = "/api/stores/" + store + "/reports/loyalty?from=2026-01-01&to=2026-11-30";
        // „Uzupełnij plik obrotów” zapamiętuje NIP-y dostawców DDD z szablonu.
        mvc.perform(multipart("/api/stores/" + store + "/reports/supplier-turnover/file")
                        .file(new MockMultipartFile("file", "im_obroty.csv", "text/csv", template())).cookie(owner)
                        .with(csrf()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from ddd_supplier_nips where store_id = ?", Integer.class,
                store)).isEqualTo(2);

        String json = mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dddSuppliers").value(2))
                .andExpect(jsonPath("$.dddFromOtherStores").value(false))
                .andExpect(jsonPath("$.dddMonth").value("2026-11-01"))
                .andReturn().getResponse().getContentAsString();

        // Po nomenklaturze: 16538 to baza; Waldi 20 i 66 to DDD swoich rejonów.
        assertLine(json, "$.lines[?(@.code == '01')]", "300.00", "40.00", "400.00", "0.850000");
        assertLine(json, "$.lines[?(@.code == '24')]", "100.00", "0.00", "200.00", "0.500000");
        assertLine(json, "$.lines[?(@.code == '35')]", "30.00", "0.00", "60.00", "0.500000");
        assertLine(json, "$.lines[?(@.code == '20')]", "0.00", "25.00", "0.00", null);
        assertLine(json, "$.lines[?(@.name == 'Departament Suche')]", "300.00", "55.00", "400.00", "0.887500");
        assertLine(json, "$.lines[?(@.name == 'Departament Produktów Regionalnych')]", "130.00", "0.00", "260.00",
                "0.500000");
        assertLine(json, "$.lines[?(@.kind == 'TOTAL')]", "430.00", "80.00", "660.00", "0.772727");

        // Po kategoriach: 01 przez „delikatesy”; 66 w dwóch kategoriach = pytanie, „wędliny i mięso”
        // obejmuje dwa wiersze = wybór sklepu; do tego czasu się nie liczą.
        assertByCategory(json, "$.lines[?(@.code == '01')]", "40.00");
        assertByCategory(json, "$.lines[?(@.code == '20')]", "0.00");
        assertByCategory(json, "$.lines[?(@.kind == 'TOTAL')]", "40.00");
        assertThat(JsonPath.<java.util.List<Object>>read(json, "$.lines[?(@.kind == 'TOTAL')].indexByCategory")
                .getFirst().toString()).isEqualTo("0.712121");
        assertThat(JsonPath.<java.util.List<Object>>read(json, "$.questions[?(@.code == '6601')].amount"))
                .hasSize(1);
        assertThat(JsonPath.<java.util.List<Boolean>>read(json, "$.categories[?(@.id == '" + mixed
                + "')].needsSetting")).containsExactly(true);
        assertThat(JsonPath.<java.util.List<Boolean>>read(json, "$.categories[?(@.id == '" + delicatessen
                + "')].needsSetting")).containsExactly(false);

        mvc.perform(put("/api/stores/" + store + "/reports/loyalty/categories/" + mixed).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"regionCode\":\"24\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(put("/api/stores/" + store + "/reports/loyalty/categories/" + mixed).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"regionCode\":\"99\"}"))
                .andExpect(status().isBadRequest());
        // Odpowiedź na pytanie zapisuje się jak w „Uzupełnij plik obrotów”.
        mvc.perform(post("/api/stores/" + store + "/reports/supplier-turnover/rules").param("month", "2026-11")
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[{\"nip\":\"7880012512\",\"supplierName\":\"Waldi\",\"code\":\"6601\","
                                + "\"categoryId\":\"" + drinksA + "\"}]}"))
                .andExpect(status().isOk());
        String after = mvc.perform(get(url).cookie(owner)).andReturn().getResponse().getContentAsString();
        assertByCategory(after, "$.lines[?(@.code == '24')]", "25.00");
        assertByCategory(after, "$.lines[?(@.code == '66')]", "15.00");
        assertByCategory(after, "$.lines[?(@.kind == 'TOTAL')]", "80.00");
        assertThat(JsonPath.<java.util.List<Object>>read(after, "$.questions")).isEmpty();
        // Rejon bez sprzedaży nie ma wskaźnika.
        assertThat(JsonPath.<java.util.List<Object>>read(json, "$.lines[?(@.code == '02')].index")).containsExactly(
                (Object) null);
    }

    private static void assertByCategory(String json, String path, String ddd) {
        assertThat(new BigDecimal(JsonPath.<java.util.List<Object>>read(json, path + ".dddByCategory").getFirst()
                .toString())).isEqualByComparingTo(ddd);
    }

    private String category(Cookie owner, String name, String... codes) throws Exception {
        String body = mvc.perform(post("/api/settings/supplier-turnover/categories").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"nomenclatureCodes\":[\"" + String.join("\",\"", codes)
                                + "\"]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static void assertLine(String json, String path, String base, String ddd, String fifo, String index) {
        assertThat(new BigDecimal(JsonPath.<java.util.List<Object>>read(json, path + ".basePurchase").getFirst()
                .toString())).isEqualByComparingTo(base);
        assertThat(new BigDecimal(JsonPath.<java.util.List<Object>>read(json, path + ".dddPurchase").getFirst()
                .toString())).isEqualByComparingTo(ddd);
        assertThat(new BigDecimal(JsonPath.<java.util.List<Object>>read(json, path + ".fifoSales").getFirst()
                .toString())).isEqualByComparingTo(fifo);
        Object actual = JsonPath.<java.util.List<Object>>read(json, path + ".index").getFirst();
        if (index == null) {
            assertThat(actual).isNull();
        } else {
            assertThat(new BigDecimal(actual.toString())).isEqualByComparingTo(index);
        }
    }

    /** Szablon obrotów z portalu: dwóch dostawców DDD (Waldi i NITOR). */
    private static byte[] template() {
        String text = String.join("\r\n",
                "55e562bfee2bde4f9e71b8885eb5e303;;;;",
                "lis.26;TRYTOMA;;;",
                ";;;5965d44bad8e69223ab36138;59f067580646251221ccf6e4",
                ";;;Mięso czerwone;Świeże OiW",
                "5cffaa323cf0df2f5595e4b3;(W)_Waldi Zakłady mięsne;7880012512;;",
                "58df6f92944dc13f8a3272e5;NITOR;9271003771;;") + "\r\n";
        return text.getBytes(CP1250);
    }

    private record Line(String nomenclature, String purchase) {
    }

    private static Line line(String nomenclature, String purchase) {
        return new Line(nomenclature, purchase);
    }

    private void document(UUID store, UUID importId, String type, String supplier, LocalDateTime date,
            Line... lines) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into documents (id, store_id, type, number, document_date, supplier_code, line_count, "
                        + "purchase_value, sale_value_gross, first_import_id, last_import_id) "
                        + "values (?, ?, ?, ?, ?, ?, ?, 0, 0, ?, ?)",
                id, store, type, String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999)), date,
                supplier, lines.length, importId, importId);
        for (int i = 0; i < lines.length; i++) {
            jdbc.update("insert into document_lines (document_id, line_number, itm8, supplier_code, nomenclature_code, "
                            + "quantity, purchase_value) values (?, ?, '0000000000001', ?, ?, 1, ?)",
                    id, i + 1, supplier, lines[i].nomenclature(), new BigDecimal(lines[i].purchase()));
        }
    }

    private String product(UUID store, String importId, String nomenclature) {
        String itm8 = "%013d".formatted(ThreadLocalRandom.current().nextLong(1, 9_999_999_999_999L));
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?, ?, ?, 'ARTYKUŁ', ?, 'szt.', 1, 1, 9.99, true, ?::uuid, ?::uuid)""",
                store, itm8, "59" + itm8.substring(2), nomenclature, importId, importId);
        return itm8;
    }

    private void sale(UUID store, String importId, String itm8, String cost) {
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?, date '2026-11-10', ?, null, 1, ?, 1000, 0, 0, ?::uuid)""",
                store, itm8, new BigDecimal(cost), importId);
    }

    private UUID createStore(Cookie owner) throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep wierności\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(json, "$.id"));
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
