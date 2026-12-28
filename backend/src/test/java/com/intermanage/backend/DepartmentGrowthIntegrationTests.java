package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.sales.component.DepartmentGrowthModel;
import com.intermanage.backend.sales.entity.GrowthConfidence;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Działy na tle sklepu: dział z nowym artykułem rośnie ponad sklep, dział z brakiem towaru zostaje w tyle, a drugi
 * sklep pokazuje, czy ma to samo i czego u nas nie ma. Wyjaśnienie AI powstaje raz dla tych samych faktów.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class DepartmentGrowthIntegrationTests {

    private static final String MILK = "0000000000601";
    private static final String COFFEE = "0000000000602";
    private static final String CAPSULES = "0000000000603";
    private static final String JUICE = "0000000000604";
    private static final String CHIPS = "0000000000605";
    private static final int DAYS = 28;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    DepartmentGrowthModel model;

    private final LocalDate to = LocalDate.now(ZoneId.of("Europe/Warsaw")).minusDays(1);
    private final LocalDate from = to.minusDays(DAYS - 1);
    private Cookie owner;

    @Test
    void findsDepartmentsApartFromStoreAndExplainsThemOnce() throws Exception {
        owner = login();
        String ours = createStore();
        String theirs = createStore();
        for (String store : List.of(ours, theirs)) {
            product(store, MILK, "5900000000611", "MLEKO", "12 01 01");
            product(store, COFFEE, "5900000000628", "KAWA MIELONA", "05 01 01");
            product(store, JUICE, "5900000000642", "SOK", "14 01 01");
            sales(store, MILK, 100, 100, "10.00", 0);
            sales(store, COFFEE, 10, 10, "20.00", 0);
        }
        // Kapsułki tylko u nas i dopiero w tym roku, sok u nas bez sprzedaży przez 10 ostatnich dni.
        product(ours, CAPSULES, "5900000000635", "KAWA KAPSULKI", "05 01 02");
        sales(ours, CAPSULES, 0, 10, "20.00", 0);
        sales(ours, JUICE, 40, 40, "10.00", 10);
        sales(theirs, JUICE, 40, 40, "10.00", 0);
        product(theirs, CHIPS, "5900000000659", "CHIPSY", "14 01 02");
        sales(theirs, CHIPS, 5, 5, "10.00", 0);

        String periods = "?previousFrom=" + from.minusDays(364) + "&previousTo=" + to.minusDays(364) + "&currentFrom="
                + from + "&currentTo=" + to;
        String url = "/api/stores/" + ours + "/reports/department-growth";
        String json = mvc.perform(get(url + periods).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problem").isEmpty())
                .andExpect(jsonPath("$.stores[0].id").value(ours))
                // 44 800 zł → 46 400 zł.
                .andExpect(jsonPath("$.stores[0].growth").value(3.6))
                .andExpect(jsonPath("$.stores[1].growth").value(0.0))
                .andExpect(jsonPath("$.departments.length()").value(3))
                .andExpect(jsonPath("$.departments[0].code").value("05"))
                .andExpect(jsonPath("$.departments[0].status").value("ABOVE"))
                .andExpect(jsonPath("$.departments[0].growth").value(100.0))
                .andExpect(jsonPath("$.departments[0].difference").value(96.4))
                .andExpect(jsonPath("$.departments[0].causes[0].kind").value("NEW_ARTICLES"))
                .andExpect(jsonPath("$.departments[0].causes[0].value").value(5600.0))
                .andExpect(jsonPath("$.departments[0].articles.length()").value(1))
                .andExpect(jsonPath("$.departments[0].articles[0].itm8").value(CAPSULES))
                .andExpect(jsonPath("$.departments[0].articles[0].stores[0].presence").value("NOT_SOLD"))
                .andExpect(jsonPath("$.departments[0].stores[0].verdict").value("NORMAL"))
                .andExpect(jsonPath("$.departments[0].candidates.length()").value(0))
                .andExpect(jsonPath("$.departments[1].code").value("12"))
                .andExpect(jsonPath("$.departments[1].status").value("WITHIN"))
                .andExpect(jsonPath("$.departments[1].articles.length()").value(0))
                .andExpect(jsonPath("$.departments[2].code").value("14"))
                .andExpect(jsonPath("$.departments[2].status").value("BELOW"))
                .andExpect(jsonPath("$.departments[2].causes.length()").value(1))
                .andExpect(jsonPath("$.departments[2].causes[0].kind").value("STOCK_GAPS"))
                .andExpect(jsonPath("$.departments[2].causes[0].value").value(-4400.0))
                .andExpect(jsonPath("$.departments[2].excess").value(-4400.0))
                .andExpect(jsonPath("$.departments[2].articles[0].currentGap").value(10))
                .andExpect(jsonPath("$.departments[2].articles[0].stores[0].presence").value("SOLD"))
                .andExpect(jsonPath("$.departments[2].candidates.length()").value(1))
                .andExpect(jsonPath("$.departments[2].candidates[0].itm8").value(CHIPS))
                .andExpect(jsonPath("$.departments[2].candidates[0].storeId").value(theirs))
                .andExpect(jsonPath("$.departments[2].note").isEmpty())
                .andReturn().getResponse().getContentAsString();
        List<Number> excess = JsonPath.read(json, "$.departments[*].excess");
        assertThat(excess.stream().mapToDouble(Number::doubleValue).sum()).isBetween(-0.05, 0.05);

        // Okres, którego sprzedaż nie obejmuje: powód zamiast fałszywych spadków.
        mvc.perform(get(url + "?previousFrom=" + from.minusDays(400) + "&previousTo=" + to.minusDays(364)
                        + "&currentFrom=" + from + "&currentTo=" + to).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problem").isNotEmpty())
                .andExpect(jsonPath("$.departments.length()").value(0));
        mvc.perform(get(url + "?previousFrom=" + from + "&previousTo=" + to + "&currentFrom=" + from + "&currentTo="
                + to).cookie(owner)).andExpect(status().isBadRequest());

        // Wyjaśnienia: jedno zapytanie na oba działy, dział, który nie odstaje, bez wyjaśnienia, potem z bazy.
        when(model.available()).thenReturn(true);
        // Odpowiedź bez wyjaśnienia to błąd do ponowienia, a nie pusta lista.
        when(model.explain(anyString(), anyList())).thenReturn(java.util.Collections.singletonList(null));
        mvc.perform(post(url + "/notes" + periods).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"05\"]}"))
                .andExpect(status().isServiceUnavailable());
        when(model.explain(anyString(), anyList())).thenAnswer(call -> {
            List<String> facts = call.getArgument(1);
            assertThat((String) call.getArgument(0)).contains("+3,6%");
            assertThat(facts).hasSize(2);
            assertThat(facts.get(0)).contains("NADWYŻKA 05", "nowe artykuły +5600 zł", "KAWA KAPSULKI",
                    "nie sprzedaje");
            assertThat(facts.get(1)).contains("STRATA 14", "braki towaru -4400 zł", "teraz 10 dni bez sprzedaży",
                    "CHIPSY");
            return facts.stream().map(fact -> new DepartmentGrowthModel.Answer("Nowe kapsułki dały cały wzrost.",
                    "Drugi sklep ich nie ma.", List.of("Wprowadź kapsułki.", "Zostaw ekspozycję."), null,
                    GrowthConfidence.HIGH)).toList();
        });
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(url + "/notes" + periods).cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"05\",\"12\",\"14\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].code").value("05"))
                    .andExpect(jsonPath("$[0].note.why").value("Nowe kapsułki dały cały wzrost."))
                    .andExpect(jsonPath("$[0].note.actions.length()").value(2));
        }
        verify(model, times(2)).explain(anyString(), anyList());
        mvc.perform(get(url + periods).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.departments[0].note.otherStores").value("Drugi sklep ich nie ma."))
                .andExpect(jsonPath("$.departments[1].note").isEmpty());
    }

    private void product(String store, String itm8, String ean, String name, String nomenclature) {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, 'szt.', 1, 1, 10, true, ?::uuid, ?::uuid)""",
                store, itm8, ean, name, nomenclature, productImport, productImport);
    }

    /** Sprzedaż w obu okresach co dzień; {@code missingDays} ostatnich dni aktualnego okresu bez sprzedaży. */
    private void sales(String store, String itm8, int before, int now, String price, int missingDays) {
        String importId = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), ?::date, ?::date, 1, 1, 0, 0) returning id""",
                String.class, store, from.minusDays(364), to);
        List<Object[]> rows = new ArrayList<>();
        Map.of(from.minusDays(364), before, from, now).forEach((start, quantity) -> {
            int days = start.equals(from) ? DAYS - missingDays : DAYS;
            for (int day = 0; day < days && quantity > 0; day++) {
                BigDecimal gross = new BigDecimal(price).multiply(BigDecimal.valueOf(quantity));
                BigDecimal net = gross.divide(new BigDecimal("1.23"), 2, RoundingMode.HALF_UP);
                BigDecimal cost = net.multiply(new BigDecimal("0.75")).setScale(2, RoundingMode.HALF_UP);
                rows.add(new Object[] {store, start.plusDays(day), itm8, itm8, quantity, cost, gross,
                        gross.subtract(net), net.subtract(cost), importId});
            }
        });
        jdbc.batchUpdate("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid)""", rows);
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
