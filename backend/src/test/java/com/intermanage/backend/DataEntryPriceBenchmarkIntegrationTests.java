package com.intermanage.backend;

import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Mediany ceny zakupu w podrodzinach: oznaczenie nowych artykułów dużo tańszych od podobnych. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class DataEntryPriceBenchmarkIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private final AtomicInteger itm8 = new AtomicInteger(600);
    private String productImport;

    @Test
    void medianPerUnitInEachSubfamilyWithEnoughArticles() throws Exception {
        Cookie owner = login();
        String store = createStore(owner);
        productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'BAZA.xlsx', now(), 1, 1, 0, 0, 0) returning id""", String.class, store);
        // Ciastka na wagę opakowania: 200 g za 2 zł = 10 zł/kg; mediana z 10, 12, 15, 20, 30 = 15 zł/kg.
        product(store, "01 01 01", "kg", "0.2", "2.00");
        product(store, "01 01 01", "kg", "0.5", "6.00");
        product(store, "01 01 01", "A.Wa", "1", "15.00");
        product(store, "01 01 01", "kg", "0.1", "2.00");
        product(store, "01 01 01", "kg", "0.25", "7.50");
        // Bez wagi przy kg i nieaktywny nie liczą się.
        product(store, "01 01 01", "kg", null, "0.10");
        jdbc.update("update products set active = false where store_id = ?::uuid and purchase_price = 7.5", store);
        product(store, "01 01 01", "kg", "0.5", "15.00");
        // Sztuki osobno, a podrodzina z mniej niż 5 artykułami bez mediany.
        for (String price : new String[] {"1.00", "2.00", "3.00", "4.00", "5.00"}) {
            product(store, "01 01 01", "szt.", "1", price);
        }
        product(store, "01 01 02", "szt.", "1", "1.00");

        mvc.perform(get("/api/stores/" + store + "/data-entry/price-benchmarks").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.unit == 'kg')].subfamilyCode").value("010101"))
                .andExpect(jsonPath("$[?(@.unit == 'kg')].articles").value(5))
                .andExpect(jsonPath("$[?(@.unit == 'kg')].median").value(contains(closeTo(15.0, 0.001))))
                .andExpect(jsonPath("$[?(@.unit == 'szt.')].median").value(contains(closeTo(3.0, 0.001))));
    }

    private void product(String store, String nomenclature, String unit, String netContent, String purchase) {
        String code = String.format("%013d", itm8.incrementAndGet());
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, 'ART', ?, ?, ?::numeric, ?::numeric, true, ?::uuid, ?::uuid)""",
                store, code, "59" + code.substring(2), nomenclature, unit, netContent, purchase, productImport,
                productImport);
    }

    private String createStore(Cookie owner) throws Exception {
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
