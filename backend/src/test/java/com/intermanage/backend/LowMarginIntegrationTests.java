package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Za niskie marże: marża wymagana na rejonie 57 to 30%, a artykuł bez VAT-u kupiony za 10 zł ma z ceny 12,50 zł marżę
 * 20%, czyli dokładnie o próg niższą.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class LowMarginIntegrationTests {

    private static final String ON_THRESHOLD = "0000000000301";
    private static final String ABOVE_THRESHOLD = "0000000000302";
    private static final String CORRECTED = "0000000000303";
    private static final String GRATIS = "0000000000304";
    private static final String OLD = "0000000000305";
    private static final String LISTED = "0000000000306";
    private static final String LISTED_LOW = "0000000000307";
    private static final String RECOGNIZED = "0000000000308";
    private static final String SMALL_DROP = "0000000000309";
    private static final String LEAFLET = "0000000000310";
    private static final String OTHER_REGION = "0000000000311";
    private static final String NO_MARGIN = "0000000000312";
    private static final String LOCAL_ITM8 = "9900000000313";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private final LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
    private Cookie owner;
    private String store;
    private String documentImport;
    private String productImport;
    private int nextNumber = 100000;
    private String leafletId;
    private int leafletLines;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        store = createStore();
        documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', ?::timestamp, ?::date, ?::date, 1, 1, 1, 0, 0) returning id""",
                String.class, store, today + " 08:00", today.minusDays(200), today);
        createNomenclature();
        // Większość przypadków jest liczona z progiem 10 punktów w dół; domyślne progi sprawdza osobny test.
        gaps("10", "10");
    }

    @Test
    void reportsMarginsAtLeastTenPointsBelowRequired() throws Exception {
        requiredMargin("57", "30");
        String flagged = delivery(ON_THRESHOLD, 5, "10", "100.00", "12.50", "570101");
        delivery(ABOVE_THRESHOLD, 5, "10", "100.00", "12.51", "570101");

        // Korekta obniżyła zakup do 8 zł: marża z 12,50 zł to 36%, bez korekty byłoby 20%.
        String corrected = delivery(CORRECTED, 5, "10", "100.00", "12.50", "570101");
        correction(corrected, CORRECTED, "0", "-20.00");

        // Gratis nie ma ceny zakupu, a przyjęcie sprzed 30 dni jest poza okresem.
        delivery(GRATIS, 5, "10", "0", "12.50", "570101");
        delivery(OLD, 40, "10", "100.00", "12.50", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.marginsConfigured").value(true))
                .andExpect(jsonPath("$.lowGap").value(10.0))
                .andExpect(jsonPath("$.highGap").value(10.0))
                .andExpect(jsonPath("$.deliveries", hasSize(1)))
                .andExpect(jsonPath("$.deliveries[0].id").value(flagged))
                .andExpect(jsonPath("$.deliveries[0].linesPurchaseValue").value(100.0))
                // Cena dająca 30% to 8,75 zł, więc 10 szt. kupiono za drogo o 12,50 zł.
                .andExpect(jsonPath("$.deliveries[0].excessValue").value(12.5))
                .andExpect(jsonPath("$.deliveries[0].lines[0].itm8").value(ON_THRESHOLD))
                .andExpect(jsonPath("$.deliveries[0].lines[0].marginPercent").value(20.0))
                .andExpect(jsonPath("$.deliveries[0].lines[0].requiredMargin").value(30.0))
                .andExpect(jsonPath("$.deliveries[0].lines[0].targetPurchasePrice").value(8.75))
                .andExpect(jsonPath("$.deliveries[0].lines[0].promotion").isEmpty())
                .andExpect(jsonPath("$.deliveries[0].lines[0].deviation").value("LOW"));
    }

    @Test
    void defaultGapsFlagMarginsFivePointsBelowAndTenAboveRequired() throws Exception {
        jdbc.update("delete from low_margin_settings where store_id = ?::uuid", store);
        requiredMargin("57", "30");
        // Zakup 10 zł: 13,33 zł daje 25% (5 punktów niżej), 13,34 zł już 25,04%.
        delivery(ON_THRESHOLD, 5, "10", "100.00", "13.33", "570101");
        delivery(ABOVE_THRESHOLD, 5, "10", "100.00", "13.34", "570101");
        // 16,67 zł daje 40,01% (10 punktów wyżej), 16,66 zł 39,98%.
        delivery(LISTED, 5, "10", "100.00", "16.67", "570101");
        delivery(LISTED_LOW, 5, "10", "100.00", "16.66", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.lowGap").value(5.0))
                .andExpect(jsonPath("$.highGap").value(10.0))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD, LISTED)))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED
                        + "')].lines[0].deviation").value("HIGH"))
                // Nadwyżka: cena dająca 30% to 11,67 zł, więc 10 szt. kupiono taniej o 16,69 zł.
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED
                        + "')].lines[0].excessValue").value(16.69))
                // Kwota przyjęcia to tylko brakująca marża z za niskich.
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED
                        + "')].excessValue").value(0));
    }

    @Test
    void storeSetsOwnGapsAndLongerPeriod() throws Exception {
        requiredMargin("57", "30");
        delivery(ON_THRESHOLD, 5, "10", "100.00", "13.33", "570101");
        delivery(OLD, 60, "10", "100.00", "12.50", "570101");

        mvc.perform(put(url() + "/settings?days=90").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lowGap\":5,\"highGap\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lowGap").value(5.0))
                .andExpect(jsonPath("$.highGap").value(15.0))
                .andExpect(jsonPath("$.periodDays").value(90))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD, OLD)));
        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD)));
        mvc.perform(get(url() + "?days=1828").cookie(owner)).andExpect(status().isBadRequest());
        mvc.perform(put(url() + "/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lowGap\":-1,\"highGap\":15}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deliveryHintsJudgeEveryArticleAndReportLoadsBonSeparately() throws Exception {
        jdbc.update("delete from low_margin_settings where store_id = ?::uuid", store);
        requiredMargin("57", "30");
        // Jedno przyjęcie: za niska (20%), w normie (33%) i za wysoka (50%) marża.
        String id = document("PZ", 5);
        line(id, ON_THRESHOLD, "10", "100.00", "12.50", "570101", 0);
        line(id, ABOVE_THRESHOLD, "10", "100.00", "15.00", "570101", 0);
        line(id, LISTED, "10", "100.00", "20.00", "570101", 0);

        mvc.perform(get(url() + "/deliveries/" + id).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lowGap").value(5.0))
                .andExpect(jsonPath("$.lines", hasSize(3)))
                .andExpect(jsonPath("$.lines[?(@.line.itm8 == '" + ON_THRESHOLD + "')].line.deviation").value("LOW"))
                .andExpect(jsonPath("$.lines[?(@.line.itm8 == '" + ABOVE_THRESHOLD + "')].line.deviation")
                        .value(org.hamcrest.Matchers.contains((Object) null)))
                .andExpect(jsonPath("$.lines[?(@.line.itm8 == '" + LISTED + "')].line.deviation").value("HIGH"));

        // Raport niesie przy przyjęciu same anomalie i liczbę artykułów, a cały bon pobiera się osobno.
        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[0].id").value(id))
                .andExpect(jsonPath("$.deliveries[0].lineCount").value(3))
                .andExpect(jsonPath("$.deliveries[0].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD, LISTED)));
        mvc.perform(get(url() + "/deliveries/" + id + "/lines").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[?(@.itm8 == '" + ABOVE_THRESHOLD + "')].anomalies[*]", hasSize(0)));
    }

    @Test
    void ignoresPromotionalPriceAndUsesCatalogPrice() throws Exception {
        requiredMargin("57", "30");
        String promotions = jdbc.queryForObject("""
                insert into promotion_imports (store_id, file_name, total_rows) values (?::uuid, 'Taryfy.pdf', 1)
                returning id""", String.class, store);

        // W promocji 11 zł dawałoby 9% marży, ale zwykła cena 15 zł to 33%: bez zastrzeżeń.
        promotion(promotions, LISTED, "15.00", "11.00");
        delivery(LISTED, 5, "10", "100.00", "11.00", "570101");
        // Zwykła cena też jest za niska: raport pokazuje marżę z 12 zł, a nie z 11 zł.
        promotion(promotions, LISTED_LOW, "12.00", "11.00");
        delivery(LISTED_LOW, 5, "10", "100.00", "11.00", "570101");

        // Promocji nie ma na liście, ale cena 11 zł to mniej niż 85% zwykłej ze sprzedaży.
        monthPrice(RECOGNIZED, 15);
        delivery(RECOGNIZED, 5, "10", "100.00", "11.00", "570101");
        // Spadek do 90% ceny zwykłej to nie promocja: liczy się cena z dokumentu.
        monthPrice(SMALL_DROP, 12.2);
        delivery(SMALL_DROP, 5, "10", "100.00", "11.00", "570101");

        // Gazetka bez listy promocji: cena zwykła z kartoteki.
        leaflet(LEAFLET);
        product(LEAFLET, "15.00");
        delivery(LEAFLET, 5, "10", "100.00", "11.00", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(LISTED_LOW, SMALL_DROP)))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED_LOW
                        + "')].lines[0].salePrice").value(12.0))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED_LOW
                        + "')].lines[0].documentSalePrice").value(11.0))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED_LOW
                        + "')].lines[0].promotion").value("LIST"))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED_LOW
                        + "')].lines[0].marginPercent").value(16.67));
    }

    @Test
    void usesRegularPriceFromTillFilesForManualPromotions() throws Exception {
        requiredMargin("57", "30");
        // Promocji założonej ręcznie nie ma na liście ani w gazetce, a cena 11 zł to ponad 85% ceny ze sprzedaży.
        tillPromotion(LISTED, "15.00", "11.00");
        monthPrice(LISTED, 12.5);
        delivery(LISTED, 5, "10", "100.00", "11.00", "570101");
        // Zwykła cena z kasy też jest za niska.
        tillPromotion(LISTED_LOW, "12.00", "11.00");
        delivery(LISTED_LOW, 5, "10", "100.00", "11.00", "570101");
        // Promocja skończyła się przed przyjęciem, więc liczy się cena z dokumentu.
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?::date, ?::date, 11.00, 15.00, now())""",
                store, SMALL_DROP, today.minusDays(20), today.minusDays(10));
        delivery(SMALL_DROP, 5, "10", "100.00", "11.00", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(LISTED_LOW, SMALL_DROP)))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED_LOW
                        + "')].lines[0].promotion").value("TILL"))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + LISTED_LOW
                        + "')].lines[0].salePrice").value(12.0));
    }

    @Test
    void localItm8TakesPromotionOfCatalogArticleWithTheSameEan() throws Exception {
        requiredMargin("57", "30");
        // Promocja z kasy jest na artykule z kartoteki, a dostawca spoza bazy przywozi go pod własnym ITM8.
        product(LISTED, "15.00");
        tillPromotion(LISTED, "15.00", "11.00");
        delivery(LOCAL_ITM8, 5, "10", "100.00", "11.00", "570101");
        jdbc.update("update document_lines set ean = '05900000000000' where itm8 = ?", LOCAL_ITM8);
        // Bez promocji przy artykule zostaje cena z dokumentu.
        delivery(ON_THRESHOLD, 5, "10", "100.00", "11.00", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD)));
    }

    @Test
    void usesCurrentTillPriceInsteadOfPriceFromDelivery() throws Exception {
        requiredMargin("57", "30");
        // Cenę podniesiono po przyjęciu z 11 zł na 15 zł: marża liczy się z nowej, więc bez zastrzeżeń.
        product(LISTED, "15.00");
        delivery(LISTED, 5, "10", "100.00", "11.00", "570101");
        // Cenę obniżono z 15 zł na 11 zł: na PZ marża była dobra, teraz jest za niska.
        product(LISTED_LOW, "11.00");
        delivery(LISTED_LOW, 5, "10", "100.00", "15.00", "570101");
        // Promocja rozpoczęta przed raportem kartoteki zostawia w kartotece cenę promocyjną: liczy się cena zwykła.
        String promotions = jdbc.queryForObject("""
                insert into promotion_imports (store_id, file_name, total_rows) values (?::uuid, 'Taryfy.pdf', 1)
                returning id""", String.class, store);
        product(RECOGNIZED, "11.00");
        promotion(promotions, RECOGNIZED, "15.00", "11.00");
        delivery(RECOGNIZED, 5, "10", "100.00", "15.00", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(LISTED_LOW)))
                .andExpect(jsonPath("$.deliveries[0].lines[0].salePrice").value(11.0))
                .andExpect(jsonPath("$.deliveries[0].lines[0].documentSalePrice").value(15.0))
                .andExpect(jsonPath("$.deliveries[0].lines[0].promotion").isEmpty());
    }

    @Test
    void suppliersWithoutRequiredMarginAreLeftOutUntilRemovedFromTheList() throws Exception {
        requiredMargin("57", "30");
        jdbc.update("insert into suppliers (store_id, code, name) values (?::uuid, '100', 'Dostawca 100')", store);
        delivery(ON_THRESHOLD, 5, "10", "100.00", "12.50", "570101");

        mvc.perform(put(url() + "/excluded-suppliers").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"supplierCodes\":[\"100\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.excludedSuppliers[0].code").value("100"))
                .andExpect(jsonPath("$.excludedSuppliers[0].name").value("Dostawca 100"))
                .andExpect(jsonPath("$.deliveries", hasSize(0)));
        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.suppliers[0].code").value("100"))
                .andExpect(jsonPath("$.deliveries", hasSize(0)));

        mvc.perform(put(url() + "/excluded-suppliers").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"supplierCodes\":[]}"))
                .andExpect(jsonPath("$.excludedSuppliers", hasSize(0)))
                .andExpect(jsonPath("$.deliveries", hasSize(1)));
        assertThat(jdbc.queryForObject("""
                select count(*) from report_excluded_suppliers
                where store_id = ?::uuid and report = 'LOW_MARGIN' and removed_at is not null""",
                Integer.class, store)).isEqualTo(1);

        mvc.perform(put(url() + "/excluded-suppliers").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"supplierCodes\":[\"999\"]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mostDetailedRequiredMarginWinsAndCountsNetOfVat() throws Exception {
        requiredMargin("57", "30");
        requiredMargin("5701", "10");
        // Rodzina wymaga 10%, więc marża 0% z 12,30 zł brutto przy VAT 23% to dokładnie próg.
        String id = document("PZ", 5);
        line(id, ON_THRESHOLD, "10", "100.00", "12.30", "57 01 01", 23);
        // Rejon bez marży nie jest oceniany, nawet przy stracie.
        delivery(NO_MARGIN, 5, "10", "100.00", "5.00", "580101");
        // Pod tym samym rejonem działa marża rejonu.
        delivery(OTHER_REGION, 5, "10", "100.00", "12.50", "570201");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD, OTHER_REGION)))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + ON_THRESHOLD
                        + "')].lines[0].requiredMargin").value(10.0))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + ON_THRESHOLD
                        + "')].lines[0].marginPercent").value(0.0))
                .andExpect(jsonPath("$.deliveries[?(@.lines[0].itm8 == '" + ON_THRESHOLD
                        + "')].lines[0].regionCode").value("57"));
    }

    @Test
    void reviewedDeliveryStaysAndStatusIsSeparateFromOtherReports() throws Exception {
        requiredMargin("57", "30");
        String old = delivery(OLD, 40, "10", "100.00", "12.50", "570101");

        String json = mvc.perform(post(url() + "/documents/" + old + "/reviews").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REPORTED\",\"note\":\"mail do dostawcy\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String reviewId = JsonPath.read(json, "$[0].id");
        assertThat(jdbc.queryForObject("select report from price_check_reviews where id = ?::uuid", String.class,
                reviewId)).isEqualTo("LOW_MARGIN");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries", hasSize(1)))
                .andExpect(jsonPath("$.deliveries[0].review.status").value("REPORTED"))
                .andExpect(jsonPath("$.deliveries[0].lines[0].itm8").value(OLD));
        mvc.perform(get("/api/stores/" + store + "/reports/overpayments").cookie(owner))
                .andExpect(jsonPath("$.deliveries", hasSize(0)));
    }

    @Test
    void skipsKolporter() throws Exception {
        requiredMargin("57", "30");
        jdbc.update("""
                insert into suppliers (store_id, code, name, nip)
                values (?::uuid, '52', 'KOLPORTER SP. Z O.O.', '9591452482')""", store);
        delivery(ON_THRESHOLD, 5, "10", "100.00", "12.50", "570101");
        delivery(ABOVE_THRESHOLD, 5, "10", "100.00", "12.50", "570101");
        jdbc.update("update document_lines set supplier_code = '52' where itm8 = ?", ABOVE_THRESHOLD);

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD)));
    }

    @Test
    void skipsArticlesActiveInCadencier() throws Exception {
        requiredMargin("57", "30");
        delivery(ON_THRESHOLD, 5, "10", "100.00", "12.50", "570101");
        delivery(ABOVE_THRESHOLD, 5, "10", "100.00", "12.50", "570101");
        // Dostawca spoza bazy przywozi ten sam towar pod własnym ITM8, więc artykuł łączy dopiero EAN.
        delivery(LOCAL_ITM8, 5, "10", "100.00", "12.50", "570101");
        jdbc.update("update document_lines set ean = '05900000000017' where itm8 = ?", LOCAL_ITM8);

        String cadencier = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, total_rows)
                values (?::uuid, 'obecne w cad.xlsx', 2) returning id""", String.class, store);
        jdbc.update("""
                insert into cadencier_items (store_id, itm8, ean, import_id)
                values (?::uuid, ?, null, ?::uuid), (?::uuid, ?, '5900000000017', ?::uuid)""",
                store, ABOVE_THRESHOLD, cadencier, store, OTHER_REGION, cadencier);

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(ON_THRESHOLD)));
    }

    @Test
    void storeWithoutRequiredMarginsHasEmptyReport() throws Exception {
        delivery(ON_THRESHOLD, 5, "10", "100.00", "12.50", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.marginsConfigured").value(false))
                .andExpect(jsonPath("$.deliveries", hasSize(0)));
    }

    @Test
    void showsMarginOnCurrentPromotionalPrice() throws Exception {
        requiredMargin("57", "30");
        // Zwykła cena 12 zł daje przy zakupie 10 zł marżę 16,67%, a trwająca promocja z kasy 11 zł tylko 9,09%.
        product(LISTED_LOW, "12.00");
        jdbc.update("update products set promo_price = 11.00, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(2), today.plusDays(5), LISTED_LOW);
        delivery(LISTED_LOW, 5, "10", "100.00", "12.00", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[0].lines[0].marginPercent").value(16.67))
                .andExpect(jsonPath("$.deliveries[0].lines[0].currentPromoPrice").value(11.0))
                .andExpect(jsonPath("$.deliveries[0].lines[0].currentPromoMargin").value(9.09));
    }

    @Test
    void endedPromotionStillInCatalogCountsFromRegularPrice() throws Exception {
        requiredMargin("57", "30");
        // Promocja 2,99 zł skończyła się wczoraj, a kasa nie przysłała jeszcze pliku z ceną 19,99 zł.
        product(SMALL_DROP, "2.99");
        jdbc.update("update products set promo_price = 2.99, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(1), today.minusDays(1), SMALL_DROP);
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?::date, ?::date, 2.99, 19.99, now())""",
                store, SMALL_DROP, today.minusDays(1), today.minusDays(1));
        delivery(SMALL_DROP, 5, "10", "100.00", "19.99", "570101");

        mvc.perform(get(url()).cookie(owner))
                .andExpect(jsonPath("$.deliveries[0].lines[0].salePrice").value(19.99))
                .andExpect(jsonPath("$.deliveries[0].lines[0].deviation").value("HIGH"));
    }

    @Test
    void articleMarginsReportWholeCatalogWithCadencierFlag() throws Exception {
        requiredMargin("57", "30");
        // Ostatni zakup 10 zł: 12,50 zł daje 20%, 12,51 zł 20,06%.
        catalogArticle(ON_THRESHOLD, "5900000000101", "12.50", "57 01 01", null, null);
        delivery(ON_THRESHOLD, 50, "10", "100.00", "12.50", "570101");
        catalogArticle(ABOVE_THRESHOLD, "5900000000102", "12.51", "57 01 01", null, null);
        delivery(ABOVE_THRESHOLD, 50, "10", "100.00", "12.51", "570101");
        // Bez przyjęcia cena zakupu z kartoteki: 12,30 zł z VAT 23% to 10 zł netto, czyli marża 0%.
        catalogArticle(NO_MARGIN, "5900000000103", "12.30", "57 01 01", (short) 1, "10.00");
        sold(NO_MARGIN);
        // Bez sprzedaży w 3 miesiącach i bez przyjęcia artykuł nie żyje, choćby był aktywny i miał stan.
        catalogArticle(CORRECTED, "5900000000105", "12.30", "57 01 01", (short) 1, "10.00");
        jdbc.update("update products set stock = 5 where store_id = ?::uuid and itm8 = ?", store, CORRECTED);
        // Aktywny w cadencier z CENA_CAD trafia do raportu z oznaczeniem.
        catalogArticle(OTHER_REGION, "5900000000104", "12.30", "57 02 01", (short) 1, "10.00");
        sold(OTHER_REGION);
        jdbc.update("update products set cadencier_price = 12.30 where store_id = ?::uuid and itm8 = ?", store,
                OTHER_REGION);
        String cadencier = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, total_rows)
                values (?::uuid, 'obecne w cad.xlsx', 1) returning id""", String.class, store);
        jdbc.update("insert into cadencier_items (store_id, itm8, ean, import_id) values (?::uuid, ?, null, ?::uuid)",
                store, OTHER_REGION, cadencier);

        // Promocja skończyła się wczoraj, a kartoteka dalej trzyma jej cenę 2,99 zł: liczy się zwykła 19,99 zł (50%,
        // wymagane na tej rodzinie 70%).
        requiredMargin("5702", "70");
        catalogArticle(LISTED, "5900000000106", "2.99", "57 02 01", null, null);
        jdbc.update("update products set promo_price = 2.99, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(1), today.minusDays(1), LISTED);
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?::date, ?::date, 2.99, 19.99, now())""",
                store, LISTED, today.minusDays(1), today.minusDays(1));
        delivery(LISTED, 50, "10", "100.00", "19.99", "570101");

        String articles = "/api/stores/" + store + "/reports/article-margins";
        // Domyślnie marża niższa od wymaganej (30%, na 57 02 70%) o co najmniej 5 punktów.
        mvc.perform(get(articles).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minGap").value(5))
                .andExpect(jsonPath("$.items[*].itm8",
                        containsInAnyOrder(ON_THRESHOLD, ABOVE_THRESHOLD, NO_MARGIN, OTHER_REGION, LISTED)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].purchaseSource").value("CATALOG"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].marginPercent").value(0.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].soldQuantity").value(4.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + OTHER_REGION + "')].cadencier").value(true));
        // 10 punktów: 20% przy wymaganych 30% jeszcze wchodzi, 20,06% już nie.
        mvc.perform(get(articles + "?minGap=10").cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8",
                        containsInAnyOrder(ON_THRESHOLD, NO_MARGIN, OTHER_REGION, LISTED)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].purchaseSource").value("DELIVERY"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].marginPercent").value(20.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].targetSalePrice").value(14.29));
        mvc.perform(get(articles + "?minGap=25").cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(NO_MARGIN, OTHER_REGION)));
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].salePrice").value(19.99))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].promoPrice").value(
                        org.hamcrest.Matchers.contains((Object) null)));
        mvc.perform(get(articles + "?minGap=-1").cookie(owner)).andExpect(status().isBadRequest());
    }

    @Test
    void articleMarginsFilterByDeliveryAndSalesPeriod() throws Exception {
        requiredMargin("57", "30");
        // Wszystkie z marżą 9,09% (zakup 10 zł, sprzedaż 11 zł): przyjęte 10 i 50 dni temu, sprzedane 40 dni temu.
        catalogArticle(ON_THRESHOLD, "5900000000501", "11.00", "57 01 01", null, null);
        delivery(ON_THRESHOLD, 10, "10", "100.00", "11.00", "570101");
        catalogArticle(ABOVE_THRESHOLD, "5900000000502", "11.00", "57 01 01", null, null);
        delivery(ABOVE_THRESHOLD, 50, "10", "100.00", "11.00", "570101");
        catalogArticle(NO_MARGIN, "5900000000503", "11.00", "57 01 01", (short) 1, "8.13");
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), ?, ?, 1, 1, 0, 0) returning id""",
                String.class, store, today.minusDays(60), today.minusDays(1));
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, null, 7, 0, 77, 0, 0, ?::uuid)""",
                store, today.minusDays(40), NO_MARGIN, salesImport);
        String articles = "/api/stores/" + store + "/reports/article-margins";

        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(ON_THRESHOLD, ABOVE_THRESHOLD, NO_MARGIN)));
        // Przyjęte w ostatnich 30 dniach.
        mvc.perform(get(articles + "?deliveredFrom=" + today.minusDays(30)).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(ON_THRESHOLD)));
        // Sprzedaż od dnia przyjęcia z okresu: 7 szt. sprzedanych 40 dni temu, przyjęcie 50 dni temu.
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, null, 7, 0, 77, 0, 0, ?::uuid)""",
                store, today.minusDays(40), ABOVE_THRESHOLD, salesImport);
        mvc.perform(get(articles + "?deliveredFrom=" + today.minusDays(60) + "&deliveredTo=" + today.minusDays(20))
                        .cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(ABOVE_THRESHOLD)))
                .andExpect(jsonPath("$.items[0].soldSinceDelivery").value(7.0))
                .andExpect(jsonPath("$.items[0].periodDeliveryDate").value(today.minusDays(50) + "T10:00:00"));
        mvc.perform(get(articles + "?deliveredFrom=" + today.minusDays(30)).cookie(owner))
                .andExpect(jsonPath("$.items[0].soldSinceDelivery").value(0.0));
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[0].soldSinceDelivery").isEmpty());
        // Sprzedane w okresie: ilość z tego okresu, brzegi ze sprzedaży dziennej.
        mvc.perform(get(articles + "?soldFrom=" + today.minusDays(45) + "&soldTo=" + today.minusDays(35))
                        .cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(NO_MARGIN, ABOVE_THRESHOLD)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].soldQuantity").value(7.0));
        mvc.perform(get(articles + "?soldFrom=" + today.minusDays(30)).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(0)));
        // Oba warunki naraz.
        mvc.perform(get(articles + "?soldFrom=" + today.minusDays(45) + "&deliveredFrom=" + today.minusDays(30))
                        .cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get(articles + "?soldFrom=" + today + "&soldTo=" + today.minusDays(1)).cookie(owner))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shelfPricesHaveDefaultExcludedNomenclaturesUntilChanged() throws Exception {
        String exclusions = "/api/stores/" + store + "/reports/exclusions/SHELF_PRICE";
        mvc.perform(get(exclusions).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.nomenclatures", contains("24", "36", "46", "60", "61", "90", "91")));
        // Kody domyślne wolno zostawić, choć sklep nie ma takich nomenklatur; odznaczenie wszystkich = pusta lista.
        mvc.perform(put(exclusions + "/nomenclatures").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"24\",\"90\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nomenclatures", contains("24", "90")));
        mvc.perform(put(exclusions + "/nomenclatures").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nomenclatures").isEmpty());
        mvc.perform(get("/api/stores/" + store + "/reports/shelf-prices").cookie(owner))
                .andExpect(jsonPath("$.excludedNomenclatures").isEmpty());
        // Inne raporty nie mają listy domyślnej.
        mvc.perform(get("/api/stores/" + store + "/reports/exclusions/ARTICLE_MARGIN").cookie(owner))
                .andExpect(jsonPath("$.nomenclatures").isEmpty());
    }

    @Test
    void articleMarginsSkipExcludedNomenclatures() throws Exception {
        requiredMargin("57", "30");
        catalogArticle(NO_MARGIN, "5900000000601", "12.30", "57 01 01", (short) 1, "10.00");
        sold(NO_MARGIN);
        catalogArticle(OTHER_REGION, "5900000000602", "12.30", "57 02 01", (short) 1, "10.00");
        sold(OTHER_REGION);
        String articles = "/api/stores/" + store + "/reports/article-margins";

        String exclusions = "/api/stores/" + store + "/reports/exclusions/ARTICLE_MARGIN";
        mvc.perform(put(exclusions + "/nomenclatures").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"5702\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nomenclatures", containsInAnyOrder("5702")));
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(NO_MARGIN)))
                .andExpect(jsonPath("$.excludedNomenclatures", containsInAnyOrder("5702")))
                .andExpect(jsonPath("$.nomenclatureSkipped").value(1));
        // Nieznany kod = 400, lista bez zmian; pusta lista przywraca artykuły.
        mvc.perform(put(exclusions + "/nomenclatures").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"99\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(exclusions + "/nomenclatures").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[]}"))
                .andExpect(status().isOk());
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(NO_MARGIN, OTHER_REGION)))
                .andExpect(jsonPath("$.nomenclatureSkipped").value(0));
        org.junit.jupiter.api.Assertions.assertEquals(1, jdbc.queryForObject(
                "select count(*) from report_excluded_nomenclatures where removed_at is not null",
                Integer.class));
    }

    /**
     * Stała marża dostawcy z bonu ma pierwszeństwo przed marżą rejonu: domyślna 25% dostawcy 100 i wyjątek 45% na
     * rodzinie 5702, a rejon 57 wymaga 30%. Bez marży dostawcy wynik byłby odwrotny.
     */
    @Test
    void supplierMarginGoesBeforeRegionMargin() throws Exception {
        requiredMargin("57", "30");
        // Marża 20%: wobec 30% rejonu za mała (próg 10), wobec domyślnej 25% dostawcy w normie.
        delivery(ON_THRESHOLD, 5, "10", "100.00", "12.50", "570101");
        // Marża 30,02%: wobec rejonu w normie, wobec wyjątku 45% na rodzinie 5702 za mała.
        delivery(OTHER_REGION, 5, "10", "100.00", "14.29", "570201");
        // Marża 40,01%: wobec 30% rejonu za duża, wobec 25% dostawcy jeszcze bardziej.
        delivery(LISTED, 5, "10", "100.00", "16.67", "570101");
        String supplier = jdbc.queryForObject(
                "insert into suppliers (store_id, code, name) values (?::uuid, '100', 'Dostawca 100') returning id",
                String.class, store);
        jdbc.update("""
                insert into supplier_margins (store_id, supplier_id, nomenclature_code, margin_percent)
                values (?::uuid, ?::uuid, null, 25), (?::uuid, ?::uuid, '5702', 45)""",
                store, supplier, store, supplier);

        mvc.perform(get(url()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveries[*].lines[*].itm8", containsInAnyOrder(OTHER_REGION, LISTED)))
                .andExpect(jsonPath("$.deliveries[*].lines[?(@.itm8 == '" + OTHER_REGION + "')].requiredMargin")
                        .value(45.0))
                .andExpect(jsonPath("$.deliveries[*].lines[?(@.itm8 == '" + OTHER_REGION + "')].deviation")
                        .value("LOW"))
                .andExpect(jsonPath("$.deliveries[*].lines[?(@.itm8 == '" + LISTED + "')].requiredMargin")
                        .value(25.0))
                .andExpect(jsonPath("$.deliveries[*].lines[?(@.itm8 == '" + LISTED + "')].deviation")
                        .value("HIGH"));

        // Raport marż artykułów: dostawca ostatniego przyjęcia. Zakup 10 zł i cena 11 zł to 9,09%: wobec 30% rejonu
        // za mało, wobec 10% domyślnej dostawcy w normie (próg 5).
        catalogArticle(ON_THRESHOLD, "5900000000701", "11.00", "57 01 01", null, null);
        String articles = "/api/stores/" + store + "/reports/article-margins";
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", org.hamcrest.Matchers.hasItem(ON_THRESHOLD)));
        jdbc.update("update supplier_margins set margin_percent = 10 where supplier_id = ?::uuid "
                + "and nomenclature_code is null", supplier);
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(
                        ON_THRESHOLD))));
    }

    @Test
    void articleMarginsSkipOwnSupplierList() throws Exception {
        requiredMargin("57", "30");
        catalogArticle(ON_THRESHOLD, "5900000000701", "11.00", "57 01 01", null, null);
        delivery(ON_THRESHOLD, 10, "10", "100.00", "11.00", "570101");
        String articles = "/api/stores/" + store + "/reports/article-margins";
        String code = jdbc.queryForObject("""
                select l.supplier_code from document_lines l join documents d on d.id = l.document_id
                where d.store_id = ?::uuid and l.itm8 = ? limit 1""", String.class, store, ON_THRESHOLD);
        jdbc.update("""
                insert into suppliers (store_id, code, name)
                values (?::uuid, ?, 'DOSTAWCA TESTOWY') on conflict do nothing""", store, code);

        mvc.perform(put("/api/stores/" + store + "/reports/exclusions/ARTICLE_MARGIN/suppliers").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierCodes\":[\"" + code + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suppliers[0].code").value(code));
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.supplierSkipped").value(1))
                .andExpect(jsonPath("$.skippedSuppliers[0].code").value(code));
        // Lista raportu marż poza normą jej nie zawiera.
        mvc.perform(get("/api/stores/" + store + "/reports/low-margins").cookie(owner))
                .andExpect(jsonPath("$.excludedSuppliers", hasSize(0)));
    }

    @Test
    void deliveryShowsWholeBonWithAnomalyCategories() throws Exception {
        requiredMargin("57", "30");
        // Wcześniejsza dostawa ABOVE_THRESHOLD po 5 zł, teraz po 8 zł (przepłacone); marża przy 12,50 zł w normie.
        String earlier = document("PZ", 40);
        line(earlier, ABOVE_THRESHOLD, "10", "50.00", "12.50", "570101", 5);
        String bon = document("PZ", 5);
        // Za niska marża: zakup 10 zł, sprzedaż 12,50 zł z VAT 5% (20% przy wymaganych 30%).
        line(bon, ON_THRESHOLD, "10", "100.00", "12.50", "570101", 5);
        line(bon, ABOVE_THRESHOLD, "10", "80.00", "12.50", "570101", 5);
        // W normie: zakup 8 zł, sprzedaż 12,50 zł (31,24%).
        line(bon, OLD, "10", "80.00", "12.50", "570101", 5);
        catalogArticle(ON_THRESHOLD, "5900000000801", "12.50", "57 01 01", null, null);
        catalogArticle(ABOVE_THRESHOLD, "5900000000802", "12.50", "57 01 01", null, null);
        catalogArticle(OLD, "5900000000803", "12.50", "57 01 01", null, null);

        mvc.perform(get(url()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveries", hasSize(1)))
                .andExpect(jsonPath("$.deliveries[0].id").value(bon))
                .andExpect(jsonPath("$.deliveries[0].lines", hasSize(2)))
                .andExpect(jsonPath("$.deliveries[0].lineCount").value(3))
                .andExpect(jsonPath("$.deliveries[0].anomalyCount").value(2))
                .andExpect(jsonPath("$.deliveries[0].lowMarginCount").value(1))
                .andExpect(jsonPath("$.deliveries[0].overpaidCount").value(1))
                .andExpect(jsonPath("$.deliveries[0].linesPurchaseValue").value(260.0))
                .andExpect(jsonPath("$.deliveries[0].lines[?(@.itm8 == '" + ABOVE_THRESHOLD + "')].anomalies[0]")
                        .value("OVERPAID"))
                .andExpect(jsonPath("$.deliveries[0].lines[?(@.itm8 == '" + ABOVE_THRESHOLD
                        + "')].overpaid.referencePrice").value(5.0))
                .andExpect(jsonPath("$.deliveries[0].lines[?(@.itm8 == '" + ABOVE_THRESHOLD + "')].lossValue")
                        .value(30.0));

        // Nomenklatura z listy tego raportu zdejmuje anomalie, więc przyjęcie znika.
        mvc.perform(put("/api/stores/" + store + "/reports/exclusions/LOW_MARGIN/nomenclatures").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"5701\"]}"))
                .andExpect(status().isOk());
        mvc.perform(get(url()).cookie(owner)).andExpect(jsonPath("$.deliveries", hasSize(0)));
    }

    @Test
    void articleMarginsTakePurchasePriceAfterCorrections() throws Exception {
        requiredMargin("57", "50");
        // Bon 10 zł za sztukę, korekta obniża wartość o 20 zł: cena zakupu 8 zł, marża przy 12,50 zł 36%.
        catalogArticle(ON_THRESHOLD, "5900000000401", "12.50", "57 01 01", null, null);
        String delivery = delivery(ON_THRESHOLD, 10, "10", "100.00", "12.50", "570101");
        correction(delivery, ON_THRESHOLD, "0", "-20.00");
        // Korekta zdjęła cały towar z ostatniego przyjęcia: liczy się wcześniejsze po 11 zł.
        catalogArticle(ABOVE_THRESHOLD, "5900000000402", "12.50", "57 01 01", null, null);
        delivery(ABOVE_THRESHOLD, 30, "10", "110.00", "12.50", "570101");
        String wrong = delivery(ABOVE_THRESHOLD, 5, "10", "50.00", "12.50", "570101");
        correction(wrong, ABOVE_THRESHOLD, "-10", "-50.00");

        mvc.perform(get("/api/stores/" + store + "/reports/article-margins").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].purchasePrice").value(8.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].marginPercent").value(36.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ABOVE_THRESHOLD + "')].purchasePrice").value(11.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ABOVE_THRESHOLD + "')].lastPurchaseDate")
                        .value(today.minusDays(30) + "T10:00:00"));
    }

    @Test
    void verifiedArticlesStayVerifiedUntilPricesChange() throws Exception {
        requiredMargin("57", "30");
        catalogArticle(ON_THRESHOLD, "5900000000301", "11.00", "57 01 01", null, null);
        delivery(ON_THRESHOLD, 10, "10", "100.00", "11.00", "570101");
        // Ostatnia dostawa ponad 3 miesiące temu i brak sprzedaży: artykuł jest zbędny w raporcie.
        catalogArticle(OLD, "5900000000302", "11.00", "57 01 01", null, null);
        delivery(OLD, 100, "10", "100.00", "11.00", "570101");
        String articles = "/api/stores/" + store + "/reports/article-margins";

        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(ON_THRESHOLD)))
                .andExpect(jsonPath("$.items[0].verification").isEmpty());

        String json = mvc.perform(post(articles + "/verifications").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items":[{"itm8":"%s","salePrice":11.00,"purchasePrice":10.0000,"marginPercent":9.09,
                                           "lastPurchaseDate":"%sT10:00:00"}],
                                 "note":"cena z gazetki konkurencji"}""".formatted(ON_THRESHOLD, today.minusDays(10))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(json, "$[0]");
        mvc.perform(get(articles).cookie(owner))
                .andExpect(jsonPath("$.items[0].verification.id").value(id))
                .andExpect(jsonPath("$.items[0].verification.note").value("cena z gazetki konkurencji"))
                .andExpect(jsonPath("$.items[0].verification.verifiedBy").isNotEmpty());

        // Cofnięcie i przywrócenie.
        mvc.perform(post(articles + "/verifications/cancel").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + id + "\"]}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.items[0].verification").isEmpty());
        mvc.perform(post(articles + "/verifications/restore").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + id + "\"]}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.items[0].verification.id").value(id));

        // Kolejna dostawa, nawet po tej samej cenie: weryfikacja nie obowiązuje, artykuł wraca do kontroli.
        delivery(ON_THRESHOLD, 2, "10", "100.00", "11.00", "570101");
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.items[0].verification").isEmpty());
    }

    @Test
    void currentPromotionsSkipLeaflet() throws Exception {
        requiredMargin("57", "30");
        // Promocja z kasy 11 zł przy zakupie 10 zł: marża 9,09%, zwykła 15 zł daje 33,33%.
        catalogArticle(LISTED, "5900000000201", "15.00", "57 01 01", null, null);
        jdbc.update("update products set promo_price = 11.00, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(2), today.plusDays(5), LISTED);
        delivery(LISTED, 5, "10", "100.00", "15.00", "570101");
        // Promocja z gazetki (utrzymanie cen centrali) nie trafia do raportu.
        catalogArticle(LEAFLET, "5900000000202", "15.00", "57 01 01", null, null);
        jdbc.update("update products set promo_price = 11.00, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(2), today.plusDays(5), LEAFLET);
        delivery(LEAFLET, 5, "10", "100.00", "15.00", "570101");
        leaflet(LEAFLET);
        // Bez promocji nie ma go w raporcie.
        catalogArticle(ON_THRESHOLD, "5900000000203", "15.00", "57 01 01", null, null);
        delivery(ON_THRESHOLD, 5, "10", "100.00", "15.00", "570101");

        mvc.perform(get("/api/stores/" + store + "/reports/current-promotions").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leafletSkipped").value(1))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].itm8").value(LISTED))
                .andExpect(jsonPath("$.items[0].promoPrice").value(11.0))
                .andExpect(jsonPath("$.items[0].promoSource").value("TILL"))
                .andExpect(jsonPath("$.items[0].promoMargin").value(9.09))
                .andExpect(jsonPath("$.items[0].marginPercent").value(33.33));
    }

    @Test
    void articleMarginsSkipArticlesMissingFromLatestCatalogAndShowPromotionAboveRegular() throws Exception {
        requiredMargin("57", "30");
        // EAN przeszedł na nowy ITM8: stary artykuł zabrakł w najnowszej kartotece i zostaje ze starą ceną 2,99 zł.
        catalogArticle(ON_THRESHOLD, "5907589849158", "3.99", "57 01 01", (short) 1, "3.00");
        sold(ON_THRESHOLD);
        String older = productImport(today.minusDays(20) + " 07:00");
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, sale_price, purchase_price, nomenclature, vat_code,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, '5907589849158', 'Artykuł', 2.99, 2.40, '57 01 01', 1, ?::uuid, ?::uuid)""",
                store, OLD, older, older);
        sold(OLD);
        // Sezonowa promocja z listy droższa od ceny zwykłej (kasa sprzedaje po 19,99 zł) i tak jest promocją.
        catalogArticle(LISTED, "5902451065162", "19.99", "57 01 01", (short) 6, "8.99");
        delivery(LISTED, 3, "12", "200.28", "19.99", "570101");
        String promotions = jdbc.queryForObject("""
                insert into promotion_imports (store_id, file_name, total_rows) values (?::uuid, 'Taryfy.pdf', 1)
                returning id""", String.class, store);
        promotion(promotions, LISTED, "16.99", "19.99");

        mvc.perform(get("/api/stores/" + store + "/reports/article-margins").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(ON_THRESHOLD, LISTED)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].salePrice").value(16.99))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].promoPrice").value(19.99))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].promoSource").value("LIST"));
        // Aktualne promocje pokazują tylko obniżki.
        mvc.perform(get("/api/stores/" + store + "/reports/current-promotions").cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    void shelfPricesCheckLeafletCadencierAndRequiredMargin() throws Exception {
        requiredMargin("57", "30");
        // Gazetka 11 zł i promocja z kasy 11 zł: zgodna, nie ma jej w raporcie.
        catalogArticle(LEAFLET, "5900000000601", "15.00", "57 01 01", null, null);
        jdbc.update("update products set promo_price = 11.00, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(2), today.plusDays(5), LEAFLET);
        delivery(LEAFLET, 5, "10", "100.00", "15.00", "570101");
        leaflet(LEAFLET, "11.00");
        // Gazetka 11 zł, a na kasie promocja 12 zł: drożej niż w gazetce.
        catalogArticle(LISTED, "5900000000602", "15.00", "57 01 01", null, null);
        jdbc.update("update products set promo_price = 12.00, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(2), today.plusDays(5), LISTED);
        delivery(LISTED, 5, "10", "100.00", "15.00", "570101");
        leaflet(LISTED, "11.00");
        // Gazetka -20% od ceny zwykłej 10 zł, a na kasie dalej 10 zł: powinno być 8 zł.
        catalogArticle(SMALL_DROP, "5900000000603", "10.00", "57 01 01", null, null);
        delivery(SMALL_DROP, 5, "10", "50.00", "10.00", "570101");
        leaflet(SMALL_DROP, "-0.2");
        // Cadencier 12,99 zł (CENA_CAD, bez pliku TOP), na kasie 12,30 zł: za tanio; drugi po cenie cadencier w normie.
        catalogArticle(OTHER_REGION, "5900000000604", "12.30", "57 02 01", (short) 1, "12.00");
        sold(OTHER_REGION);
        catalogArticle(CORRECTED, "5900000000605", "12.30", "57 02 01", (short) 1, "12.00");
        sold(CORRECTED);
        jdbc.update("update products set cadencier_price = 12.99 where store_id = ?::uuid and itm8 = ?", store,
                OTHER_REGION);
        jdbc.update("update products set cadencier_price = 12.30 where store_id = ?::uuid and itm8 = ?", store,
                CORRECTED);
        String cadencier = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, total_rows)
                values (?::uuid, 'obecne w cad.xlsx', 2) returning id""", String.class, store);
        for (String itm8 : List.of(OTHER_REGION, CORRECTED)) {
            jdbc.update("insert into cadencier_items (store_id, itm8, ean, import_id) values (?::uuid, ?, null, ?::uuid)",
                    store, itm8, cadencier);
        }
        // Zakup 10 zł bez VAT-u: 14,20 zł daje 29,58% przy wymaganych 30% (cena dla wymaganej 14,29 zł), 14,29 zł w normie.
        catalogArticle(ON_THRESHOLD, "5900000000606", "14.20", "57 01 01", null, null);
        delivery(ON_THRESHOLD, 5, "10", "100.00", "14.20", "570101");
        catalogArticle(ABOVE_THRESHOLD, "5900000000607", "14.29", "57 01 01", null, null);
        delivery(ABOVE_THRESHOLD, 5, "10", "100.00", "14.29", "570101");
        // Własna promocja sklepu 10,50 zł przy zakupie 10 zł: marża na półce 4,76%.
        catalogArticle(NO_MARGIN, "5900000000608", "15.00", "57 01 01", null, null);
        jdbc.update("update products set promo_price = 10.50, promo_from = ?::date, promo_to = ?::date where itm8 = ?",
                today.minusDays(2), today.plusDays(5), NO_MARGIN);
        delivery(NO_MARGIN, 5, "10", "100.00", "15.00", "570101");

        String shelf = "/api/stores/" + store + "/reports/shelf-prices";
        mvc.perform(get(shelf).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leafletMatching").value(1))
                .andExpect(jsonPath("$.items[*].itm8",
                        containsInAnyOrder(LISTED, SMALL_DROP, OTHER_REGION, ON_THRESHOLD, NO_MARGIN)))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].rule").value("LEAFLET"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].shelfPrice").value(12.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].minimumPrice").value(11.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].difference").value(-1.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + LISTED + "')].leafletNumber").value("44/2026"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + SMALL_DROP + "')].minimumPrice").value(8.0))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + OTHER_REGION + "')].rule").value("CADENCIER"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + OTHER_REGION + "')].minimumPrice").value(12.99))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + OTHER_REGION + "')].cadencierSource").value("CATALOG"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + OTHER_REGION + "')].lostValue").value(2.76))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].rule").value("MARGIN"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].shelfMargin").value(29.58))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + ON_THRESHOLD + "')].minimumPrice").value(14.29))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].shelfPrice").value(10.5))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].promoSource").value("TILL"))
                .andExpect(jsonPath("$.items[?(@.itm8 == '" + NO_MARGIN + "')].shelfMargin").value(4.76));
        // Odchylenie 1 punkt: 29,58% przy wymaganych 30% już w normie.
        mvc.perform(get(shelf + "?minGap=1").cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8",
                        containsInAnyOrder(LISTED, SMALL_DROP, OTHER_REGION, NO_MARGIN)));
        mvc.perform(get(shelf + "?minGap=-1").cookie(owner)).andExpect(status().isBadRequest());

        // Oznaczony jako „nie poprawiamy” znika z raportu; powód zerówek do tego raportu nie pasuje.
        String marked = "/api/stores/" + store + "/reports/excluded-articles/SHELF_PRICE";
        mvc.perform(post(marked).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + NO_MARGIN + "\"],\"reason\":\"BLOCKED\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(marked).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + NO_MARGIN + "\"],\"reason\":\"NOT_FIXED\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(shelf + "?minGap=1").cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(LISTED, SMALL_DROP, OTHER_REGION)));
    }

    /** Sprzedaż artykułu w bieżącym miesiącu (sumy miesięczne). */
    private void sold(String itm8) {
        jdbc.update("""
                insert into sales_monthly (store_id, month, itm8, quantity, cost_value, sale_value_gross,
                    sale_value_net, margin_value)
                values (?::uuid, ?::date, ?, 4, 40, 49.2, 40, 0)""", store, today.withDayOfMonth(1), itm8);
    }

    /** Artykuł kartoteki z nomenklaturą, kodem VAT i ceną zakupu. */
    private void catalogArticle(String itm8, String ean, String salePrice, String nomenclature, Short vatCode,
            String purchasePrice) {
        product(itm8, salePrice);
        jdbc.update("""
                update products set ean = ?, nomenclature = ?, vat_code = ?, purchase_price = ?::numeric, active = true
                where store_id = ?::uuid and itm8 = ?""", ean, nomenclature, vatCode, purchasePrice, store, itm8);
    }

    private void gaps(String low, String high) {
        jdbc.update("insert into low_margin_settings (store_id, low_gap, high_gap) values (?::uuid, ?::numeric, ?::numeric)",
                store, low, high);
    }

    private String url() {
        return "/api/stores/" + store + "/reports/low-margins";
    }

    /** Rejon 57 z dwiema rodzinami i podrodzinami, bo marża obowiązuje tylko na nomenklaturze sklepu. */
    private void createNomenclature() {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 5, 5, 0, 0) returning id""", String.class, store);
        for (String code : List.of("57", "5701", "570101", "5702", "570201")) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                    values (?::uuid, ?, ?, (select id from nomenclatures where store_id = ?::uuid and code = ?), ?,
                        ?::uuid)""", store, code,
                    code.length() == 2 ? "REGION" : code.length() == 4 ? "FAMILY" : "SUBFAMILY", store,
                    code.substring(0, code.length() - 2), "Pozycja " + code, nomenclatureImport);
        }
    }

    private void requiredMargin(String code, String margin) {
        jdbc.update("insert into nomenclature_margins (store_id, code, margin_percent) values (?::uuid, ?, ?::numeric)",
                store, code, margin);
    }

    private void promotion(String importId, String itm8, String regular, String promo) {
        jdbc.update("""
                insert into promotions (store_id, itm8, name, start_date, end_date, regular_sale_price, promo_price,
                    first_import_id, last_import_id)
                values (?::uuid, ?, 'Promocja', ?::date, ?::date, ?::numeric, ?::numeric, ?::uuid, ?::uuid)""",
                store, itm8, today.minusDays(10), today.plusDays(10), regular, promo, importId, importId);
    }

    private void tillPromotion(String itm8, String regular, String promo) {
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?::date, ?::date, ?::numeric, ?::numeric, now())""",
                store, itm8, today.minusDays(10), today.plusDays(10), promo, regular);
    }

    /** Cena zwykła ze sprzedaży w miesiącu przyjęcia. */
    private void monthPrice(String itm8, double price) {
        jdbc.update("""
                insert into sales_month_prices (store_id, itm8, month, price, sale_days)
                values (?::uuid, ?, ?::date, ?, 20)""",
                store, itm8, today.minusDays(5).withDayOfMonth(1), price);
    }

    private void leaflet(String itm8) {
        leaflet(itm8, null);
    }

    /** Pozycja gazetki 44/2026 z ceną (kwota albo od -1 do 0 rabat od ceny zwykłej). */
    private void leaflet(String itm8, String price) {
        if (leafletId == null) {
            leafletId = jdbc.queryForObject("""
                    insert into promo_leaflets (store_id, year, week, file_name, line_count)
                    values (?::uuid, 2026, 44, 'gazetka.xlsx', 1) returning id""", String.class, store);
        }
        jdbc.update("""
                insert into promo_leaflet_lines (leaflet_id, line_no, date_from, date_to, itm8, ean, name, price)
                values (?::uuid, ?, ?::date, ?::date, ?, '5900000000000', 'Gazetka', ?::numeric)""",
                leafletId, ++leafletLines, today.minusDays(10), today.plusDays(10), itm8, price);
    }

    /** Kartoteka to jeden raport: wszystkie artykuły testu są w tym samym, najnowszym imporcie. */
    private String productImport() {
        if (productImport == null) {
            productImport = productImport(today + " 07:00");
        }
        return productImport;
    }

    private String productImport(String generatedAt) {
        return jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'BAZA.xlsx', ?::timestamp, 1, 1, 0, 0, 0) returning id""",
                String.class, store, generatedAt);
    }

    private void product(String itm8, String salePrice) {
        String productImport = productImport();
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, sale_price, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, '5900000000000', 'Artykuł', ?::numeric, ?::uuid, ?::uuid)""",
                store, itm8, salePrice, productImport, productImport);
    }

    private String delivery(String itm8, int daysAgo, String quantity, String purchaseValue, String salePrice,
            String nomenclature) {
        String id = document("PZ", daysAgo);
        line(id, itm8, quantity, purchaseValue, salePrice, nomenclature, 0);
        return id;
    }

    private void correction(String deliveryId, String itm8, String quantity, String purchaseValue) {
        String id = document("WZ", 1);
        line(id, itm8, quantity, purchaseValue, null, null, 0);
        jdbc.update("""
                insert into delivery_corrections (id, delivery_id, correction_id, linked_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", deliveryId, id);
    }

    private String document(String type, int daysAgo) {
        return jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, supplier_code, supplier_name,
                    line_count, purchase_value, sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, '100', 'Dostawca 100', 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                String.class, store, type, String.valueOf(nextNumber++), today.minusDays(daysAgo) + " 10:00",
                documentImport, documentImport);
    }

    private void line(String documentId, String itm8, String quantity, String purchaseValue, String salePrice,
            String nomenclature, int vatRate) {
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, supplier_code, quantity, purchase_value,
                    sale_price_document, nomenclature_code, vat_rate)
                values (?::uuid, 1, ?, '100', ?::numeric, ?::numeric, ?::numeric, ?, ?)""",
                documentId, itm8, quantity, purchaseValue, salePrice, nomenclature, vatRate);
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
