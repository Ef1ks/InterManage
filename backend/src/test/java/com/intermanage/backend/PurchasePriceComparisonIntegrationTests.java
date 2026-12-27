package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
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
 * Porównanie cen zakupu w sklepach: ceny z przyjęć PZ okresu, w sklepie różne ceny od najniższej, towar po EAN-ie,
 * a wagowy (rejony 32-35, kod wagi inny w każdym sklepie) dopiero po połączeniu artykułów sklepów.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PurchasePriceComparisonIntegrationTests {

    private static final String MILK_EAN = "5900000000017";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private final LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
    private Cookie owner;
    private String ours;
    private String theirs;
    private int nextNumber = 500000;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        ours = createStore();
        theirs = createStore();
    }

    @Test
    void comparesPurchasePricesByEanAndWeightedArticlesAfterLinking() throws Exception {
        product(ours, "0000000000301", MILK_EAN, "MLEKO 2%", "01 01 01");
        product(theirs, "0000000000302", MILK_EAN, "MLEKO 2% LACIATE", "01 01 01");
        // Ser na wagę: w każdym sklepie inny kod wagi i inny ITM8.
        product(ours, "0000000003301", "2330100000000", "SER GOUDA WAGA", "33 01 01");
        product(theirs, "0000000003302", "2330200000000", "GOUDA NA WAGE", "33 01 01");

        // U nas mleko dwa razy po 2,49 i raz po 2,59; gratis (wartość 0) i dostawa sprzed okresu się nie liczą.
        delivery(ours, 3, "0000000000301", MILK_EAN, "10", "24.90");
        delivery(ours, 5, "0000000000301", MILK_EAN, "20", "49.80");
        String expensive = delivery(ours, 7, "0000000000301", MILK_EAN, "10", "25.90");
        delivery(ours, 8, "0000000000301", MILK_EAN, "5", "0");
        delivery(ours, 60, "0000000000301", MILK_EAN, "10", "19.90");
        delivery(theirs, 4, "0000000000302", MILK_EAN, "12", "28.68");
        delivery(ours, 2, "0000000003301", "2330100000000", "3.5", "87.50");
        delivery(theirs, 2, "0000000003302", "2330200000000", "4", "92.00");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs;
        mvc.perform(get(url + "&query=mleko").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stores[0].id").value(ours))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].ean").value(MILK_EAN))
                .andExpect(jsonPath("$.rows[0].name").value("MLEKO 2%"))
                .andExpect(jsonPath("$.rows[0].weighted").value(false))
                .andExpect(jsonPath("$.rows[0].cells[0].prices.length()").value(2))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(2.49))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].deliveries.length()").value(2))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[1].price").value(2.59))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[1].deliveries[0].documentId").value(expensive))
                .andExpect(jsonPath("$.rows[0].cells[1].itm8").value("0000000000302"))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(2.39))
                // 2,49 wobec 2,39: o 4,2% drożej.
                .andExpect(jsonPath("$.rows[0].spread").value(4.2));

        // Ser bez połączenia: dwa wiersze, oba do połączenia.
        mvc.perform(get(url + "&view=TO_LINK").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.rows[0].weighted").value(true));
        String candidates = mvc.perform(get("/api/stores/" + ours + "/reports/purchase-prices/link-candidates?from="
                        + today.minusDays(30) + "&to=" + today + "&stores=" + ours + "&stores=" + theirs
                        + "&sourceStore=" + ours + "&itm8=3301").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].storeId").value(theirs))
                .andReturn().getResponse().getContentAsString();
        List<String> itm8s = JsonPath.read(candidates, "$[0].candidates[*].itm8");
        assertThat(itm8s).containsExactly("0000000003302");

        mvc.perform(post("/api/stores/" + ours + "/article-links").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":\"" + ours + "\",\"itm8\":\"3301\",\"linkedStoreId\":\"" + theirs
                                + "\",\"linkedItm8\":\"3302\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get(url + "&nomenclatures=33").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].linked").value(true))
                .andExpect(jsonPath("$.rows[0].name").value("SER GOUDA WAGA"))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(25.00))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(23.00))
                .andExpect(jsonPath("$.rows[0].cells[1].linkId").isNotEmpty());
        mvc.perform(get(url + "&view=TO_LINK").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // Strony: jeden wiersz na stronę, sortowanie po różnicy cen (ser 8,7%, mleko 4,2%).
        mvc.perform(get(url + "&sort=SPREAD&limit=1").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.rows[0].name").value("SER GOUDA WAGA"));
        mvc.perform(get(url + "&sort=SPREAD&limit=1&offset=1").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.rows[0].name").value("MLEKO 2%"));

        // Bon przyjęcia przez raport (sklep przyjęcia w adresie, bo kolumny to różne sklepy).
        mvc.perform(get("/api/stores/" + ours + "/reports/purchase-prices/stores/" + ours + "/documents/" + expensive
                        + "/delivery-note").cookie(owner))
                .andExpect(status().isOk());
    }

    @Test
    void showsCatalogPriceWithPromotionOutsideLeafletAndBrands() throws Exception {
        product(ours, "0000000000301", MILK_EAN, "MLEKO 2%", "01 01 01");
        product(theirs, "0000000000302", MILK_EAN, "MLEKO 2% LACIATE", "01 01 01");
        product(ours, "0000000003301", "2433440000000", "LOPATKA BEZ KOSCI SWIEZA", "24 03 01");
        product(theirs, "0000000003302", "2433580000000", "LOPATKA BEZ KOSCI SWIEZA", "24 03 02");
        jdbc.update("update products set brand = 'WIEPRZOWE' where store_id = ?::uuid and itm8 = '0000000003301'", ours);
        jdbc.update("update products set brand = 'WOLOWINA' where store_id = ?::uuid and itm8 = '0000000003302'",
                theirs);
        delivery(ours, 3, "0000000000301", MILK_EAN, "10", "24.90");
        delivery(theirs, 3, "0000000000302", MILK_EAN, "10", "23.90");
        delivery(ours, 2, "0000000003301", "2433440000000", "4", "46.00");
        delivery(theirs, 2, "0000000003302", "2433580000000", "4", "184.00");
        // U nas kartoteka trzyma cenę promocji (9,99), zwykła 12,49 jest w pliku kasy; w drugim sklepie promocja obok.
        tillPromotion(ours, "0000000000301", "9.99", "12.49");
        tillPromotion(theirs, "0000000000302", "8.49", "9.99");
        jdbc.update("""
                update products set promo_price = 8.49, promo_from = ?, promo_to = ?
                where store_id = ?::uuid and itm8 = '0000000000302'""", today.minusDays(2), today.plusDays(2), theirs);

        String period = "from=" + today.minusDays(30) + "&to=" + today + "&stores=" + ours + "&stores=" + theirs;
        String url = "/api/stores/" + ours + "/reports/purchase-prices?" + period;
        mvc.perform(get(url + "&query=mleko").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].cells[0].salePrice").value(12.49))
                .andExpect(jsonPath("$.rows[0].cells[0].promo.price").value(9.99))
                .andExpect(jsonPath("$.rows[0].cells[0].promo.to").value(today.plusDays(2).toString()))
                .andExpect(jsonPath("$.rows[0].cells[1].salePrice").value(9.99))
                .andExpect(jsonPath("$.rows[0].cells[1].promo.price").value(8.49));

        // Artykuł w dzisiejszej gazetce: zostaje cena zwykła, bez promocji. Gazetka skończona nic nie zmienia.
        leaflet(ours, today.minusDays(1), today.plusDays(5));
        leaflet(theirs, today.minusDays(20), today.minusDays(10));
        mvc.perform(get(url + "&query=mleko").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].cells[0].salePrice").value(12.49))
                .andExpect(jsonPath("$.rows[0].cells[0].promo").isEmpty())
                .andExpect(jsonPath("$.rows[0].cells[1].promo.price").value(8.49));

        // Ta sama nazwa, inny gatunek: marka w wierszu, w wyszukiwaniu i przy kandydacie do połączenia.
        mvc.perform(get(url + "&query=wieprzowe").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].brand").value("WIEPRZOWE"))
                .andExpect(jsonPath("$.rows[0].cells[0].salePrice").value(9.99))
                .andExpect(jsonPath("$.rows[0].cells[0].promo").isEmpty())
                .andExpect(jsonPath("$.rows[0].cells[1].salePrice").isEmpty());
        mvc.perform(get("/api/stores/" + ours + "/reports/purchase-prices/link-candidates?" + period + "&sourceStore="
                        + ours + "&itm8=3301").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].candidates[0].brand").value("WOLOWINA"))
                .andExpect(jsonPath("$[0].candidates[0].nomenclature").value("240302"));
    }

    @Test
    void showsArticlesBoughtOnlyInOneStore() throws Exception {
        product(ours, "0000000000301", MILK_EAN, "MLEKO 2%", "01 01 01");
        product(theirs, "0000000000302", MILK_EAN, "MLEKO 2% LACIATE", "01 01 01");
        product(ours, "0000000000401", "5901111111114", "CHLEB RAZOWY", "02 01 01");
        product(theirs, "0000000000502", "5902222222225", "SOK JABLKOWY", "03 01 01");
        delivery(ours, 3, "0000000000301", MILK_EAN, "10", "24.90");
        delivery(theirs, 3, "0000000000302", MILK_EAN, "10", "23.90");
        delivery(ours, 4, "0000000000401", "5901111111114", "10", "35.00");
        delivery(theirs, 4, "0000000000502", "5902222222225", "6", "27.00");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs + "&view=ONLY";
        mvc.perform(get(url + "&onlyStore=" + ours).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].name").value("CHLEB RAZOWY"))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(3.5))
                .andExpect(jsonPath("$.rows[0].cells[1].prices.length()").value(0));
        mvc.perform(get(url + "&onlyStore=" + theirs).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].name").value("SOK JABLKOWY"));
        // Bez sklepu: kupione w którymkolwiek jednym.
        mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // Sklep spoza kolumn raportu.
        mvc.perform(get(url + "&onlyStore=" + createStore()).cookie(owner))
                .andExpect(status().isBadRequest());
    }

    @Test
    void joinsMulticodesWithPackSizeFlagsPackMismatchAndFiltersCadencier() throws Exception {
        // Jogurt: u nas sztuka, a 4-pak to nasz multikod z 4 szt.; drugi sklep przyjmuje 4-pak jako sztukę.
        product(ours, "0000000000601", "5904444444442", "JOGURT 150G", "01 02 01");
        String codes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows)
                values (?::uuid, 'Multikody.xlsx', now(), 1) returning id""", String.class, ours);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, sale_pack, first_import_id, last_import_id)
                values (?::uuid, '0000000000601', '5905555555559', false, 4, ?::uuid, ?::uuid)""",
                ours, codes, codes);
        product(theirs, "0000000000602", "5905555555559", "JOGURT 4X150G", "01 02 01");
        delivery(ours, 3, "0000000000601", "5904444444442", "24", "36.00");
        delivery(theirs, 3, "0000000000602", "5905555555559", "6", "34.80");
        // Kawa: połączona ręcznie, bez danych o opakowaniu, a cena 4 razy wyższa: do sprawdzenia opakowania.
        product(ours, "0000000000701", "5906666666661", "KAWA 250G", "01 03 01");
        product(theirs, "0000000000702", "5907777777772", "KAWA ZESTAW 4X250G", "01 03 01");
        delivery(ours, 3, "0000000000701", "5906666666661", "10", "120.00");
        delivery(theirs, 3, "0000000000702", "5907777777772", "5", "241.00");
        jdbc.update("""
                insert into article_store_links (id, store_id, itm8, linked_store_id, linked_itm8, created_at)
                values (gen_random_uuid(), ?::uuid, '0000000000701', ?::uuid, '0000000000702', now())""",
                ours, theirs);
        // Cadencier: tylko nasza kawa.
        String cadencier = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, total_rows) values (?::uuid, 'cad.xlsx', 1)
                returning id""", String.class, ours);
        jdbc.update("insert into cadencier_items (store_id, itm8, import_id) values (?::uuid, ?, ?::uuid)",
                ours, "0000000000701", cadencier);
        jdbc.update("update products set cadencier_price = 11.50 where store_id = ?::uuid and itm8 = ?",
                ours, "0000000000701");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs;
        // 4-pak drugiego sklepu po 5,80 zł to 1,45 zł za sztukę.
        mvc.perform(get(url + "&query=jogurt").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].packFactor").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(1.5))
                .andExpect(jsonPath("$.rows[0].cells[1].packFactor").value(4))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(1.45))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].deliveries[0].price").value(5.8))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].deliveries[0].packFactor").value(4))
                .andExpect(jsonPath("$.rows[0].packSuspect").value(false))
                .andExpect(jsonPath("$.rows[0].spread").value(3.4));
        // Wyszukiwanie po multikodzie.
        mvc.perform(get(url + "&query=5905555555559").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));

        String pack = mvc.perform(get(url + "&view=PACK").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].name").value("KAWA 250G"))
                .andExpect(jsonPath("$.rows[0].packSuspect").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat((Object) JsonPath.read(pack, "$.rows[0].spread")).isNull();

        mvc.perform(get(url + "&cadencier=IN").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cadencier").value(true))
                .andExpect(jsonPath("$.rows[0].cells[0].cadencierPrice").value(11.5));
        mvc.perform(get(url + "&cadencier=OUT").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].name").value("JOGURT 150G"));
    }

    @Test
    void sameNationalItm8KeepsUnitAndFlagsContradictoryMulticodePack() throws Exception {
        // Ogórki luz: ten sam krajowy ITM8 w obu sklepach, a wiaderko 6 kg to u nas multikod 6 szt., u nich 1 szt.
        // Bez ITM8 przed multikodem ich 6,50 zł/kg wychodziło 1,08 zł „taniej”.
        String codes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows)
                values (?::uuid, 'Multikody.xlsx', now(), 1) returning id""", String.class, ours);
        String theirCodes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows)
                values (?::uuid, 'Multikody.xlsx', now(), 1) returning id""", String.class, theirs);
        product(ours, "0000003370361", "0000000219527", "OGORKI KISZONE LUZ", "14 02 02");
        product(theirs, "0000003370361", "0000000219527", "OGORKI KWASZONE LUZ", "14 02 02");
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, sale_pack, first_import_id, last_import_id)
                values (?::uuid, '0000003370361', '5907783266379', false, 6, ?::uuid, ?::uuid),
                       (?::uuid, '0000003370361', '5907783266379', false, 1, ?::uuid, ?::uuid)""",
                ours, codes, codes, theirs, theirCodes, theirCodes);
        delivery(ours, 3, "0000003370361", "0000000219527", "30", "195.00");
        delivery(theirs, 3, "0000003370361", "0000000219527", "32", "208.00");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs + "&query=ogorki";
        mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cells[1].packFactor").value(1))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(6.5))
                .andExpect(jsonPath("$.rows[0].packSuspect").value(true));
    }

    @Test
    void skipsOutlierDeliveriesAndFiltersOutBaseSupplier() throws Exception {
        product(ours, "0000000000801", "5908888888883", "GROSZEK 400G", "01 04 01");
        product(theirs, "0000000000801", "5908888888883", "GROSZEK 400G", "01 04 01");
        // U nas dwie dostawy po 3,59 i jedna po 0,41 (gratis rozpisany na bonie): nie liczy się do porównania.
        delivery(ours, 3, "0000000000801", "5908888888883", "40", "143.60", "SCAPR POLSKA SP.Z.O.O.");
        delivery(ours, 5, "0000000000801", "5908888888883", "40", "143.60", "SCAPR POLSKA SP.Z.O.O.");
        delivery(ours, 7, "0000000000801", "5908888888883", "972", "398.52", "SCAPR POLSKA SP.Z.O.O.");
        delivery(theirs, 3, "0000000000801", "5908888888883", "40", "143.60", "SCAPR POLSKA SP.Z.O.O.");
        delivery(theirs, 4, "0000000000801", "5908888888883", "10", "34.90", "DABEX");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs + "&query=groszek";
        mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(0.41))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].outlier").value(true))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[1].price").value(3.59))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[1].outlier").value(false))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(3.49))
                // 3,59 wobec 3,49, a nie 3,49 wobec 0,41.
                .andExpect(jsonPath("$.rows[0].spread").value(2.9));

        // Bez bazy: u nas nic nie zostaje, w drugim sklepie tylko DABEX.
        mvc.perform(get(url + "&suppliers=WITHOUT_SCAPR").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].prices.length()").value(0))
                .andExpect(jsonPath("$.rows[0].cells[1].prices.length()").value(1))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(3.49));
    }

    /**
     * Baza (538, 88110) sprzedaje ten sam towar w okresie w różnych cenach (promocja, cennik): różnica, przy której
     * najniższa cena każdego sklepu jest z bazy, znika z filtrem {@code WITHOUT_BASE_DIFFERENCES}. Gdy któryś sklep
     * kupił najtaniej u innego dostawcy, różnica zostaje.
     */
    @Test
    void hidesDifferencesCausedOnlyByBasePriceInPeriod() throws Exception {
        String beerEan = "5901234123457";
        String riceEan = "5900000000022";
        product(ours, "0000000000901", beerEan, "PIWO 0,5L", "70 01 01");
        product(theirs, "0000000000901", beerEan, "PIWO 0,5L", "70 01 01");
        product(ours, "0000000000902", riceEan, "RYZ 1KG", "01 05 01");
        product(theirs, "0000000000902", riceEan, "RYZ 1KG", "01 05 01");
        // Piwo: oba sklepy z bazy alkoholu, tylko w innych dniach (3,20 i promocyjne 2,90).
        delivery(ours, 10, "0000000000901", beerEan, "24", "76.80", "SCAPR CNUF88110", "0088110");
        delivery(theirs, 3, "0000000000901", beerEan, "24", "69.60", "SCAPR CNUF88110", "88110");
        // Ryż: u nas z bazy 4,50, w drugim sklepie taniej od innego dostawcy (4,20).
        delivery(ours, 5, "0000000000902", riceEan, "10", "45.00", "SCAPR POLSKA SP.Z.O.O.", "538");
        delivery(theirs, 5, "0000000000902", riceEan, "10", "42.00", "DABEX", "1234");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs + "&view=DIFFERENT&sort=EAN";
        mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get(url + "&suppliers=WITHOUT_BASE_DIFFERENCES").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].ean").value(riceEan));
    }

    /**
     * 10025, 10.12.2026: lokalny ITM8 99018293 (AJVAR PIKANTNY) dostał serek, przyjęty po 2,63 zł, a z kartoteki
     * następnego dnia kod zniknął. Przyjęcie serka szło do wiersza ajvaru, bo EAN brał się z kartoteki po ITM8.
     */
    @Test
    void lineUnderReusedItm8GoesByItsOfficialEanAndNeverByStoreCode() throws Exception {
        String ajvarEan = "5319991876712";
        String cheeseEan = "5900531000539";
        String older = productImport(ours, today.minusDays(1));
        String latest = productImport(ours, today);
        catalogProduct(ours, "0000099018293", ajvarEan, "AJVAR PIKANTNY", older);
        catalogProduct(ours, "0000005891421", cheeseEan, "SEREK Z CZOSNKIEM", latest);
        jdbc.update("""
                insert into article_epochs (store_id, itm8, until_day, eans, name)
                values (?::uuid, '0000099018293', ?::date, array['5319991876712'], 'AJVAR PIKANTNY')""",
                ours, today.minusDays(1));
        product(theirs, "0000099036016", ajvarEan, "AJVAR PIKANTNY 300G", "01 24 14");
        product(theirs, "0000005891421", cheeseEan, "SEREK Z CZOSNKIEM", "25 43 16");

        delivery(ours, 10, "0000099018293", ajvarEan, "6", "104.40");
        delivery(ours, 1, "0000099018293", cheeseEan, "5", "13.15");
        // Pod tym samym kodem jeszcze towar z nieznanym EAN-em i towar z kodem wagi: osobno, bez łączenia.
        delivery(ours, 1, "0000099018293", "5901234123457", "2", "10.00");
        delivery(ours, 1, "0000099018293", "2412345000000", "1", "7.00");
        // ITM8 bazy spoza kartoteki z kodem sklepu: do artykułu, który ma ten kod od raportu z dnia przyjęcia (2 dni
        // zapasu), a przyjęcie sprzed tego jest osobnym towarem, bo kod mógł wtedy mieć inny artykuł.
        catalogProduct(ours, "0000000099777", "0000000219200", "BANAN LUZ", latest);
        delivery(ours, 1, "0000003282330", "0000000219200", "10", "43.00");
        delivery(ours, 10, "0000003282330", "0000000219200", "10", "41.00");
        delivery(theirs, 2, "0000099036016", ajvarEan, "12", "209.40");
        delivery(theirs, 2, "0000005891421", cheeseEan, "10", "24.60");

        String url = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(30) + "&to=" + today
                + "&stores=" + ours + "&stores=" + theirs;
        mvc.perform(get(url + "&query=ajvar").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].itm8").value("0000099018293"))
                .andExpect(jsonPath("$.rows[0].cells[0].formerCode").value(false))
                .andExpect(jsonPath("$.rows[0].cells[0].prices.length()").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(17.40))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(17.45));
        mvc.perform(get(url + "&query=serek").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].itm8").value("0000005891421"))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(2.63))
                .andExpect(jsonPath("$.rows[0].cells[1].prices[0].price").value(2.46));

        mvc.perform(get(url + "&query=banan").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].itm8").value("0000000099777"))
                .andExpect(jsonPath("$.rows[0].cells[0].prices.length()").value(1))
                .andExpect(jsonPath("$.rows[0].cells[0].prices[0].price").value(4.30));

        String json = mvc.perform(get(url).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(6))
                .andReturn().getResponse().getContentAsString();
        List<String> former = JsonPath.read(json, "$.rows[*].cells[?(@.formerCode == true)].itm8");
        assertThat(former).containsExactly("0000099018293", "0000099018293");
        List<Double> formerPrices = JsonPath.read(json, "$.rows[*].cells[?(@.formerCode == true)].prices[0].price");
        assertThat(formerPrices).containsExactlyInAnyOrder(5.0, 7.0);
        List<String> unmatched = JsonPath.read(json, "$.rows[*].cells[?(@.itm8 == '0000003282330')].formerCode");
        assertThat(unmatched).hasSize(1);
    }

    @Test
    void rejectsStoresOutsideUserAccessAndTooLongPeriods() throws Exception {
        String base = "/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(10) + "&to=" + today;
        mvc.perform(get(base + "&stores=" + UUID.randomUUID()).cookie(owner))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/stores/" + ours + "/reports/purchase-prices?from=" + today.minusDays(2000) + "&to="
                        + today).cookie(owner))
                .andExpect(status().isBadRequest());
    }

    private void product(String store, String itm8, String ean, String name, String nomenclature) {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, 'szt.', 1, 1, 9.99, true, ?::uuid, ?::uuid)""",
                store, itm8, ean, name, nomenclature, productImport, productImport);
    }

    private void tillPromotion(String store, String itm8, String price, String regular) {
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?, ?, ?::numeric, ?::numeric, now())""",
                store, itm8, today.minusDays(2), today.plusDays(2), price, regular);
    }

    private void leaflet(String store, LocalDate from, LocalDate to) {
        String id = jdbc.queryForObject("""
                insert into promo_leaflets (id, store_id, year, week, file_name, line_count, uploaded_at)
                values (gen_random_uuid(), ?::uuid, 2026, 1, 'gazetka.xlsx', 1, now()) returning id::text""",
                String.class, store);
        jdbc.update("""
                insert into promo_leaflet_lines (id, leaflet_id, line_no, date_from, date_to, ean, name)
                values (gen_random_uuid(), ?::uuid, 1, ?, ?, ?, 'MLEKO')""", id, from, to, MILK_EAN);
    }

    private String productImport(String store, LocalDate generated) {
        return jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'BAZA.xlsx', ?::timestamp, 1, 1, 0, 0, 0) returning id""",
                String.class, store, generated + " 06:00");
    }

    private void catalogProduct(String store, String itm8, String ean, String name, String lastSeenImport) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '01 01 01', 'szt.', 1, 1, 9.99, true, ?::uuid, ?::uuid)""",
                store, itm8, ean, name, lastSeenImport, lastSeenImport);
    }

    private String delivery(String store, int daysAgo, String itm8, String ean, String quantity, String value) {
        return delivery(store, daysAgo, itm8, ean, quantity, value, "Dostawca 100");
    }

    private String delivery(String store, int daysAgo, String itm8, String ean, String quantity, String value,
            String supplier) {
        return delivery(store, daysAgo, itm8, ean, quantity, value, supplier, "100");
    }

    private String delivery(String store, int daysAgo, String itm8, String ean, String quantity, String value,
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
        return id;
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
