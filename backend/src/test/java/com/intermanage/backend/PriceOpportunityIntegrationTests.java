package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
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
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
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
import com.intermanage.backend.pricecheck.component.PriceOpportunityModel;
import com.intermanage.backend.pricecheck.entity.PriceOpportunityConfidence;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Okazje cenowe: mocny artykuł (stała sprzedaż poza promocją) z dowodami podwyżki (inny sklep sprzedaje drożej, nasza
 * podwyżka nie obniżyła sprzedaży) i tańszym zakupem w innym sklepie; tańsza dostawa sprzed wielu tygodni to nie
 * okazja. Uzasadnienie AI powstaje raz dla tych samych faktów.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PriceOpportunityIntegrationTests {

    private static final String COFFEE = "0000000000501";
    private static final String COFFEE_EAN = "5900000000505";
    private static final String MILK = "0000000000502";
    private static final String MILK_EAN = "5900000000512";
    private static final String JUICE = "0000000000503";
    private static final String JUICE_EAN = "5900000000529";
    private static final String CHOCOLATE = "0000000000504";
    private static final String CHOCOLATE_EAN = "5900000000536";
    private static final int DAYS = 400;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    PriceOpportunityModel model;

    private final LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
    private Cookie owner;
    private String ours;
    private String theirs;
    private int nextNumber = 700000;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        ours = createStore();
        theirs = createStore();
    }

    @Test
    void findsStrongArticlesToRaiseOrBuyCheaperAndExplainsThemOnce() throws Exception {
        product(ours, COFFEE, COFFEE_EAN, "KAWA MIELONA 500G", "18.99");
        product(theirs, COFFEE, COFFEE_EAN, "KAWA MIELONA 500G", "19.99");
        product(ours, MILK, MILK_EAN, "MLEKO 2% 1L", "3.49");
        product(theirs, MILK, MILK_EAN, "MLEKO 2% 1L", "3.29");
        // Codziennie 5 szt. kawy u nas, 4 szt. w drugim sklepie (drożej), mleko 20 szt.
        sales(ours, COFFEE, 5, "18.99", "14.00");
        sales(theirs, COFFEE, 4, "19.99", "13.00");
        sales(ours, MILK, 20, "3.49", "2.60");
        sales(theirs, MILK, 20, "3.29", "2.50");
        // Nasza podwyżka kawy z 17,49 na 18,99 sześć miesięcy temu, sprzedaż bez zmian.
        LocalDate lastFullEnd = today.withDayOfMonth(1);
        for (int i = 1; i <= 13; i++) {
            LocalDate month = lastFullEnd.minusMonths(i);
            monthPrice(ours, COFFEE, month, i > 6 ? "17.49" : "18.99");
            monthPrice(ours, JUICE, month, i > 6 ? "4.49" : "4.99");
        }
        // Odwrotnie sok: po podwyżce z 4,49 na 4,99 sprzedaż spadła z 6 do 3 szt. dziennie, a drugi sklep sprzedaje
        // po 4,49 4 szt. dziennie przy podobnym obrocie.
        product(ours, JUICE, JUICE_EAN, "SOK JABLKOWY 1L", "4.99");
        product(theirs, JUICE, JUICE_EAN, "SOK JABLKOWY 1L", "4.49");
        LocalDate raised = lastFullEnd.minusMonths(6);
        sales(ours, JUICE, day -> day.isBefore(raised) ? 6 : 3, day -> day.isBefore(raised) ? "4.49" : "4.99",
                "2.80");
        sales(theirs, JUICE, 4, "4.49", "2.80");
        delivery(ours, 3, JUICE, JUICE_EAN, "20", "56.00", "SOKI", "900");
        delivery(theirs, 4, JUICE, JUICE_EAN, "20", "56.00", "SOKI", "900");
        // Czekolada: drugi sklep zwykle płaci 5,00 zł, raz 3,50 zł: to jednorazowa okazja, nie tańszy zakup.
        product(ours, CHOCOLATE, CHOCOLATE_EAN, "CZEKOLADA MLECZNA 100G", "7.99");
        product(theirs, CHOCOLATE, CHOCOLATE_EAN, "CZEKOLADA MLECZNA 100G", "7.99");
        sales(ours, CHOCOLATE, 4, "7.99", "5.00");
        sales(theirs, CHOCOLATE, 4, "7.99", "5.00");
        delivery(ours, 4, CHOCOLATE, CHOCOLATE_EAN, "20", "100.00", "SLODYCZE", "950");
        for (int daysAgo : new int[] {60, 40, 20}) {
            delivery(theirs, daysAgo, CHOCOLATE, CHOCOLATE_EAN, "20", "100.00", "SLODYCZE", "950");
        }
        delivery(theirs, 6, CHOCOLATE, CHOCOLATE_EAN, "20", "70.00", "SLODYCZE", "950");

        // Kawa: my 14,20 zł u dostawcy 700, drugi sklep 12,90 zł u dostawcy 701 tydzień temu.
        delivery(ours, 3, COFFEE, COFFEE_EAN, "20", "284.00", "HURTOWNIA A", "700");
        delivery(theirs, 7, COFFEE, COFFEE_EAN, "20", "258.00", "HURTOWNIA B", "701");
        // Mleko: drugi sklep kupił taniej 80 dni temu, a dziś płaci tyle co my, czyli to inflacja, nie okazja.
        delivery(ours, 2, MILK, MILK_EAN, "100", "260.00", "MLECZARNIA", "800");
        delivery(theirs, 80, MILK, MILK_EAN, "100", "220.00", "MLECZARNIA", "800");
        delivery(theirs, 5, MILK, MILK_EAN, "100", "262.00", "MLECZARNIA", "800");

        String url = "/api/stores/" + ours + "/reports/price-opportunities";
        String json = mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strongCount").value(4))
                .andExpect(jsonPath("$.stores[0].id").value(ours))
                .andExpect(jsonPath("$.rows.length()").value(3))
                .andExpect(jsonPath("$.rows[0].itm8").value(COFFEE))
                .andExpect(jsonPath("$.rows[0].strength.regularShare").value(100.0))
                .andExpect(jsonPath("$.rows[0].strength.rank").value(2))
                .andExpect(jsonPath("$.rows[0].raise.price").value(18.99))
                .andExpect(jsonPath("$.rows[0].raise.suggestedPrice").value(19.99))
                .andExpect(jsonPath("$.rows[0].raise.evidence[0]").value("MARKET"))
                .andExpect(jsonPath("$.rows[0].raise.evidence[1]").value("HISTORY"))
                .andExpect(jsonPath("$.rows[0].raise.confidence").value("HIGH"))
                .andExpect(jsonPath("$.rows[0].raise.stores[0].storeId").value(theirs))
                .andExpect(jsonPath("$.rows[0].raise.stores[0].price").value(19.99))
                .andExpect(jsonPath("$.rows[0].raise.history.held").value(true))
                .andExpect(jsonPath("$.rows[0].raise.history.priceBefore").value(17.49))
                .andExpect(jsonPath("$.rows[0].purchase.ours.price").value(14.20))
                .andExpect(jsonPath("$.rows[0].purchase.ours.supplierCode").value("700"))
                .andExpect(jsonPath("$.rows[0].purchase.ours.quantity").value(20))
                .andExpect(jsonPath("$.rows[0].purchase.offer.storeId").value(theirs))
                .andExpect(jsonPath("$.rows[0].purchase.offer.supplierCode").value("701"))
                .andExpect(jsonPath("$.rows[0].purchase.offer.price").value(12.90))
                .andExpect(jsonPath("$.rows[0].purchase.offer.documentId").isNotEmpty())
                .andExpect(jsonPath("$.rows[0].purchase.offer.oneOff").isEmpty())
                .andExpect(jsonPath("$.rows[0].purchase.sameSupplier").value(false))
                .andExpect(jsonPath("$.rows[0].purchase.oneOff").value(false))
                .andExpect(jsonPath("$.rows[0].purchase.deliveries.length()").value(2))
                .andExpect(jsonPath("$.rows[0].note").isEmpty())
                .andExpect(jsonPath("$.rows[0].lower").isEmpty())
                // Czekolada: jednorazowa okazja w osobnej kategorii, z dostawami do porównania.
                .andExpect(jsonPath("$.rows[1].itm8").value(CHOCOLATE))
                .andExpect(jsonPath("$.rows[1].purchase.oneOff").value(true))
                .andExpect(jsonPath("$.rows[1].purchase.offer.oneOff").value("PRICE"))
                .andExpect(jsonPath("$.rows[1].purchase.offer.price").value(3.50))
                .andExpect(jsonPath("$.rows[1].purchase.confidence").value("LOW"))
                .andExpect(jsonPath("$.rows[1].purchase.deliveries.length()").value(5))
                // Sok: cena odstrasza klientów, obniżka do ceny drugiego sklepu zwraca marżę.
                .andExpect(jsonPath("$.rows[2].itm8").value(JUICE))
                .andExpect(jsonPath("$.rows[2].raise").isEmpty())
                .andExpect(jsonPath("$.rows[2].lower.price").value(4.99))
                .andExpect(jsonPath("$.rows[2].lower.suggestedPrice").value(4.49))
                .andExpect(jsonPath("$.rows[2].lower.evidence[0]").value("LOST_SALES"))
                .andExpect(jsonPath("$.rows[2].lower.evidence[1]").value("CHEAPER_SELLS_MORE"))
                .andExpect(jsonPath("$.rows[2].lower.confidence").value("HIGH"))
                .andExpect(jsonPath("$.rows[2].lower.history.held").value(false))
                .andReturn().getResponse().getContentAsString();
        double juiceGain = JsonPath.read(json, "$.rows[2].lower.monthlyGain");
        double expected = JsonPath.read(json, "$.rows[2].lower.quantityExpected");
        double now = JsonPath.read(json, "$.rows[2].lower.quantityNow");
        assertThat(juiceGain).isPositive();
        assertThat(expected).isGreaterThan(now * 1.8);
        // Zysk: sprzedaż poza promocją × 1 zł netto + sprzedaż × 1,30 zł taniej.
        BigDecimal months = BigDecimal.valueOf(90).divide(new BigDecimal("30.4375"), java.math.MathContext.DECIMAL64);
        BigDecimal perMonth = BigDecimal.valueOf(5 * 90).divide(months, java.math.MathContext.DECIMAL64);
        BigDecimal purchaseGain = perMonth.multiply(new BigDecimal("1.30")).setScale(2, RoundingMode.HALF_UP);
        assertThat(new BigDecimal(JsonPath.read(json, "$.rows[0].purchase.monthlyGain").toString()))
                .isEqualByComparingTo(purchaseGain);

        // Nomenklatura spoza artykułu: pusty raport.
        mvc.perform(get(url + "?nomenclatures=01").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(0));
        mvc.perform(get(url + "?days=30").cookie(owner)).andExpect(status().isBadRequest());

        // Uzasadnienie: jedno zapytanie do modelu, potem z bazy.
        when(model.available()).thenReturn(true);
        when(model.explain(anyList())).thenAnswer(call -> {
            List<String> facts = call.getArgument(0);
            assertThat(facts.getFirst()).contains("KAWA MIELONA 500G", "PODWYŻKA 18,99 → 19,99 zł",
                    "nasza podwyżka", "ZAKUP nasz ostatni 14,20 zł");
            List<PriceOpportunityModel.Answer> answers = new ArrayList<>();
            facts.forEach(fact -> answers.add(new PriceOpportunityModel.Answer(
                    "Drugi sklep sprzedaje po 19,99 zł prawie tyle samo.", null, PriceOpportunityConfidence.HIGH)));
            return answers;
        });
        String notes = url + "/notes";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(notes).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"itm8s\":[\"" + COFFEE + "\",\"" + MILK + "\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].itm8").value(COFFEE))
                    .andExpect(jsonPath("$[0].note.why").value("Drugi sklep sprzedaje po 19,99 zł prawie tyle samo."))
                    .andExpect(jsonPath("$[0].note.confidence").value("HIGH"));
        }
        verify(model, times(1)).explain(anyList());
        mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAvailable").value(true))
                .andExpect(jsonPath("$.rows[0].note.why").value("Drugi sklep sprzedaje po 19,99 zł prawie tyle samo."));
    }

    private void product(String store, String itm8, String ean, String name, String salePrice) {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '05 01 01', 'szt.', 1, 1, ?::numeric, true, ?::uuid, ?::uuid)""",
                store, itm8, ean, name, salePrice, productImport, productImport);
    }

    private void sales(String store, String itm8, int quantity, String price, String unitCost) {
        sales(store, itm8, day -> quantity, day -> price, unitCost);
    }

    /** Sprzedaż codziennie przez {@link #DAYS} dni do wczoraj, ilość i cena zależnie od dnia, VAT 23%. */
    private void sales(String store, String itm8, Function<LocalDate, Integer> quantityOf,
            Function<LocalDate, String> priceOf, String unitCost) {
        String importId = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), ?::date, ?::date, 1, 1, 0, 0) returning id""",
                String.class, store, today.minusDays(DAYS), today.minusDays(1));
        List<Object[]> rows = new ArrayList<>();
        for (int day = 1; day <= DAYS; day++) {
            LocalDate date = today.minusDays(day);
            int quantity = quantityOf.apply(date);
            BigDecimal gross = new BigDecimal(priceOf.apply(date)).multiply(BigDecimal.valueOf(quantity));
            BigDecimal net = gross.divide(new BigDecimal("1.23"), 2, RoundingMode.HALF_UP);
            BigDecimal cost = new BigDecimal(unitCost).multiply(BigDecimal.valueOf(quantity));
            rows.add(new Object[] {store, date, itm8, itm8, quantity, cost, gross, gross.subtract(net),
                    net.subtract(cost), importId});
        }
        jdbc.batchUpdate("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid)""", rows);
    }

    private void monthPrice(String store, String itm8, LocalDate month, String price) {
        jdbc.update("""
                insert into sales_month_prices (store_id, itm8, month, price, sale_days)
                values (?::uuid, ?, ?, ?::double precision, 28)
                on conflict (store_id, month, itm8) do update set price = excluded.price""",
                store, itm8, month, price);
    }

    private void delivery(String store, int daysAgo, String itm8, String ean, String quantity, String value,
            String supplier, String supplierCode) {
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', ?::timestamp, ?::date, ?::date, 1, 1, 1, 0, 0) returning id""",
                String.class, store, today + " 08:00", today.minusDays(200), today);
        String id = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, supplier_code, supplier_name,
                    line_count, purchase_value, sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', ?, ?::timestamp, ?, ?, 1, ?::numeric, 0, ?::uuid, ?::uuid)
                returning id""",
                String.class, store, String.valueOf(nextNumber++), today.minusDays(daysAgo) + " 10:00", supplierCode,
                supplier, value, documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, supplier_code, supplier_name,
                    quantity, purchase_value)
                values (?::uuid, 1, ?, ?, ?, ?, ?::numeric, ?::numeric)""",
                id, itm8, ean, supplierCode, supplier, quantity, value);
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
