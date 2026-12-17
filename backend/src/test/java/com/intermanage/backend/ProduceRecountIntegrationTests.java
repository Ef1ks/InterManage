package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.StoreTime;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Lista „Do przeliczenia” w zamówieniu warzyw: stan ujemny, regularny towar bez sprzedaży i stan ponad dostawy z
 * czasu trwałości trafiają na listę; przeliczenia zbierają się w jednej czekającej inwentaryzacji i zdejmują artykuł
 * z listy.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ProduceRecountIntegrationTests {

    private static final String TOMATO = "0000000000901";
    private static final String CUCUMBER = "0000000000902";
    private static final String PEPPER = "0000000000903";
    private static final String APPLE = "0000000000904";
    private static final String NUTS = "0000000000905";
    private static final String CARROT = "0000000000906";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private Cookie owner;
    private String store;
    private String salesImport;
    private String documentImport;
    private final LocalDate today = LocalDate.now(StoreTime.ZONE);
    private final LocalDate last = today.minusDays(1);

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        jdbc.update("delete from produce_kind_names");
        jdbc.update("delete from produce_kinds");
        store = createStore();
        String products = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'BAZA.xlsx', current_date + time '06:30', 1, 1, 0, 0, 0) returning id""",
                String.class, store);
        salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), current_date - 60, current_date, 1, 1, 0, 0) returning id""",
                String.class, store);
        documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'PZ.xlsx', 1, 1, 1, 0, 0) returning id""", String.class, store);

        String tomato = kind("Pomidor", 7);
        String cucumber = kind("Ogórek", 7);
        String pepper = kind("Papryka", 10);
        String apple = kind("Jabłko", 30);
        String carrot = kind("Marchew", 14);
        product(products, TOMATO, "POMIDOR MALINOWY LUZ", "60", tomato);
        product(products, CUCUMBER, "OGOREK LUZ", "15", cucumber);
        product(products, PEPPER, "PAPRYKA CZERWONA LUZ", "-5", pepper);
        product(products, APPLE, "JABLKO LIGOL LUZ", "8", apple);
        product(products, NUTS, "ORZECHY WLOSKIE 1KG", "-10", null);
        product(products, CARROT, "MARCHEW PECZEK", "4", carrot);
        for (int day = 0; day < 28; day++) {
            LocalDate date = last.minusDays(day);
            sale(date, TOMATO, "2.5");
            if (day >= 3) {
                sale(date, CUCUMBER, "3.5");
            }
            sale(date, PEPPER, "1.5");
            sale(date, APPLE, "2.5");
            sale(date, CARROT, "3");
        }
        // Pomidor: przez tydzień 10 kg, na stanie 60. Linia ma ITM8 dostawcy, artykuł dobiera się po EAN-ie.
        receipt(today.minusDays(2), "0000003306075", ean(TOMATO), "POMIDOR MALINOWY LUZ IMP", "10", "60");
        receipt(today.minusDays(1), "0000003306076", ean(CUCUMBER), "OGOREK LUZ", "30", "90");
        receipt(today.minusDays(1), "0000003306077", ean(APPLE), "JABLKO LIGOL LUZ", "20", "50");
        // Pęczki marchwi przychodzą pod innym EAN-em, ale z tą samą nazwą.
        receipt(today.minusDays(1), "0000003306078", "5901234567895", "MARCHEW PECZEK", "20", "30");
    }

    @Test
    void listsSuspiciousStockFromTheBiggestValue() throws Exception {
        mvc.perform(get(path()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveriesKnown").value(true))
                .andExpect(jsonPath("$.items[*].itm8", contains(TOMATO, CUCUMBER, PEPPER)))
                .andExpect(jsonPath("$.items[0].reason").value("OLDER_THAN_DELIVERIES"))
                .andExpect(jsonPath("$.items[0].kind").value("Pomidor"))
                .andExpect(jsonPath("$.items[0].weighed").value(true))
                .andExpect(jsonPath("$.items[0].suspect").value(50.0))
                .andExpect(jsonPath("$.items[0].received").value(10.0))
                // Koszt sprzedaży 4 zł za kg.
                .andExpect(jsonPath("$.items[0].value").value(200.0))
                .andExpect(jsonPath("$.items[1].reason").value("NOT_SELLING"))
                .andExpect(jsonPath("$.items[1].idleDays").value(3))
                .andExpect(jsonPath("$.items[2].reason").value("NEGATIVE"))
                .andExpect(jsonPath("$.counted", hasSize(0)));
    }

    @Test
    void countsCollectInOneWaitingInventory() throws Exception {
        count(TOMATO, "10")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockBefore").value(60.0))
                .andExpect(jsonPath("$.quantity").value(10.0))
                .andExpect(jsonPath("$.loaded").value(false))
                .andExpect(jsonPath("$.countedBy").isNotEmpty());
        count(PEPPER, "3").andExpect(status().isOk());
        // Pomyłka: drugie przeliczenie pomidora podmienia ilość w czekającej inwentaryzacji.
        count(TOMATO, "12.5").andExpect(jsonPath("$.difference").value(-190.0));
        assertThat(jdbc.queryForObject("select count(*) from store_file_queue where store_id = ?::uuid",
                Integer.class, store)).isZero();

        String json = mvc.perform(get(path()).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", contains(CUCUMBER)))
                .andExpect(jsonPath("$.counted[*].itm8", contains(TOMATO, PEPPER, TOMATO)))
                .andExpect(jsonPath("$.waiting.lineCount").value(2))
                .andReturn().getResponse().getContentAsString();
        String fileId = JsonPath.read(json, "$.waiting.id");

        String files = "/api/stores/" + store + "/collector-files";
        mvc.perform(get(files).cookie(owner))
                .andExpect(jsonPath("$[?(@.id == '" + fileId + "')].status", contains("WAITING")))
                .andExpect(jsonPath("$[?(@.id == '" + fileId + "')].source", contains("PRODUCE_RECOUNT")));
        String content = new String(mvc.perform(get(files + "/" + fileId + "/file").cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(),
                StandardCharsets.US_ASCII);
        assertThat(content).isEqualTo(ean(TOMATO) + "00012500\r\n" + ean(PEPPER) + "00003000\r\n");

        mvc.perform(post(files + "/" + fileId + "/loaded").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"fileName\":\"INVENTAIRE_1.Traite0\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(path()).cookie(owner))
                .andExpect(jsonPath("$.waiting").isEmpty())
                .andExpect(jsonPath("$.counted[*].loaded", contains(true, true, true)));
        // Po wgraniu kolejne przeliczenie zaczyna nową inwentaryzację.
        count(CUCUMBER, "0").andExpect(status().isOk());
        mvc.perform(get(path()).cookie(owner)).andExpect(jsonPath("$.waiting.lineCount").value(1))
                .andExpect(jsonPath("$.waiting.id").value(org.hamcrest.Matchers.not(fileId)));
    }

    /**
     * Sklep założył gruszce lokalny ITM8 z tym samym EAN-em. Sprzedaż i dostawy starego kodu są historią nowego, więc
     * nowy kod nie wygląda na świeży towar bez sprzedaży, tylko na regularny, który przestał schodzić.
     */
    @Test
    void newCodeWithSameEanKeepsHistoryOfOldOne() throws Exception {
        String oldPear = "0000000000907";
        String newPear = "99046199";
        String imported = jdbc.queryForObject("select id from product_imports where store_id = ?::uuid limit 1",
                String.class, store);
        String pear = kind("Gruszka", 10);
        product(imported, oldPear, "GRUSZKA KONFERENCJA LUZ", "0", pear);
        jdbc.update("update products set active = false, stock = null where store_id = ?::uuid and itm8 = ?", store,
                oldPear);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, stock, purchase_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, 'GRUSZKA KONFERENCJA LUZ KL1', '14 01 01', 12, 1, true, ?::uuid, ?::uuid)""",
                store, newPear, "0" + ean(oldPear), imported, imported);
        jdbc.update("""
                insert into produce_kind_names (name_key, sample_name, kind_id, created_at)
                values (?, 'GRUSZKA KONFERENCJA LUZ KL1', ?::uuid, now())""",
                ReportText.normalize("GRUSZKA KONFERENCJA LUZ KL1"), pear);
        for (int day = 3; day < 28; day++) {
            sale(last.minusDays(day), oldPear, "2.5");
        }
        receipt(today.minusDays(4), oldPear, ean(oldPear), "GRUSZKA KONFERENCJA LUZ", "15", "45");
        mvc.perform(get(path()).cookie(owner))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + oldPear + "')]", hasSize(0)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + newPear + "')].reason", contains("NOT_SELLING")))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + newPear + "')].idleDays", contains(3)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + newPear + "')].received", contains(15.0)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + newPear + "')].value", contains(48.0)));
    }

    private org.springframework.test.web.servlet.ResultActions count(String itm8, String quantity) throws Exception {
        return mvc.perform(post(path()).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"itm8\":\"" + itm8 + "\",\"quantity\":" + quantity + "}"));
    }

    @Test
    void piecesCannotBeFractionalAndOtherDepartmentsAreRejected() throws Exception {
        mvc.perform(post(path()).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"itm8\":\"" + CARROT + "\",\"quantity\":2.5}")).andExpect(status().isBadRequest());
        mvc.perform(post(path()).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"itm8\":\"0000000000999\",\"quantity\":1}")).andExpect(status().isNotFound());
        mvc.perform(post(path()).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"itm8\":\"" + CARROT + "\",\"quantity\":-1}")).andExpect(status().isBadRequest());
    }

    private String kind(String name, int shelfLife) {
        String id = java.util.UUID.randomUUID().toString();
        jdbc.update("""
                insert into produce_kinds (id, name, name_key, category, core, shelf_life_days, created_at)
                values (?::uuid, ?, ?, 'VEGETABLE', true, ?, now())""", id, name, ReportText.normalize(name),
                shelfLife);
        return id;
    }

    private void product(String imported, String itm8, String name, String stock, String kindId) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, stock, purchase_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '14 01 01', ?::numeric, 1, true, ?::uuid, ?::uuid)""",
                store, itm8, ean(itm8), name, stock, imported, imported);
        jdbc.update("""
                insert into produce_kind_names (name_key, sample_name, kind_id, created_at)
                values (?, ?, ?::uuid, now())
                on conflict (name_key) do update set kind_id = excluded.kind_id""",
                ReportText.normalize(name), name, kindId);
    }

    /** Waga, ułamki w sprzedaży: towar na wagę; koszt 4 zł za jednostkę. */
    private void sale(LocalDate day, String itm8, String quantity) {
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, ?, ?::numeric, 4 * ?::numeric, 6 * ?::numeric, 0, 1, ?::uuid)""",
                store, day, itm8, ean(itm8), quantity, quantity, quantity, salesImport);
    }

    private void receipt(LocalDate day, String supplierItm8, String ean, String name, String quantity, String value) {
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', ?, ?::timestamp, 1, ?::numeric, 0, ?::uuid, ?::uuid) returning id""",
                String.class, store, "PZ" + supplierItm8, day.toString(), value, documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, name, nomenclature_code, quantity,
                    purchase_value)
                values (?::uuid, 1, ?, ?, ?, '140101', ?::numeric, ?::numeric)""",
                document, supplierItm8, ean, name, quantity, value);
    }

    /** EAN wagowy z poprawną długością. */
    private static String ean(String itm8) {
        return "2190" + itm8.substring(10) + "000000";
    }

    private String path() {
        return "/api/stores/" + store + "/produce-orders/recount";
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String created = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(created, "$.id");
    }
}
