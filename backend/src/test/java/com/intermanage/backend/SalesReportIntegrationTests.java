package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.product.repository.ArticleMergeRepository;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class SalesReportIntegrationTests {

    /** Poprzedni okres 29-30.09, aktualny 1-2.10.2026. */
    private static final String PERIODS = "previousFrom=2026-09-29&previousTo=2026-09-30"
            + "&currentFrom=2026-10-01&currentTo=2026-10-02";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    ArticleMergeRepository merges;

    @Test
    void comparesTwoPeriodsDownTheNomenclatureTree() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 3, 3, 0, 0, 0) returning id""", String.class, storeId);
        String bread = insertProduct(storeId, productImport, "PIECZYWO WASA", "01 01 01");
        String light = insertProduct(storeId, productImport, "PIECZYWO LEKKIE", "01 01 02");
        String ham = insertProduct(storeId, productImport, "SZYNKA", "02 01 01");
        // Nazwy ma tylko część nomenklatury: rejon 02 i podrodzina 010102 pokażą sam kod.
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 3, 3, 0, 0) returning id""", String.class, storeId);
        String region = insertNomenclature(storeId, nomenclatureImport, "01", null, "01_DELIKATESY");
        String family = insertNomenclature(storeId, nomenclatureImport, "0101", region, "PIECZYWO CHRUPKIE");
        insertNomenclature(storeId, nomenclatureImport, "010101", family, "PIECZYWO TWARDE");

        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-09-01',
                    date '2026-10-02', 7, 7, 0, 0) returning id""", String.class, storeId);
        insertSale(storeId, salesImport, "2026-09-15", bread, "590001", "9", "18", "48.6", "3.6", "27");
        insertSale(storeId, salesImport, "2026-09-30", bread, "590001", "1", "2", "5.4", "0.4", "3");
        insertSale(storeId, salesImport, "2026-10-01", bread, "590001", "2", "4", "10.8", "0.8", "6");
        // Ten sam artykuł pod drugim EAN-em liczy się razem z pierwszym.
        insertSale(storeId, salesImport, "2026-10-02", bread, "590002", "1", "2", "5.4", "0.4", "3");
        insertSale(storeId, salesImport, "2026-10-01", light, "590003", "1", "1", "2.16", "0.16", "1");
        insertSale(storeId, salesImport, "2026-09-29", ham, "590004", "3", "3", "6.48", "0.48", "3");
        // Artykułu nie ma w kartotece, więc nie ma też nomenklatury.
        insertSale(storeId, salesImport, "2026-10-02", "0000099999999", null, "1", "1", "1.08", "0.08", "0");

        mvc.perform(get(reportsUrl(storeId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstSaleDate").value("2026-09-15"))
                .andExpect(jsonPath("$.lastSaleDate").value("2026-10-02"))
                .andExpect(jsonPath("$.lastReportGeneratedAt").value("2026-10-03T07:15:00"));

        compare(owner, storeId, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("REGION"))
                .andExpect(jsonPath("$.rows.length()").value(3))
                .andExpect(jsonPath("$.rows[0].code").value("01"))
                .andExpect(jsonPath("$.rows[0].name").value("01_DELIKATESY"))
                .andExpect(jsonPath("$.rows[0].previous.quantity").value(1.0))
                .andExpect(jsonPath("$.rows[0].current.quantity").value(4.0))
                .andExpect(jsonPath("$.rows[0].current.costValue").value(7.0))
                .andExpect(jsonPath("$.rows[0].current.saleValueGross").value(18.36))
                .andExpect(jsonPath("$.rows[0].current.saleValueNet").value(17.0))
                .andExpect(jsonPath("$.rows[0].current.marginValue").value(10.0))
                .andExpect(jsonPath("$.rows[1].code").value("02"))
                .andExpect(jsonPath("$.rows[1].name").value(nullValue()))
                .andExpect(jsonPath("$.rows[1].previous.saleValueGross").value(6.48))
                .andExpect(jsonPath("$.rows[1].current.saleValueGross").value(0))
                // Sprzedaż bez nomenklatury na końcu, z pustym kodem.
                .andExpect(jsonPath("$.rows[2].code").value(""))
                .andExpect(jsonPath("$.rows[2].current.saleValueGross").value(1.08))
                .andExpect(jsonPath("$.previousTotal.saleValueGross").value(11.88))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(19.44))
                .andExpect(jsonPath("$.currentTotal.marginValue").value(10.0));

        compare(owner, storeId, "01")
                .andExpect(jsonPath("$.level").value("FAMILY"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value("0101"))
                .andExpect(jsonPath("$.rows[0].name").value("PIECZYWO CHRUPKIE"));
        compare(owner, storeId, "0101")
                .andExpect(jsonPath("$.level").value("SUBFAMILY"))
                .andExpect(jsonPath("$.rows[0].code").value("010101"))
                .andExpect(jsonPath("$.rows[0].name").value("PIECZYWO TWARDE"))
                .andExpect(jsonPath("$.rows[1].code").value("010102"))
                .andExpect(jsonPath("$.rows[1].name").value(nullValue()));
        compare(owner, storeId, "010101")
                .andExpect(jsonPath("$.level").value("PRODUCT"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value(bread))
                .andExpect(jsonPath("$.rows[0].name").value("PIECZYWO WASA"))
                .andExpect(jsonPath("$.rows[0].previous.quantity").value(1.0))
                .andExpect(jsonPath("$.rows[0].current.quantity").value(3.0))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(16.2));
        mvc.perform(get(comparisonUrl(storeId) + "&unassigned=true").cookie(owner))
                .andExpect(jsonPath("$.level").value("PRODUCT"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value("0000099999999"))
                .andExpect(jsonPath("$.rows[0].name").value(nullValue()));

        // Filtr nomenklatury: tylko wybrane pozycje (dowolnego poziomu), bez sprzedaży bez nomenklatury.
        mvc.perform(get(comparisonUrl(storeId) + "&nomenclatures=010102").cookie(owner))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value("01"))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(2.16));
        mvc.perform(get(comparisonUrl(storeId) + "&nomenclatures=010101&nomenclatures=02").cookie(owner))
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.previousTotal.saleValueGross").value(11.88))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(16.2));
        mvc.perform(get(comparisonUrl(storeId) + "&nomenclatures=1").cookie(owner))
                .andExpect(status().isBadRequest());

        mvc.perform(get(reportsUrl(storeId) + "/nomenclatures").cookie(owner))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[1].code").value("0101"))
                .andExpect(jsonPath("$[1].level").value("FAMILY"));

        // Wykres: każdy dzień okresu, dni bez sprzedaży z zerami, artykuł ze wszystkich EAN-ów.
        mvc.perform(get(historyUrl(storeId) + "&itm8=" + bread).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(4))
                .andExpect(jsonPath("$.days[0].date").value("2026-09-29"))
                .andExpect(jsonPath("$.days[0].figures.quantity").value(0))
                .andExpect(jsonPath("$.days[3].figures.quantity").value(1.0))
                .andExpect(jsonPath("$.total.quantity").value(4.0));
        mvc.perform(get(historyUrl(storeId) + "&parent=01&nomenclatures=010102").cookie(owner))
                .andExpect(jsonPath("$.days[2].figures.saleValueGross").value(2.16))
                .andExpect(jsonPath("$.total.saleValueGross").value(2.16));
        mvc.perform(get(historyUrl(storeId)).cookie(owner))
                .andExpect(jsonPath("$.total.saleValueGross").value(31.32));
        mvc.perform(get(historyUrl(storeId) + "&unassigned=true").cookie(owner))
                .andExpect(jsonPath("$.total.saleValueGross").value(1.08));

        jdbc.update("update products set stock = 12.5, rotation = 3, supplier = 'WASA', vat_code = 2 where itm8 = ?",
                bread);
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + bread).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("PIECZYWO WASA"))
                .andExpect(jsonPath("$.stock").value(12.5))
                .andExpect(jsonPath("$.rotation").value(3))
                .andExpect(jsonPath("$.supplier").value("WASA"))
                .andExpect(jsonPath("$.vatPercent").value(8))
                .andExpect(jsonPath("$.nomenclaturePath.length()").value(3))
                .andExpect(jsonPath("$.nomenclaturePath[0].name").value("01_DELIKATESY"))
                .andExpect(jsonPath("$.nomenclaturePath[2].code").value("010101"));
        mvc.perform(get(reportsUrl(storeId) + "/articles/0000099999999").cookie(owner))
                .andExpect(status().isNotFound());

        // Zły kod nomenklatury, odwrócone daty i okres dłuższy niż 5 lat.
        compare(owner, storeId, "1").andExpect(status().isBadRequest());
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison?previousFrom=2026-09-30&previousTo=2026-09-29"
                        + "&currentFrom=2026-10-01&currentTo=2026-10-02").cookie(owner))
                .andExpect(status().isBadRequest());
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison?previousFrom=2019-01-01&previousTo=2025-01-01"
                        + "&currentFrom=2026-10-01&currentTo=2026-10-02").cookie(owner))
                .andExpect(status().isBadRequest());
    }

    @Test
    void marksArticlesThatWereInLeafletInEitherPeriod() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        String inLeaflet = insertProduct(storeId, productImport, "KAWA MIELONA", "01 01 01");
        String plain = insertProduct(storeId, productImport, "HERBATA", "01 01 01");
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-09-01',
                    date '2026-10-02', 2, 2, 0, 0) returning id""", String.class, storeId);
        insertSale(storeId, salesImport, "2026-10-01", inLeaflet, null, "5", "10", "27", "2", "15");
        insertSale(storeId, salesImport, "2026-09-29", plain, null, "1", "2", "5.4", "0.4", "3");

        // MEA po ITM8 równoległym w aktualnym okresie, druga po EAN-ie w okresie porównania, trzecia poza okresami.
        String current = insertMea("2026-09-30", "2026-10-06", "GAZETKA 40");
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, parallel_itm8, name)
                values (?::uuid, 1, '61999001', ?, 'KAWA')""", current, inLeaflet.replaceFirst("^0+", ""));
        String previous = insertMea("2026-09-20", "2026-09-29", "GAZETKA 39");
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, ean, name)
                values (?::uuid, 1, '61999002', ?, 'KAWA')""", previous, "59" + inLeaflet.substring(2));
        String later = insertMea("2026-11-01", "2026-11-07", "GAZETKA 45");
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, parallel_itm8, name)
                values (?::uuid, 1, '61999003', ?, 'KAWA')""", later, inLeaflet.replaceFirst("^0+", ""));

        mvc.perform(get(comparisonUrl(storeId) + "&parent=010101").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].code").value(inLeaflet))
                .andExpect(jsonPath("$.rows[1].code").value(plain))
                .andExpect(jsonPath("$.rows[%d].leaflets.length()".formatted(0)).value(2))
                .andExpect(jsonPath("$.rows[%d].leaflets[0].title".formatted(0))
                        .value("GAZETKA 39"))
                .andExpect(jsonPath("$.rows[%d].leaflets[0].previous".formatted(0))
                        .value(true))
                .andExpect(jsonPath("$.rows[%d].leaflets[0].current".formatted(0))
                        .value(false))
                .andExpect(jsonPath("$.rows[%d].leaflets[1].title".formatted(0))
                        .value("GAZETKA 40"))
                .andExpect(jsonPath("$.rows[%d].leaflets[1].current".formatted(0))
                        .value(true))
                .andExpect(jsonPath("$.rows[%d].leaflets.length()".formatted(1)).value(0));
        // Sprzedaż z dni promocji: kawa w MEA 1.10, herbata 29.09 bez promocji.
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison/promotions?" + PERIODS).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentSaleValueGross").value(27.0))
                .andExpect(jsonPath("$.currentArticles").value(1))
                .andExpect(jsonPath("$.previousSaleValueGross").value(0))
                .andExpect(jsonPath("$.previousArticles").value(0));
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison/promotions?" + PERIODS + "&nomenclatures=02")
                        .cookie(owner))
                .andExpect(jsonPath("$.currentSaleValueGross").value(0));
        // Wiersze tylko z dni promocji albo bez nich: kawa sprzedała się tylko w MEA, herbata bez promocji.
        mvc.perform(get(comparisonUrl(storeId) + "&parent=010101&scope=PROMOTION").cookie(owner))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value(inLeaflet))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(27.0));
        mvc.perform(get(comparisonUrl(storeId) + "&parent=010101&scope=REGULAR").cookie(owner))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value(plain))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(0));
        mvc.perform(get(comparisonUrl(storeId) + "&parent=&scope=PROMOTION").cookie(owner))
                .andExpect(jsonPath("$.rows[0].code").value("01"))
                .andExpect(jsonPath("$.rows[0].current.saleValueGross").value(27.0))
                .andExpect(jsonPath("$.rows[0].previous.saleValueGross").value(0));
        // Wydruk: do rejonów, z rozwiniętą podrodziną aż do artykułów.
        mvc.perform(post(reportsUrl(storeId) + "/sales-comparison/pdf").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"previousFrom":"2026-09-29","previousTo":"2026-09-30","currentFrom":"2026-10-01",
                                 "currentTo":"2026-10-02","previousLabel":"Rok temu","depth":"REGION",
                                 "expanded":["01","0101","010101"],"scope":"REGULAR","change":"ALL","gross":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"));
        // Nomenklatura nie dostaje gazetek.
        mvc.perform(get(comparisonUrl(storeId) + "&parent=").cookie(owner))
                .andExpect(jsonPath("$.rows[0].leaflets.length()").value(0));
    }

    private String insertMea(String from, String to, String title) {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999));
        return jdbc.queryForObject("""
                insert into mea_documents (number, title, promo_from, promo_to, file_path, line_count, fetched_at,
                    attempts)
                values (?, ?, ?::date, ?::date, 'x.xls', 1, now(), 1) returning id""", String.class, number, title,
                from, to);
    }

    @Test
    void monthlySumsGiveSameTotalsAsDailySales() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        String bread = insertProduct(storeId, productImport, "PIECZYWO WASA", "01 01 01");
        String ham = insertProduct(storeId, productImport, "SZYNKA", "02 01 01");
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-07-31',
                    date '2026-10-02', 7, 7, 0, 0) returning id""", String.class, storeId);
        // Sprzedaż na brzegach miesięcy: 31.07, 1.08, 14.08, 15.08, 31.08, 1.09 (dwa EAN-y), 30.09, 2.10.
        String[][] days = {{"2026-07-31", "1"}, {"2026-08-01", "2"}, {"2026-08-14", "4"}, {"2026-08-15", "8"},
                {"2026-08-31", "16"}, {"2026-09-30", "64"}, {"2026-10-02", "128"}};
        for (String[] day : days) {
            insertSale(storeId, salesImport, day[0], bread, "590001", day[1], "0", day[1], "0", "0");
        }
        // Dwa wiersze jednego dnia (dwa EAN-y) jednym poleceniem, jak paczka z importu.
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, date '2026-09-01', ?, '590001', 32, 0, 32, 0, 0, ?::uuid),
                       (?::uuid, date '2026-09-01', ?, '590099', 1000, 0, 1000, 0, 0, ?::uuid)""",
                storeId, bread, salesImport, storeId, ham, salesImport);

        // Wyzwalacz dopisał sumy miesięcy.
        assertThat(jdbc.queryForObject("""
                select sale_value_gross from sales_monthly
                where store_id = ?::uuid and month = date '2026-08-01' and itm8 = ?""",
                BigDecimal.class, storeId, bread)).isEqualByComparingTo("30");

        // 15.08-30.09 (niepełny sierpień + pełny wrzesień) z 1.08-14.08 (sam niepełny miesiąc).
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison").cookie(owner)
                        .param("previousFrom", "2026-08-01").param("previousTo", "2026-08-14")
                        .param("currentFrom", "2026-08-15").param("currentTo", "2026-09-30").param("parent", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousTotal.saleValueGross").value(6))
                .andExpect(jsonPath("$.currentTotal.saleValueGross").value(8 + 16 + 32 + 64 + 1000));
        // Okresy nachodzące na siebie: 31.07-2.10 i pełny sierpień; rozwinięty rejon czyta tylko swoje artykuły.
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison").cookie(owner)
                        .param("previousFrom", "2026-08-01").param("previousTo", "2026-08-31")
                        .param("currentFrom", "2026-07-31").param("currentTo", "2026-10-02").param("parent", "01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].previous.saleValueGross").value(30))
                .andExpect(jsonPath("$.rows[0].current.saleValueGross").value(255));
        // Artykuły podrodziny i podsumowanie okresu z tymi samymi sumami.
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison").cookie(owner)
                        .param("previousFrom", "2026-08-01").param("previousTo", "2026-08-31")
                        .param("currentFrom", "2026-07-31").param("currentTo", "2026-10-02").param("parent", "010101"))
                .andExpect(jsonPath("$.rows[0].current.quantity").value(255));
        mvc.perform(get(reportsUrl(storeId) + "/period-summary").cookie(owner)
                        .param("from", "2026-08-02").param("to", "2026-09-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[?(@.kind == 'REGION' && @.code == '01')].figures.saleValueGross")
                        .value(hasItem(124.0)));
    }

    @Test
    void declineFilterKeepsArticlesThatFellEvenWhenTheirGroupGrew() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        String falling = insertProduct(storeId, productImport, "PIECZYWO WASA", "01 01 01");
        String rising = insertProduct(storeId, productImport, "CHLEB TOSTOWY", "01 01 01");
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-10-01',
                    date '2026-10-02', 4, 4, 0, 0) returning id""", String.class, storeId);
        insertSale(storeId, salesImport, "2026-10-01", falling, "590001", "10", "0", "10", "0", "0");
        insertSale(storeId, salesImport, "2026-10-02", falling, "590001", "4", "0", "4", "0", "0");
        insertSale(storeId, salesImport, "2026-10-01", rising, "590002", "5", "0", "5", "0", "0");
        insertSale(storeId, salesImport, "2026-10-02", rising, "590002", "50", "0", "50", "0", "0");

        // Rejon wzrósł (15 -> 54), ale ma artykuł ze spadkiem: zostaje z sumą samego tego artykułu.
        for (String parent : new String[] {"", "01", "0101"}) {
            mvc.perform(get(reportsUrl(storeId) + "/sales-comparison").cookie(owner)
                            .param("previousFrom", "2026-10-01").param("previousTo", "2026-10-01")
                            .param("currentFrom", "2026-10-02").param("currentTo", "2026-10-02")
                            .param("parent", parent).param("change", "DECLINE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.rows.length()").value(1))
                    .andExpect(jsonPath("$.rows[0].previous.saleValueGross").value(10))
                    .andExpect(jsonPath("$.rows[0].current.saleValueGross").value(4))
                    .andExpect(jsonPath("$.currentTotal.saleValueGross").value(4));
        }
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison").cookie(owner)
                        .param("previousFrom", "2026-10-01").param("previousTo", "2026-10-01")
                        .param("currentFrom", "2026-10-02").param("currentTo", "2026-10-02")
                        .param("parent", "010101").param("change", "DECLINE"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value(falling));
        mvc.perform(get(reportsUrl(storeId) + "/sales-comparison").cookie(owner)
                        .param("previousFrom", "2026-10-01").param("previousTo", "2026-10-01")
                        .param("currentFrom", "2026-10-02").param("currentTo", "2026-10-02")
                        .param("parent", "010101").param("change", "GROWTH"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value(rising));
    }

    @Test
    void articleDeliveriesIncludeLocalItm8FromOutsideCatalogByEan() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        String article = insertProduct(storeId, productImport, "NAPOJ MLECZNY", "01 01 01");
        String other = insertProduct(storeId, productImport, "INNY ARTYKUL", "01 01 01");
        String ean = jdbc.queryForObject("select ean from products where store_id = ?::uuid and itm8 = ?",
                String.class, storeId, article);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 3, 3, 3, 0, 0) returning id""", String.class, storeId);
        String own = insertDocument(storeId, documentImport, "PZ", "1000100", "2026-09-10 10:00");
        insertDeliveryLine(own, 1, article, "2", "8");
        // Lokalny ITM8 dostawcy spoza kartoteki, EAN z zerem wiodącym: dostawa tego artykułu.
        String local = insertDocument(storeId, documentImport, "PZ", "1000200", "2026-09-20 10:00");
        insertDeliveryLine(local, 1, "0000099042090", "4", "12");
        jdbc.update("update document_lines set ean = ? where document_id = ?::uuid", "0" + ean, local);
        // Ten sam EAN przy ITM8 z kartoteki (kod przeniesiony): dostawa tamtego artykułu, nie tego.
        String moved = insertDocument(storeId, documentImport, "PZ", "1000300", "2026-09-25 10:00");
        insertDeliveryLine(moved, 1, other, "5", "20");
        jdbc.update("update document_lines set ean = ? where document_id = ?::uuid", ean, moved);

        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/deliveries").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].documentId").value(local))
                .andExpect(jsonPath("$[0].purchasePrice").value(3.0))
                .andExpect(jsonPath("$[1].documentId").value(own))
                .andExpect(jsonPath("$[0].previousPurchasePrice").value(4.0))
                .andExpect(jsonPath("$[1].previousPurchasePrice").doesNotExist());

        // Strona karty: po jednej, sortowanie po cenie rosnąco, cena poprzedniej dostawy zostaje z kolejności w czasie.
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/deliveries/page").cookie(owner)
                        .param("sort", "price").param("direction", "asc").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].documentId").value(local))
                .andExpect(jsonPath("$.items[0].previousPurchasePrice").value(4.0));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/deliveries/page").cookie(owner)
                        .param("sort", "price").param("direction", "asc").param("limit", "1").param("offset", "1"))
                .andExpect(jsonPath("$.items[0].documentId").value(own));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/deliveries/page").cookie(owner)
                        .param("query", "10001"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].documentId").value(own));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/protocols/page").cookie(owner)
                        .param("query", "likw"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // Bez kodu stawki w kartotece VAT idzie z ostatniego dokumentu artykułu.
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article).cookie(owner))
                .andExpect(jsonPath("$.vatPercent").doesNotExist());
        jdbc.update("update document_lines set vat_rate = 5 where document_id = ?::uuid", own);
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article).cookie(owner))
                .andExpect(jsonPath("$.vatPercent").value(5));
    }

    @Test
    void listsDeliveriesOfBulkArticleWithShortEanAndLocalItm8() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        String article = insertProduct(storeId, productImport, "PIETRUSZKA KORZEN LUZ", "14 01 01");
        jdbc.update("update products set ean = '0000000219394' where store_id = ?::uuid and itm8 = ?",
                storeId, article);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 2, 2, 2, 0, 0) returning id""", String.class, storeId);
        // Towar luzem ma w kartotece krótki kod, a dostawca przywozi go pod lokalnym ITM8.
        String local = insertDocument(storeId, documentImport, "PZ", "1000100", "2026-09-20 10:00");
        insertDeliveryLine(local, 1, "0000099014271", "5", "20");
        jdbc.update("update document_lines set ean = '0000000219394' where document_id = ?::uuid", local);
        // EAN z samych zer to brak kodu, nie artykuł z pustym kodem.
        String withoutCode = insertProduct(storeId, productImport, "STOJAK", "14 01 01");
        jdbc.update("update products set ean = '0000000000000' where store_id = ?::uuid and itm8 = ?",
                storeId, withoutCode);
        String noCode = insertDocument(storeId, documentImport, "PZ", "1000200", "2026-09-21 10:00");
        insertDeliveryLine(noCode, 1, "0000099000001", "3", "9");
        jdbc.update("update document_lines set ean = '0000000000000' where document_id = ?::uuid", noCode);

        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/deliveries").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(local));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + withoutCode + "/deliveries").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void marksDeliveryOfMeaPromoItm8AsLeaflet() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        String article = insertProduct(storeId, productImport, "SER CAMEMBERT 240G", "26 01 01");
        jdbc.update("update products set ean = '3410280010564' where store_id = ?::uuid and itm8 = ?",
                storeId, article);
        // Formularz MEA (wspólny dla sieci): towar na gazetkę ma własny ITM8 promocyjny.
        String number = String.valueOf(90000 + (int) (Math.random() * 9999));
        String promoItm8 = String.valueOf(61000000 + (int) (Math.random() * 999999));
        String mea = jdbc.queryForObject("""
                insert into mea_documents (number, title, promo_from, promo_to, reservation_from, reservation_to,
                    dispatch_1, file_path, line_count, fetched_at, attempts)
                values (?, 'MEA FRANCJA T51', date '2026-12-17', date '2026-12-23', date '2026-11-13',
                    date '2026-11-17', date '2026-12-14', 'x.xls', 1, now(), 1) returning id""", String.class,
                number);
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, ean, name)
                values (?::uuid, 1, ?, '3410280010564', 'SER CAMEMBERT')""", mea, promoItm8);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-12-20 08:00:00', date '2026-01-01',
                    date '2026-12-19', 2, 2, 2, 0, 0) returning id""", String.class, storeId);
        String padded = "0".repeat(13 - promoItm8.length()) + promoItm8;
        String forLeaflet = insertDocument(storeId, documentImport, "PZ", "1000300", "2026-12-14 10:00");
        insertDeliveryLine(forLeaflet, 1, padded, "30", "180.90");
        // Ten sam ITM8 poza okresem MEA to nie dostawa na gazetkę.
        String outside = insertDocument(storeId, documentImport, "PZ", "1000400", "2026-03-02 10:00");
        insertDeliveryLine(outside, 1, padded, "30", "180.90");
        jdbc.update("update document_lines set ean = '3410280010564' where document_id in (?::uuid, ?::uuid)",
                forLeaflet, outside);

        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/deliveries").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].documentId").value(forLeaflet))
                .andExpect(jsonPath("$[0].meaCodes[0]").value(number))
                .andExpect(jsonPath("$[0].mea[0].title").value("MEA FRANCJA T51"))
                .andExpect(jsonPath("$[0].mea[0].promoFrom").value("2026-12-17"))
                .andExpect(jsonPath("$[1].documentId").value(outside))
                .andExpect(jsonPath("$[1].meaCodes.length()").value(0));
    }

    @Test
    void articleDeletedInCatalogBecomesPartOfArticleThatGotItsEanAsMultiCode() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String oldReport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'stary.xlsx', timestamp '2026-09-01 06:00', 1, 1, 0, 0, 0) returning id""",
                String.class, storeId);
        String newReport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'nowy.xlsx', timestamp '2026-10-03 06:00', 1, 1, 0, 0, 0) returning id""",
                String.class, storeId);
        // Mleko pod lokalnym ITM8 usunięte w Mercalys (nie ma go w nowym raporcie), a jego EAN przeszedł na mleko
        // z centrali jako multikod.
        String old = insertProduct(storeId, oldReport, "MLEKO UHT 3.2  1L", "01 01 01");
        String main = insertProduct(storeId, newReport, "MLEKO UHT 3,2% 1L", "01 01 01");
        String oldEan = jdbc.queryForObject("select ean from products where store_id = ?::uuid and itm8 = ?",
                String.class, storeId, old);
        String codes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows)
                values (?::uuid, 'Multikody.xlsx', 2) returning id""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, first_import_id, last_import_id)
                values (?::uuid, ?, ?, false, ?::uuid, ?::uuid)""", storeId, main, oldEan, codes, codes);
        refreshMerges(storeId);

        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-09-29',
                    date '2026-10-02', 2, 2, 0, 0) returning id""", String.class, storeId);
        insertSale(storeId, salesImport, "2026-09-29", old, oldEan, "4", "8", "14", "1", "5");
        insertSale(storeId, salesImport, "2026-10-01", main, oldEan, "3", "6", "10.5", "0.5", "4");
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 2, 2, 2, 0, 0) returning id""", String.class, storeId);
        String delivery = insertDocument(storeId, documentImport, "PZ", "1000100", "2026-09-20 10:00");
        insertDeliveryLine(delivery, 1, old, "12", "24");
        String liquidation = insertDocument(storeId, documentImport, "PL", "PL01", "2026-09-30 10:00");
        insertDeliveryLine(liquidation, 1, old, "1", "-2");

        mvc.perform(get(historyUrl(storeId) + "&itm8=" + main).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.quantity").value(7.0))
                .andExpect(jsonPath("$.lossValue").value(2.0));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + main + "/deliveries").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(delivery));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + main + "/protocols").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(liquidation));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + main).cookie(owner))
                .andExpect(jsonPath("$.mergedArticles.length()").value(1))
                .andExpect(jsonPath("$.mergedArticles[0].itm8").value(old))
                .andExpect(jsonPath("$.mergedArticles[0].ean").value(oldEan.replaceFirst("^0+", "")))
                .andExpect(jsonPath("$.mergedInto").value(nullValue()));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + old).cookie(owner))
                .andExpect(jsonPath("$.mergedArticles.length()").value(0))
                .andExpect(jsonPath("$.mergedInto.itm8").value(main));

        // Kod przestał obowiązywać w nowszych multikodach: połączenie się kończy (znacznik), karta wraca do swojego.
        jdbc.update("update product_codes set current = false where store_id = ?::uuid", storeId);
        refreshMerges(storeId);
        assertThat(jdbc.queryForObject("""
                select count(*) from article_merges where store_id = ?::uuid and ended_at is not null""",
                Integer.class, storeId)).isEqualTo(1);
        mvc.perform(get(historyUrl(storeId) + "&itm8=" + main).cookie(owner))
                .andExpect(jsonPath("$.total.quantity").value(3.0));
    }

    private void refreshMerges(String storeId) {
        transaction.executeWithoutResult(status -> merges.refresh(UUID.fromString(storeId)));
    }

    /**
     * 10023, 0000099044893: papierosy usunięte w Mercalys (EAN multikodem innego artykułu), a zwolniony kod dostał
     * napój energetyczny. Dostawa napoju pod tym kodem nie jest dostawą papierosów, przed wejściem napoju do kartoteki
     * (obcy EAN) i po nim, a historia papierosów zostaje przy artykule głównym, choć kod jest znowu w kartotece.
     */
    @Test
    void reusedItm8StartsNewHistoryAndKeepsOldOneWithMergedArticle() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String first = productReport(storeId, "2026-11-19 06:48");
        String lastOld = productReport(storeId, "2026-12-02 12:57");
        String latest = productReport(storeId, "2026-12-03 06:28");
        String main = insertProduct(storeId, latest, "PAPIEROSY KS", "01 01 01");
        String reused = insertProduct(storeId, first, "PAPIEROSY", "01 01 01");
        jdbc.update("update products set last_seen_import_id = ?::uuid where store_id = ?::uuid and itm8 = ?",
                lastOld, storeId, reused);
        String oldEan = jdbc.queryForObject("select ean from products where store_id = ?::uuid and itm8 = ?",
                String.class, storeId, reused);
        jdbc.update("""
                insert into product_eans (product_id, ean, first_seen_import_id, last_seen_import_id)
                select id, ean, ?::uuid, ?::uuid from products where store_id = ?::uuid and itm8 = ?""",
                first, lastOld, storeId, reused);
        String codes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows)
                values (?::uuid, 'Multikody.xlsx', 2) returning id""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, first_import_id, last_import_id)
                values (?::uuid, ?, ?, false, ?::uuid, ?::uuid)""", storeId, main, oldEan, codes, codes);
        String drinkEan = "5904988312955";

        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-12-03 08:00:00', date '2026-11-01',
                    date '2026-12-02', 3, 3, 3, 0, 0) returning id""", String.class, storeId);
        String oldDelivery = insertDocument(storeId, documentImport, "PZ", "1100001", "2026-11-18 00:00");
        insertLine(oldDelivery, 1, reused, oldEan, "60", "900");
        String drinkDelivery = insertDocument(storeId, documentImport, "PZ", "1137600", "2026-12-02 00:00");
        insertLine(drinkDelivery, 1, reused, drinkEan, "24", "76.56");
        String liquidation = insertDocument(storeId, documentImport, "PL", "PL01", "2026-12-02 14:11");
        insertLine(liquidation, 1, reused, oldEan, "1", "-15");
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-12-03 07:15:00', date '2026-11-25',
                    date '2026-12-02', 2, 2, 0, 0) returning id""", String.class, storeId);
        insertSale(storeId, salesImport, "2026-11-25", reused, oldEan, "4", "60", "80", "15", "5");
        insertSale(storeId, salesImport, "2026-12-02", reused, drinkEan, "2", "6.38", "10", "1.87", "1.75");
        String history = reportsUrl(storeId) + "/sales-history?from=2026-11-01&to=2026-12-05&itm8=";

        // Napoju nie ma jeszcze w kartotece: jego linie mają obcy EAN od dnia, w którym papierosy były ostatni raz.
        refreshMerges(storeId);
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + main + "/deliveries").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(oldDelivery));
        mvc.perform(get(history + main).cookie(owner))
                .andExpect(jsonPath("$.total.quantity").value(4.0))
                .andExpect(jsonPath("$.lossValue").value(15.0));

        // Napój w kartotece pod tym samym kodem: nowe wcielenie, połączenie papierosów zostaje.
        jdbc.update("""
                update products set ean = ?, name = 'NAPOJ ENERGETYCZNY 500ML', last_seen_import_id = ?::uuid
                where store_id = ?::uuid and itm8 = ?""", drinkEan, latest, storeId, reused);
        jdbc.update("""
                insert into product_eans (product_id, ean, first_seen_import_id, last_seen_import_id)
                select id, ?, ?::uuid, ?::uuid from products where store_id = ?::uuid and itm8 = ?""",
                drinkEan, latest, latest, storeId, reused);
        refreshMerges(storeId);
        assertThat(jdbc.queryForObject("""
                select count(*) from article_merges where store_id = ?::uuid and ended_at is null""",
                Integer.class, storeId)).isEqualTo(1);
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + main + "/deliveries").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(oldDelivery));
        mvc.perform(get(history + main).cookie(owner))
                .andExpect(jsonPath("$.total.quantity").value(4.0))
                .andExpect(jsonPath("$.lossValue").value(15.0));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + main).cookie(owner))
                .andExpect(jsonPath("$.mergedArticles.length()").value(1))
                .andExpect(jsonPath("$.mergedArticles[0].itm8").value(reused))
                .andExpect(jsonPath("$.mergedArticles[0].name").value("PAPIEROSY"));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + reused).cookie(owner))
                .andExpect(jsonPath("$.mergedInto").value(nullValue()));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + reused + "/deliveries").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(drinkDelivery));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + reused + "/protocols").cookie(owner))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(history + reused).cookie(owner))
                .andExpect(jsonPath("$.total.quantity").value(2.0));
    }

    private String productReport(String storeId, String generatedAt) {
        return jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'kartoteka.xlsx', ?::timestamp, 1, 1, 0, 0, 0) returning id""",
                String.class, storeId, generatedAt);
    }

    private void insertLine(String documentId, int lineNumber, String itm8, String ean, String quantity,
            String value) {
        insertDeliveryLine(documentId, lineNumber, itm8, quantity, value);
        jdbc.update("update document_lines set ean = ? where document_id = ?::uuid and line_number = ?", ean,
                documentId, lineNumber);
    }

    @Test
    void listsArticleProtocolsWithoutDeliveriesAndCorrections() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        String article = insertProduct(storeId, productImport, "KETCHUP PIKANTNY", "01 01 01");
        String ean = jdbc.queryForObject("select ean from products where store_id = ?::uuid and itm8 = ?",
                String.class, storeId, article);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 7, 7, 7, 0, 0) returning id""", String.class, storeId);
        insertDeliveryLine(insertDocument(storeId, documentImport, "PZ", "1000100", "2026-09-05 10:00"),
                1, article, "10", "40");
        insertDeliveryLine(insertDocument(storeId, documentImport, "WZ", "WZ01", "2026-09-06 10:00"),
                1, article, "-1", "-4");
        insertDeliveryLine(insertDocument(storeId, documentImport, "PK", "PK01", "2026-09-07 10:00"),
                1, article, "1", "4");
        insertDeliveryLine(insertDocument(storeId, documentImport, "PL", "PL01", "2026-09-10 10:00"),
                1, article, "3", "-12");
        // Lokalny ITM8 spoza kartoteki należy do artykułu po EAN-ie, jak w dostawach.
        String transfer = insertDocument(storeId, documentImport, "MM", "MM01", "2026-09-12 10:00");
        insertDeliveryLine(transfer, 1, "0000099042090", "2", "-8");
        jdbc.update("update document_lines set ean = ? where document_id = ?::uuid", ean, transfer);
        String gratis = insertDocument(storeId, documentImport, "PPP", "PPP01", "2026-09-14 10:00");
        insertDeliveryLine(gratis, 1, article, "6", "0");
        String cancelled = insertDocument(storeId, documentImport, "PPP", "PPP02", "2026-09-16 10:00");
        insertDeliveryLine(cancelled, 1, article, "-1", "0");
        String supplier = jdbc.queryForObject("insert into suppliers (store_id, name) values (?::uuid, 'WASA') returning id",
                String.class, storeId);
        jdbc.update("insert into document_gratis (document_id, supplier_id, kind) values (?::uuid, ?::uuid, 'TRADE')",
                gratis, supplier);
        jdbc.update("""
                insert into document_gratis (document_id, supplier_id, kind, deleted_at)
                values (?::uuid, ?::uuid, 'TRADE', now())""", cancelled, supplier);

        mvc.perform(get(reportsUrl(storeId) + "/articles/" + article + "/protocols").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].documentId").value(cancelled))
                .andExpect(jsonPath("$[0].label").value("Przeniesienie stanów"))
                .andExpect(jsonPath("$[0].gratis").value(false))
                .andExpect(jsonPath("$[0].quantity").value(-1.0))
                .andExpect(jsonPath("$[1].documentId").value(gratis))
                .andExpect(jsonPath("$[1].documentType").value("PPP"))
                .andExpect(jsonPath("$[1].label").value("Gratis"))
                .andExpect(jsonPath("$[1].gratis").value(true))
                .andExpect(jsonPath("$[1].quantity").value(6.0))
                .andExpect(jsonPath("$[2].label").value("Ruch międzymagazynowy"))
                .andExpect(jsonPath("$[2].quantity").value(2.0))
                .andExpect(jsonPath("$[3].label").value("Likwidacja"))
                .andExpect(jsonPath("$[3].documentNumber").value("PL01"));
    }

    @Test
    void listsArticleDeliveriesNewestFirst() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 4, 4, 3, 0, 0) returning id""", String.class, storeId);
        String itm8 = "0000000123456";
        String older = insertDocument(storeId, documentImport, "PZ", "999300", "2026-09-10 10:00");
        insertDeliveryLine(older, 1, itm8, "10", "40");
        String newer = insertDocument(storeId, documentImport, "PZ", "1000100", "2026-09-20 10:00");
        // Dwie linie artykułu w jednym przyjęciu są sumowane, cena = wartość / ilość.
        insertDeliveryLine(newer, 1, itm8, "4", "18");
        insertDeliveryLine(newer, 2, itm8, "2", "9");
        // Linia z ilością 0 (np. nic nie przyjechało) nie jest dostawą.
        String empty = insertDocument(storeId, documentImport, "PZ", "1000200", "2026-09-25 10:00");
        insertDeliveryLine(empty, 1, itm8, "0", "0");

        mvc.perform(get(reportsUrl(storeId) + "/articles/" + itm8 + "/deliveries").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].documentId").value(newer))
                .andExpect(jsonPath("$[0].documentNumber").value("1000100"))
                .andExpect(jsonPath("$[0].supplierName").value("WASA"))
                .andExpect(jsonPath("$[0].quantity").value(6.0))
                .andExpect(jsonPath("$[0].purchasePrice").value(4.5))
                .andExpect(jsonPath("$[0].purchaseValue").value(27.0))
                .andExpect(jsonPath("$[1].documentId").value(older))
                .andExpect(jsonPath("$[1].purchasePrice").value(4.0))
                .andExpect(jsonPath("$[1].corrected").value(false))
                .andExpect(jsonPath("$[1].originalPurchasePrice").doesNotExist());

        // Korekta od dostawcy przypięta do przyjęcia (obniżka ceny): cena po korekcie, z bonu obok.
        String correction = insertDocument(storeId, documentImport, "WZ", "WZ01", "2026-09-22 10:00");
        insertDeliveryLine(correction, 1, itm8, "0", "-3");
        jdbc.update("""
                insert into delivery_corrections (id, delivery_id, correction_id, linked_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", newer, correction);
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + itm8 + "/deliveries").cookie(owner))
                .andExpect(jsonPath("$[0].corrected").value(true))
                .andExpect(jsonPath("$[0].quantity").value(6.0))
                .andExpect(jsonPath("$[0].purchaseValue").value(24.0))
                .andExpect(jsonPath("$[0].purchasePrice").value(4.0))
                .andExpect(jsonPath("$[0].originalPurchasePrice").value(4.5))
                .andExpect(jsonPath("$[0].originalPurchaseValue").value(27.0))
                .andExpect(jsonPath("$[1].corrected").value(false));

        // Korekta błędu sklepu na 0 zł zamienia artykuł w przyjęciu: zamieniony ma tam ilość 0 po korekcie, a ten,
        // który naprawdę przyjechał, ma dostawę, choć w samym przyjęciu go nie ma.
        String swapped = "0000000654321";
        String swap = insertDocument(storeId, documentImport, "PK", "PK01", "2026-09-12 10:00");
        insertDeliveryLine(swap, 1, itm8, "-10", "0");
        insertDeliveryLine(swap, 2, swapped, "10", "0");
        jdbc.update("""
                insert into delivery_corrections (id, delivery_id, correction_id, linked_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", older, swap);
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + swapped + "/deliveries").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(older))
                .andExpect(jsonPath("$[0].supplierName").value("WASA"))
                .andExpect(jsonPath("$[0].corrected").value(true))
                .andExpect(jsonPath("$[0].quantity").value(10.0))
                .andExpect(jsonPath("$[0].originalQuantity").value(0));
        mvc.perform(get(reportsUrl(storeId) + "/articles/" + itm8 + "/deliveries").cookie(owner))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].documentId").value(older))
                .andExpect(jsonPath("$[1].quantity").value(0))
                .andExpect(jsonPath("$[1].originalQuantity").value(10.0));
        jdbc.update("update delivery_corrections set unlinked_at = now() where correction_id = ?::uuid", swap);

        // Straty na wykresie: likwidacje w wartości zakupu netto (w raporcie z minusem), artykułu i grupy.
        String loss = insertDocument(storeId, documentImport, "PL", "PL01", "2026-09-21 10:00");
        insertDeliveryLine(loss, 1, itm8, "-2", "-8");
        String lossHistory = reportsUrl(storeId) + "/sales-history?from=2026-09-20&to=2026-09-22";
        mvc.perform(get(lossHistory + "&itm8=" + itm8).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lossValue").value(8.0))
                .andExpect(jsonPath("$.days[0].lossValue").value(0))
                .andExpect(jsonPath("$.days[1].lossValue").value(8.0));
        mvc.perform(get(lossHistory).cookie(owner))
                .andExpect(jsonPath("$.lossValue").value(8.0));
        // Artykułu nie ma w kartotece, a linia nie ma nomenklatury: strata jest „bez nomenklatury”.
        mvc.perform(get(lossHistory + "&unassigned=true").cookie(owner))
                .andExpect(jsonPath("$.lossValue").value(8.0));
        mvc.perform(get(lossHistory + "&parent=01").cookie(owner))
                .andExpect(jsonPath("$.lossValue").value(0));
    }

    @Test
    void deliCostsReplaceFifoWithRepresentationProtocols() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        String salad = insertProduct(storeId, productImport, "SAŁATKA JARZYNOWA", "36 01 01");
        String bread = insertProduct(storeId, productImport, "PIECZYWO WASA", "01 01 01");
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 1, 1, 0, 0) returning id""", String.class, storeId);
        insertNomenclature(storeId, nomenclatureImport, "36", null, "36_GARMAZ");
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-09-01',
                    date '2026-10-02', 3, 3, 0, 0) returning id""", String.class, storeId);
        insertSale(storeId, salesImport, "2026-09-30", salad, "590001", "2", "8", "21.6", "1.6", "5");
        insertSale(storeId, salesImport, "2026-10-01", salad, "590001", "5", "20", "54", "4", "30");
        // Sprzedaż spoza garmażu nie wchodzi do raportu.
        insertSale(storeId, salesImport, "2026-10-01", bread, "590002", "1", "1", "10.8", "0.8", "9");

        // Protokoły reprezentacji to wydania z magazynu: wartość zakupu z minusem.
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 3, 3, 3, 0, 0) returning id""", String.class, storeId);
        insertDocument(storeId, documentImport, "RWREP", "RWREP01", "2026-09-29 10:00", "-6");
        insertDocument(storeId, documentImport, "RWREP", "RWREP02", "2026-10-02 23:30", "-12.5");
        insertDocument(storeId, documentImport, "PL", "PL01", "2026-10-01 10:00", "-100");

        mvc.perform(get(reportsUrl(storeId) + "/deli-costs").cookie(owner))
                .andExpect(jsonPath("$.documentsReportGeneratedAt").value("2026-10-03T08:00:00"))
                .andExpect(jsonPath("$.costsCoveredUntil").value("2026-10-02"));

        String deliUrl = reportsUrl(storeId) + "/deli-comparison?" + PERIODS;
        mvc.perform(get(deliUrl).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("REGION"))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value("36"))
                .andExpect(jsonPath("$.rows[0].name").value("36_GARMAZ"))
                .andExpect(jsonPath("$.rows[0].previous.costValue").value(6.0))
                .andExpect(jsonPath("$.rows[0].previous.saleValueNet").value(20.0))
                .andExpect(jsonPath("$.rows[0].previous.marginValue").value(14.0))
                .andExpect(jsonPath("$.rows[0].current.costValue").value(12.5))
                .andExpect(jsonPath("$.rows[0].current.saleValueGross").value(54.0))
                .andExpect(jsonPath("$.rows[0].current.marginValue").value(37.5))
                .andExpect(jsonPath("$.currentTotal.costValue").value(12.5))
                .andExpect(jsonPath("$.currentTotal.quantity").value(5.0));
        // Niżej kosztu nie da się przypisać: koszt i marża puste.
        mvc.perform(get(deliUrl + "&parent=36").cookie(owner))
                .andExpect(jsonPath("$.level").value("FAMILY"))
                .andExpect(jsonPath("$.rows[0].code").value("3601"))
                .andExpect(jsonPath("$.rows[0].current.costValue").value(nullValue()))
                .andExpect(jsonPath("$.rows[0].current.marginValue").value(nullValue()))
                .andExpect(jsonPath("$.rows[0].current.saleValueGross").value(54.0));
        mvc.perform(get(deliUrl + "&parent=01").cookie(owner)).andExpect(status().isBadRequest());

        mvc.perform(get(reportsUrl(storeId) + "/deli-history?from=2026-09-29&to=2026-10-02").cookie(owner))
                .andExpect(jsonPath("$.days.length()").value(4))
                .andExpect(jsonPath("$.days[0].figures.costValue").value(6.0))
                .andExpect(jsonPath("$.days[0].figures.marginValue").value(-6.0))
                .andExpect(jsonPath("$.days[3].figures.costValue").value(12.5))
                .andExpect(jsonPath("$.total.costValue").value(18.5))
                .andExpect(jsonPath("$.total.saleValueNet").value(70.0));
        mvc.perform(get(reportsUrl(storeId) + "/deli-history?from=2026-09-29&to=2026-10-02&itm8=" + salad)
                        .cookie(owner))
                .andExpect(jsonPath("$.total.costValue").value(nullValue()))
                .andExpect(jsonPath("$.total.quantity").value(7.0));
    }

    private void insertDocument(String storeId, String importId, String type, String number, String date,
            String purchaseValue) {
        jdbc.update("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, 1, ?, 0, ?::uuid, ?::uuid)""",
                storeId, type, number, date, new BigDecimal(purchaseValue), importId, importId);
    }

    private String insertDocument(String storeId, String importId, String type, String number, String date) {
        return jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                String.class, storeId, type, number, date, importId, importId);
    }

    private void insertDeliveryLine(String documentId, int lineNumber, String itm8, String quantity, String value) {
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, quantity, purchase_price, purchase_value,
                    supplier_code, supplier_name)
                values (?::uuid, ?, ?, ?, ?, ?, '501', 'WASA')""",
                documentId, lineNumber, itm8, new BigDecimal(quantity),
                new BigDecimal(quantity).signum() == 0 ? BigDecimal.ZERO
                        : new BigDecimal(value).divide(new BigDecimal(quantity)).abs(),
                new BigDecimal(value));
    }

    @Test
    void comparesCurrentPeriodWithOtherStore() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String otherId = createStore(owner);
        String ours = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        String theirs = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, otherId);
        String bread = insertProduct(storeId, ours, "PIECZYWO WASA", "01 01 01");
        // Ten sam ITM8 w drugim sklepie i artykuł, którego nasz sklep nie sprzedaje.
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, '5900000000001', 'PIECZYWO WASA', '01 01 01', 'szt.', 1, 1, 9.99, true,
                    ?::uuid, ?::uuid)""", otherId, bread, theirs, theirs);
        String onlyTheirs = insertProduct(otherId, theirs, "PIECZYWO LEKKIE", "01 01 01");

        String ourSales = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-09-29',
                    date '2026-10-02', 2, 2, 0, 0) returning id""", String.class, storeId);
        String theirSales = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-09-29',
                    date '2026-10-02', 3, 3, 0, 0) returning id""", String.class, otherId);
        insertSale(storeId, ourSales, "2026-09-30", bread, "590001", "1", "2", "5.4", "0.4", "3");
        insertSale(storeId, ourSales, "2026-10-01", bread, "590001", "2", "4", "10.8", "0.8", "6");
        // Poprzedni okres drugiego sklepu się nie liczy.
        insertSale(otherId, theirSales, "2026-09-30", bread, "590001", "7", "14", "37.8", "2.8", "21");
        insertSale(otherId, theirSales, "2026-10-01", bread, "590001", "3", "6", "16.2", "1.2", "9");
        insertSale(otherId, theirSales, "2026-10-02", onlyTheirs, "590003", "4", "4", "8.64", "0.64", "4");

        mvc.perform(get(comparisonUrl(storeId) + "&parent=&compareStore=" + otherId).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].code").value("01"))
                .andExpect(jsonPath("$.rows[0].previous.quantity").value(1.0))
                .andExpect(jsonPath("$.rows[0].current.quantity").value(2.0))
                .andExpect(jsonPath("$.rows[0].other.quantity").value(7.0))
                .andExpect(jsonPath("$.rows[0].other.marginValue").value(13.0))
                .andExpect(jsonPath("$.otherTotal.quantity").value(7.0));

        mvc.perform(get(comparisonUrl(storeId) + "&parent=010101&compareStore=" + otherId).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("PRODUCT"))
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].code").value(bread))
                .andExpect(jsonPath("$.rows[0].other.quantity").value(3.0))
                // Artykuł tylko z drugiego sklepu: u nas zera, na końcu.
                .andExpect(jsonPath("$.rows[1].code").value(onlyTheirs))
                .andExpect(jsonPath("$.rows[1].name").value("PIECZYWO LEKKIE"))
                .andExpect(jsonPath("$.rows[1].current.quantity").value(0))
                .andExpect(jsonPath("$.rows[1].other.quantity").value(4.0));

        // Bez porównania drugiego sklepu nie ma.
        compare(owner, storeId, "")
                .andExpect(jsonPath("$.rows[0].other").value(nullValue()))
                .andExpect(jsonPath("$.otherTotal").value(nullValue()));
    }

    @Test
    void marginGapFindsArticlesWithWorseMarginAndWhy() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String otherId = createStore(owner);
        String ours = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 3, 3, 0, 0, 0) returning id""", String.class, storeId);
        String theirs = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, otherId);
        String bread = insertProduct(storeId, ours, "PIECZYWO WASA", "01 01 01");
        // Pieczywo ma w drugim sklepie inny (lokalny) ITM8, ale ten sam EAN: łączy je EAN.
        String theirBread = "99" + bread.substring(2);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, 'PIECZYWO WASA', '01 01 01', 'szt.', 1, 1, 9.99, true,
                    ?::uuid, ?::uuid)""", otherId, theirBread, "59" + bread.substring(2), theirs, theirs);
        // Ser ma w każdym sklepie inny (lokalny) ITM8: łączy go połączenie artykułów sklepów.
        String cheese = insertProduct(storeId, ours, "SER LOKALNY", "01 01 01");
        String theirCheese = insertProduct(otherId, theirs, "SER LOKALNY", "01 01 01");
        jdbc.update("""
                insert into article_store_links (id, store_id, itm8, linked_store_id, linked_itm8, created_at)
                values (gen_random_uuid(), ?::uuid, ?, ?::uuid, ?, now())""", storeId, cheese, otherId, theirCheese);
        String onlyOurs = insertProduct(storeId, ours, "PIECZYWO TYLKO U NAS", "01 01 01");

        String ourSales = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-10-01',
                    date '2026-10-02', 3, 3, 0, 0) returning id""", String.class, storeId);
        String theirSales = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-10-03 07:15:00', date '2026-10-01',
                    date '2026-10-02', 2, 2, 0, 0) returning id""", String.class, otherId);
        // Pieczywo: ta sama cena, my kupujemy po 2 zł, oni po 1,50 zł.
        insertSale(storeId, ourSales, "2026-10-01", bread, "590001", "100", "200", "540", "40", "300");
        insertSale(otherId, theirSales, "2026-10-01", theirBread, "590001", "100", "150", "540", "40", "350");
        // Ser: ten sam zakup, my sprzedajemy po 4 zł netto, oni po 5 zł.
        insertSale(storeId, ourSales, "2026-10-01", cheese, "590002", "200", "400", "864", "64", "400");
        insertSale(otherId, theirSales, "2026-10-01", theirCheese, "590009", "200", "400", "1080", "80", "600");
        insertSale(storeId, ourSales, "2026-10-02", onlyOurs, "590003", "10", "10", "32.4", "2.4", "20");

        String url = reportsUrl(storeId) + "/margin-gap?from=2026-10-01&to=2026-10-02&compareStore=" + otherId;
        String regions = mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articleLevel").value(false))
                .andExpect(jsonPath("$.groups.length()").value(1))
                .andExpect(jsonPath("$.groups[0].code").value("01"))
                .andExpect(jsonPath("$.groups[0].pairedArticles").value(2))
                .andExpect(jsonPath("$.groups[0].worse.articles").value(2))
                .andExpect(jsonPath("$.groups[0].worse.lostMargin").value(250.0))
                .andExpect(jsonPath("$.groups[0].worse.price").value(1))
                .andExpect(jsonPath("$.groups[0].worse.cost").value(1))
                .andReturn().getResponse().getContentAsString();
        // Rozbicie różnicy marży % sumuje się do całej różnicy (z dokładnością zaokrągleń).
        double gap = ((Number) JsonPath.read(regions, "$.groups[0].gapPoints")).doubleValue();
        double sum = 0;
        for (String part : new String[] {"samePoints", "mixPoints", "oursOnlyPoints", "theirsOnlyPoints"}) {
            sum += ((Number) JsonPath.read(regions, "$.groups[0].decomposition." + part)).doubleValue();
        }
        assertThat(Math.abs(gap - sum)).isLessThan(0.05);
        assertThat(gap).isLessThan(-8);

        mvc.perform(get(url + "&parent=010101").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articleLevel").value(true))
                .andExpect(jsonPath("$.articles.length()").value(3))
                .andExpect(jsonPath("$.articles[0].itm8").value(cheese))
                .andExpect(jsonPath("$.articles[0].theirItm8").value(theirCheese))
                .andExpect(jsonPath("$.articles[0].worse").value(true))
                .andExpect(jsonPath("$.articles[0].priceEffect").value(200.0))
                .andExpect(jsonPath("$.articles[0].reasons[0]").value("PRICE"))
                .andExpect(jsonPath("$.articles[1].itm8").value(bread))
                .andExpect(jsonPath("$.articles[1].theirItm8").value(theirBread))
                .andExpect(jsonPath("$.articles[1].costEffect").value(50.0))
                .andExpect(jsonPath("$.articles[1].reasons[0]").value("COST"))
                .andExpect(jsonPath("$.articles[1].now.ours.salePrice").value(9.99))
                .andExpect(jsonPath("$.articles[2].paired").value(false));

        // Tylko gorsze i tylko z powodem „zakup”.
        mvc.perform(get(url + "&parent=010101&worseOnly=true&reason=COST").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articles.length()").value(1))
                .andExpect(jsonPath("$.articles[0].itm8").value(bread));
        // Próg ilości wyżej niż sprzedaliśmy: nic nie jest gorsze.
        mvc.perform(get(url + "&worseOnly=true&minQuantity=1000").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups.length()").value(0));

        // Drugi sklep kupuje pieczywo po 1,40 zł (FIFO 1,50 zł: w normie), a ser po 0,50 zł przy FIFO 2 zł: koszt
        // sera wyraźnie inny niż ostatni zakup (gratis albo starsze dostawy): to tylko informacja, ser porównujemy dalej.
        // Inny okres, bo sumy okresu czekają w pamięci.
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-10-03 08:00:00', date '2026-09-01',
                    date '2026-10-02', 2, 2, 2, 0, 0) returning id""", String.class, otherId);
        String delivery = insertDocument(otherId, documentImport, "PZ", "1000100", "2026-09-20 10:00");
        insertDeliveryLine(delivery, 1, theirBread, "10", "14");
        insertDeliveryLine(delivery, 2, theirCheese, "10", "5");
        String later = reportsUrl(storeId) + "/margin-gap?from=2026-10-01&to=2026-10-03&compareStore=" + otherId;
        mvc.perform(get(later + "&parent=010101").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].theirPurchase.price", bread).value(1.4))
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].theirFifoSuspect", cheese).value(true))
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].paired", cheese).value(true));
        mvc.perform(get(later).cookie(owner))
                .andExpect(jsonPath("$.groups[0].suspectArticles").value(1));

        // Pieczywo w gazetce MEA do 2.10: sprzedaż z 1.10 wypada (marża celowo niższa, zakup wyrówna baza), a
        // sprzedaż z 3.10 porównujemy dalej.
        String mea = insertMea("2026-09-28", "2026-10-02", "GAZETKA 40");
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, parallel_itm8, name)
                values (?::uuid, 1, '61999003', ?, 'PIECZYWO')""", mea, bread.replaceFirst("^0+", ""));
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, parallel_itm8, name)
                values (?::uuid, 2, '61999004', ?, 'PIECZYWO')""", mea, theirBread);
        insertSale(storeId, ourSales, "2026-10-03", bread, "590001", "50", "100", "270", "20", "150");
        insertSale(otherId, theirSales, "2026-10-03", theirBread, "590001", "50", "75", "270", "20", "175");
        String withLeaflet = reportsUrl(storeId) + "/margin-gap?from=2026-10-01&to=2026-10-04&compareStore="
                + otherId;
        mvc.perform(get(withLeaflet).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.leafletArticles").value(1));
        mvc.perform(get(withLeaflet + "&parent=010101").cookie(owner))
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].ours.quantity", bread).value(50.0))
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].ourLeafletQuantity", bread).value(100.0))
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].worse", bread).value(true))
                .andExpect(jsonPath("$.articles[?(@.itm8 == '%s')].lostMargin", bread).value(25.0));
    }

    private ResultActions compare(Cookie owner, String storeId, String parent) throws Exception {
        return mvc.perform(get(comparisonUrl(storeId) + "&parent=" + parent).cookie(owner));
    }

    private static String comparisonUrl(String storeId) {
        return reportsUrl(storeId) + "/sales-comparison?" + PERIODS;
    }

    /** Wykres za 29.09-2.10.2026. */
    private static String historyUrl(String storeId) {
        return reportsUrl(storeId) + "/sales-history?from=2026-09-29&to=2026-10-02";
    }

    private static String reportsUrl(String storeId) {
        return "/api/stores/" + storeId + "/reports";
    }

    /** Produkt w kartotece sklepu, tak jakby przyszedł z importu raportu; zwraca ITM8. */
    private String insertProduct(String storeId, String importId, String name, String nomenclature) {
        // Krajowy ITM8: kod od 99 jest lokalny, więc ten sam w dwóch sklepach to w raportach dwa różne artykuły.
        String itm8 = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000_000L, 9_900_000_000_000L));
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, 'szt.', 1, 1, 9.99, true, ?::uuid, ?::uuid)""",
                storeId, itm8, "59" + itm8.substring(2), name, nomenclature, importId, importId);
        return itm8;
    }

    private String insertNomenclature(String storeId, String importId, String code, String parentId, String name) {
        String level = switch (code.length()) {
            case 2 -> "REGION";
            case 4 -> "FAMILY";
            default -> "SUBFAMILY";
        };
        return jdbc.queryForObject("""
                insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                values (?::uuid, ?, ?, ?::uuid, ?, ?::uuid) returning id""",
                String.class, storeId, code, level, parentId, name, importId);
    }

    private void insertSale(String storeId, String importId, String date, String itm8, String ean, String quantity,
            String cost, String gross, String vat, String margin) {
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?::date, ?, ?, ?, ?, ?, ?, ?, ?::uuid)""",
                storeId, date, itm8, ean, new BigDecimal(quantity), new BigDecimal(cost), new BigDecimal(gross),
                new BigDecimal(vat), new BigDecimal(margin), importId);
    }

    /**
     * Sklep z losowym numerem; zajęty numer (409, wspólna baza testów ma setki sklepów, na CI losowanie raz trafiło w
     * zajęty) losuje się od nowa.
     */
    private String createStore(Cookie owner) throws Exception {
        for (int attempt = 0; ; attempt++) {
            String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
            MockHttpServletResponse response = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"number\":\"" + number + "\",\"name\":\"Sklep raportów\",\"active\":true}"))
                    .andReturn().getResponse();
            if (response.getStatus() == 409 && attempt < 5) {
                continue;
            }
            assertThat(response.getStatus()).isEqualTo(201);
            return JsonPath.read(response.getContentAsString(), "$.id");
        }
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
