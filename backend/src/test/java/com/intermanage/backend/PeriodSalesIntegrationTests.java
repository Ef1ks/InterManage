package com.intermanage.backend;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/** Sprzedaż za okres: drzewo nomenklatury z filtrami, artykuły podrodziny i wydruk. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PeriodSalesIntegrationTests {

    private static final String MILK = "0000000000001";
    private static final String CHEESE = "0000000000002";
    private static final String BREAD = "0000000000003";
    private static final String NOT_IN_CATALOG = "0000000000005";
    private static final String BUTTER = "0000000000006";
    private static final String PERIOD = "from=2026-10-01&to=2026-10-31";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private Cookie owner;
    private String store;
    private String salesImport;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        store = createStore();
        salesImport = salesImport();
        product(MILK, "010101", "MLEKOVITA");
        product(CHEESE, "010102", "SERY");
        product(BREAD, "660101", "PIEKARNIA");
        sale(MILK, "2026-10-05", 10, "10.00", "30.00");
        sale(MILK, "2026-11-05", 99, "99.00", "999.00");
        sale(CHEESE, "2026-10-06", 2, "4.00", "10.00");
        sale(BREAD, "2026-10-07", 5, "5.00", "20.00");
        sale(NOT_IN_CATALOG, "2026-10-07", 1, "1.00", "2.00");
    }

    @Test
    void buildsTreeFromFilteredSalesOfPeriod() throws Exception {
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articleCount").value(4))
                .andExpect(jsonPath("$.total.saleValueGross").value(62.00))
                .andExpect(jsonPath("$.regions[*].code", contains("01", "66", "")))
                .andExpect(jsonPath("$.regions[0].name").value("01_DELIKATESY"))
                .andExpect(jsonPath("$.regions[0].figures.saleValueGross").value(40.00))
                .andExpect(jsonPath("$.regions[0].children[0].code").value("0101"))
                .andExpect(jsonPath("$.regions[0].children[0].children[*].code", contains("010101", "010102")));

        mvc.perform(get(url("&brands=mlekovita")).cookie(owner))
                .andExpect(jsonPath("$.articleCount").value(1))
                .andExpect(jsonPath("$.total.saleValueGross").value(30.00))
                .andExpect(jsonPath("$.brands[*].name", contains("MLEKOVITA", "PIEKARNIA", "SERY")));

        mvc.perform(get(url("&nomenclatures=66")).cookie(owner))
                .andExpect(jsonPath("$.regions[*].code", contains("66")));

        mvc.perform(get(url("&query=artykul 2")).cookie(owner))
                .andExpect(jsonPath("$.regions[0].children[0].children[*].code", contains("010102")));
    }

    @Test
    void listsArticlesOfSubfamilyAndPrintsChosenDepth() throws Exception {
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/articles?" + PERIOD + "&parent=010101")
                        .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].itm8").value(MILK))
                .andExpect(jsonPath("$[0].figures.quantity").value(10));
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/articles?" + PERIOD + "&parent=brak")
                        .cookie(owner))
                .andExpect(jsonPath("$[*].itm8", contains(NOT_IN_CATALOG)));

        for (String depth : new String[] {"REGION", "FAMILY", "SUBFAMILY", "ARTICLE"}) {
            byte[] pdf = mvc.perform(get("/api/stores/" + store + "/reports/period-sales/pdf?" + PERIOD
                            + "&brands=SERY&depth=" + depth).cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andReturn().getResponse().getContentAsByteArray();
            assertEquals("%PDF", new String(pdf, 0, 4));
            byte[] xlsx = mvc.perform(get("/api/stores/" + store + "/reports/period-sales/xlsx?" + PERIOD
                            + "&depth=" + depth).cookie(owner))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
            assertEquals("PK", new String(xlsx, 0, 2));
        }
        // Podział na okresy: każdy okres osobno, tygodnie też od czwartku.
        for (String breakdown : new String[] {"DAY", "WEEK&weekStart=THURSDAY", "MONTH", "QUARTER"}) {
            byte[] pdf = mvc.perform(get("/api/stores/" + store + "/reports/period-sales/pdf?" + PERIOD
                            + "&depth=ARTICLE&breakdown=" + breakdown).cookie(owner))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
            assertEquals("%PDF", new String(pdf, 0, 4));
            byte[] xlsx = mvc.perform(get("/api/stores/" + store + "/reports/period-sales/xlsx?" + PERIOD
                            + "&depth=FAMILY&breakdown=" + breakdown).cookie(owner))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
            assertEquals("PK", new String(xlsx, 0, 2));
            mvc.perform(get("/api/stores/" + store + "/reports/period-sales/periods?" + PERIOD + "&breakdown="
                            + breakdown).cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].label").isString())
                    .andExpect(jsonPath("$[0].figures.saleValueGross").exists());
        }
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/periods?" + PERIOD).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        // EAN-y do pliku .lst: te same filtry co tabela.
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/eans?" + PERIOD + "&brands=SERY")
                        .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/pdf?" + PERIOD + "&brands=NIKT")
                .cookie(owner)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/xlsx?" + PERIOD + "&brands=NIKT")
                .cookie(owner)).andExpect(status().isBadRequest());
    }

    /**
     * Porównanie ze sklepem: każda pozycja dostaje sprzedaż drugiego sklepu z tymi samymi filtrami, pozycje sprzedane
     * tylko u niego dochodzą z zerami u nas, a obcy sklep (spoza listy porównań) to 403.
     */
    @Test
    void addsSalesOfComparedStore() throws Exception {
        String other = createStore();
        String otherImport = salesImport(other);
        product(other, MILK, "010101", "MLEKOVITA");
        product(other, BUTTER, "010201", "MASLO");
        sale(other, otherImport, MILK, "2026-10-05", 4, "4.00", "12.00");
        sale(other, otherImport, BUTTER, "2026-10-06", 3, "6.00", "15.00");

        mvc.perform(get(url("&compareStore=" + other)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articleCount").value(4))
                .andExpect(jsonPath("$.otherArticleCount").value(2))
                .andExpect(jsonPath("$.otherTotal.saleValueGross").value(27.00))
                .andExpect(jsonPath("$.regions[0].code").value("01"))
                .andExpect(jsonPath("$.regions[0].other.saleValueGross").value(27.00))
                .andExpect(jsonPath("$.regions[0].children[*].code", contains("0101", "0102")))
                .andExpect(jsonPath("$.regions[0].children[1].figures.saleValueGross").value(0))
                .andExpect(jsonPath("$.regions[0].children[1].other.quantity").value(3))
                .andExpect(jsonPath("$.regions[1].other.saleValueGross").value(0));
        mvc.perform(get(url("&brands=MLEKOVITA&compareStore=" + other)).cookie(owner))
                .andExpect(jsonPath("$.otherTotal.saleValueGross").value(12.00));
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(jsonPath("$.otherTotal").doesNotExist())
                .andExpect(jsonPath("$.regions[0].other").doesNotExist());

        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/articles?" + PERIOD + "&parent=010201"
                        + "&compareStore=" + other).cookie(owner))
                .andExpect(jsonPath("$[*].itm8", contains(BUTTER)))
                .andExpect(jsonPath("$[0].figures.quantity").value(0))
                .andExpect(jsonPath("$[0].other.quantity").value(3));
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/articles?" + PERIOD + "&parent=wszystkie"
                        + "&compareStore=" + other).cookie(owner))
                .andExpect(jsonPath("$", hasSize(5)));
        byte[] xlsx = mvc.perform(get("/api/stores/" + store + "/reports/period-sales/xlsx?" + PERIOD
                        + "&depth=ARTICLE&breakdown=MONTH&compareStore=" + other).cookie(owner))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals("PK", new String(xlsx, 0, 2));

        mvc.perform(get(url("&compareStore=" + UUID.randomUUID())).cookie(owner))
                .andExpect(status().isForbidden());
    }

    /**
     * Złączenie sklepów: raport sumuje sprzedaż, ten sam krajowy ITM8 to jeden artykuł, lokalny 99… w każdym sklepie
     * to inny towar, a podrodzina i marka są z pierwszego sklepu, który je ma.
     */
    @Test
    void joinsSalesOfChosenStores() throws Exception {
        String local = "0000099000001";
        String second = createStore();
        String secondImport = salesImport(second);
        String third = createStore();
        String thirdImport = salesImport(third);
        product(local, "010102", "SERY");
        sale(local, "2026-10-08", 1, "1.00", "3.00");
        product(second, MILK, "010101", "MLEKOVITA");
        product(second, local, "010102", "OBCY");
        sale(second, secondImport, MILK, "2026-10-05", 4, "4.00", "12.00");
        sale(second, secondImport, local, "2026-10-06", 1, "2.00", "5.00");
        // Mleko bez kartoteki w trzecim sklepie i tak stoi w swojej podrodzinie.
        sale(third, thirdImport, MILK, "2026-10-09", 1, "1.00", "8.00");
        String join = "&joinStores=" + second + "&joinStores=" + third;

        mvc.perform(get(url(join)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.saleValueGross").value(90.00))
                .andExpect(jsonPath("$.articleCount").value(6))
                .andExpect(jsonPath("$.otherTotal").doesNotExist())
                .andExpect(jsonPath("$.regions[*].code", contains("01", "66", "")))
                .andExpect(jsonPath("$.regions[0].figures.saleValueGross").value(68.00))
                .andExpect(jsonPath("$.stores[*].id", contains(store, second, third)))
                .andExpect(jsonPath("$.stores[0].figures.saleValueGross").value(65.00))
                .andExpect(jsonPath("$.stores[1].figures.saleValueGross").value(17.00))
                .andExpect(jsonPath("$.stores[2].figures.saleValueGross").value(8.00))
                .andExpect(jsonPath("$.stores[2].lastSaleDate").value("2026-10-09"));
        mvc.perform(get(url("&brands=MLEKOVITA" + join)).cookie(owner))
                .andExpect(jsonPath("$.total.saleValueGross").value(50.00))
                .andExpect(jsonPath("$.stores[2].figures.saleValueGross").value(8.00));
        mvc.perform(get(url("")).cookie(owner)).andExpect(jsonPath("$.stores", hasSize(0)));

        String reports = "/api/stores/" + store + "/reports/period-sales";
        mvc.perform(get(reports + "/articles?" + PERIOD + "&parent=010101" + join).cookie(owner))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].figures.quantity").value(15))
                .andExpect(jsonPath("$[0].figures.saleValueGross").value(50.00));
        String secondNumber = jdbc.queryForObject("select number from stores where id = ?::uuid", String.class,
                second);
        mvc.perform(get(reports + "/articles?" + PERIOD + "&parent=010102" + join).cookie(owner))
                .andExpect(jsonPath("$[*].itm8", contains(CHEESE, local, local)))
                .andExpect(jsonPath("$[1].localStore").value(secondNumber))
                .andExpect(jsonPath("$[2].localStore").doesNotExist());
        mvc.perform(get(reports + "/periods?" + PERIOD + "&breakdown=MONTH" + join).cookie(owner))
                .andExpect(jsonPath("$[0].figures.saleValueGross").value(90.00));
        mvc.perform(get(reports + "/eans?" + PERIOD + join).cookie(owner)).andExpect(status().isOk());
        for (String breakdown : new String[] {"NONE", "WEEK"}) {
            for (String file : new String[] {"pdf", "xlsx"}) {
                byte[] content = mvc.perform(get(reports + "/" + file + "?" + PERIOD + "&depth=ARTICLE&breakdown="
                                + breakdown + join).cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsByteArray();
                assertEquals("pdf".equals(file) ? "%P" : "PK", new String(content, 0, 2));
            }
        }

        mvc.perform(get(url("&compareStore=" + second + "&joinStores=" + third)).cookie(owner))
                .andExpect(status().isBadRequest());
        for (String path : new String[] {"?", "/articles?parent=wszystkie&", "/periods?breakdown=MONTH&", "/eans?",
            "/pdf?", "/xlsx?"}) {
            mvc.perform(get(reports + path + PERIOD + "&joinStores=" + UUID.randomUUID()).cookie(owner))
                    .andExpect(status().isForbidden());
        }
    }

    /**
     * Ten sam garmaż pod innym lokalnym kodem w każdym sklepie: po połączeniu jeden wiersz w złączeniu (też na
     * wydruku) i w porównaniu, a inny towar z tym samym kodem w drugim sklepie zostaje osobno.
     */
    @Test
    void linkedArticlesOfStoresAreOneRow() throws Exception {
        String ours = "0000099000001";
        String theirs = "0000099000002";
        String thirds = "0000099000003";
        String second = createStore();
        String secondImport = salesImport(second);
        String third = createStore();
        String thirdImport = salesImport(third);
        product(ours, "360101", "GARMAZ");
        product(second, theirs, "360202", "KUCHNIA");
        // W drugim sklepie nasz kod to inny towar.
        product(second, ours, "360101", "INNY");
        product(third, thirds, "360101", "GARMAZ");
        sale(ours, "2026-10-08", 1, "1.00", "3.00");
        sale(second, secondImport, theirs, "2026-10-08", 2, "2.00", "6.00");
        sale(second, secondImport, ours, "2026-10-08", 7, "7.00", "70.00");
        sale(third, thirdImport, thirds, "2026-10-08", 4, "4.00", "12.00");
        String reports = "/api/stores/" + store + "/reports";
        String join = "&nomenclatures=36&joinStores=" + second + "&joinStores=" + third;
        String joined = reports + "/period-sales/articles?" + PERIOD + "&parent=wszystkie" + join;
        String compared = reports + "/period-sales/articles?" + PERIOD + "&parent=360101&compareStore=" + second;

        mvc.perform(get(joined).cookie(owner))
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[?(@.link.storeId == '" + store + "')].link.missing", contains(true)));
        // Bez połączenia ten sam lokalny kod w dwóch sklepach to dwa artykuły.
        mvc.perform(get(compared).cookie(owner))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].other").doesNotExist());

        String options = reports + "/link-options?" + PERIOD + "&source=" + store + "&itm8=99000001&stores=" + store
                + "&stores=" + second + "&stores=" + third;
        mvc.perform(get(options).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.itm8").value(ours))
                .andExpect(jsonPath("$.targets[*].store.id", contains(second, third)))
                .andExpect(jsonPath("$.targets[0].linked").doesNotExist())
                .andExpect(jsonPath("$.targets[0].candidates[*].itm8", contains(ours, theirs)))
                .andExpect(jsonPath("$.targets[1].candidates[*].itm8", contains(thirds)));
        String secondLink = link(ours, second, theirs);
        link(ours, third, thirds);
        mvc.perform(get(options).cookie(owner))
                .andExpect(jsonPath("$.targets[0].linked.itm8").value(theirs))
                .andExpect(jsonPath("$.targets[0].linkId").value(secondLink))
                .andExpect(jsonPath("$.targets[1].linked.itm8").value(thirds));

        mvc.perform(get(joined).cookie(owner))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.link.linked == true)].figures.quantity", contains(7.0)))
                .andExpect(jsonPath("$[?(@.link.linked == true)].figures.saleValueGross", contains(21.00)))
                .andExpect(jsonPath("$[?(@.link.linked == true)].link.missing", contains(false)))
                .andExpect(jsonPath("$[?(@.link.linked == false)].figures.quantity", contains(7.0)));
        // W porównaniu połączony artykuł stoi w naszej podrodzinie, choć u niego ma inną.
        mvc.perform(get(compared).cookie(owner))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].itm8").value(ours))
                .andExpect(jsonPath("$[0].other.quantity").value(2))
                .andExpect(jsonPath("$[0].localStore").doesNotExist())
                .andExpect(jsonPath("$[1].other.quantity").value(7))
                .andExpect(jsonPath("$[1].localStore").exists());
        mvc.perform(get(url("&nomenclatures=36&compareStore=" + second)).cookie(owner))
                .andExpect(jsonPath("$.otherTotal.saleValueGross").value(76.00))
                .andExpect(jsonPath("$.regions[0].children[*].code", contains("3601")));

        // Porównanie sprzedaży ze sklepem: te same połączenia na każdym poziomie.
        String comparison = reports + "/sales-comparison?previousFrom=2026-09-01&previousTo=2026-09-30"
                + "&currentFrom=2026-10-01&currentTo=2026-10-31&compareStore=" + second + "&parent=";
        mvc.perform(get(comparison + "36").cookie(owner))
                .andExpect(jsonPath("$.rows[*].code", contains("3601")))
                .andExpect(jsonPath("$.rows[0].other.quantity").value(9));
        mvc.perform(get(comparison + "360101").cookie(owner))
                .andExpect(jsonPath("$.rows", hasSize(2)))
                .andExpect(jsonPath("$.rows[0].code").value(ours))
                .andExpect(jsonPath("$.rows[0].other.quantity").value(2))
                .andExpect(jsonPath("$.rows[0].link.linked").value(true))
                .andExpect(jsonPath("$.rows[1].current.quantity").value(0))
                .andExpect(jsonPath("$.rows[1].other.quantity").value(7))
                .andExpect(jsonPath("$.rows[1].link.storeId").value(second));
        mvc.perform(get(comparison).cookie(owner))
                .andExpect(jsonPath("$.otherTotal.quantity").value(9));

        mvc.perform(get(reports + "/link-options?" + PERIOD + "&source=" + store + "&itm8=1&stores="
                        + UUID.randomUUID()).cookie(owner))
                .andExpect(status().isForbidden());
    }

    /** Dwie grupy połączeń z tym samym lokalnym kodem w różnych sklepach to dalej dwa różne towary. */
    @Test
    void linkedGroupsWithSameLocalCodeStaySeparate() throws Exception {
        String code = "0000099000001";
        String otherCode = "0000099000002";
        String second = createStore();
        String secondImport = salesImport(second);
        String third = createStore();
        String thirdImport = salesImport(third);
        sale(code, "2026-10-08", 1, "1.00", "3.00");
        sale(second, secondImport, otherCode, "2026-10-08", 2, "2.00", "6.00");
        sale(second, secondImport, code, "2026-10-08", 10, "10.00", "30.00");
        sale(third, thirdImport, otherCode, "2026-10-08", 20, "20.00", "60.00");
        link(store, code, second, otherCode);
        link(second, code, third, otherCode);

        mvc.perform(get("/api/stores/" + store + "/reports/period-sales/articles?" + PERIOD + "&parent=brak&query=99"
                        + "&joinStores=" + second + "&joinStores=" + third).cookie(owner))
                .andExpect(jsonPath("$[*].figures.quantity", contains(30.0, 3.0)));
    }

    private String link(String itm8, String other, String otherItm8) throws Exception {
        return link(store, itm8, other, otherItm8);
    }

    private String link(String from, String itm8, String other, String otherItm8) throws Exception {
        return JsonPath.read(mvc.perform(post("/api/stores/" + store + "/article-links").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":\"" + from + "\",\"itm8\":\"" + itm8 + "\",\"linkedStoreId\":\""
                                + other + "\",\"linkedItm8\":\"" + otherItm8 + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    /** Okres dłuższy niż rok (do 5 lat), w przeciwieństwie do innych raportów sprzedaży. */
    @Test
    void periodCanSpanUpToFiveYears() throws Exception {
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales?from=2022-01-01&to=2026-12-31")
                        .cookie(owner))
                .andExpect(status().isOk());
        mvc.perform(get("/api/stores/" + store + "/reports/period-sales?from=2021-12-30&to=2026-12-31")
                        .cookie(owner))
                .andExpect(status().isBadRequest());
    }

    /** Sprzedaż dzienna z tych samych danych: rejony i rodziny dzień po dniu, suma sklepu w każdym dniu, wydruk. */
    @Test
    void dailySalesSplitsRegionsAndFamiliesByDay() throws Exception {
        String daily = "/api/stores/" + store + "/reports/daily-sales?from=2026-10-05&to=2026-10-07";
        mvc.perform(get(daily).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days", contains("2026-10-05", "2026-10-06", "2026-10-07")))
                .andExpect(jsonPath("$.lastSaleDate").value("2026-10-07"))
                .andExpect(jsonPath("$.regions[*].code", contains("01", "66", "")))
                .andExpect(jsonPath("$.regions[0].days[0].saleValueGross").value(30.00))
                .andExpect(jsonPath("$.regions[0].days[1].saleValueGross").value(10.00))
                .andExpect(jsonPath("$.regions[0].days[2]").doesNotExist())
                .andExpect(jsonPath("$.regions[0].sum.saleValueGross").value(40.00))
                .andExpect(jsonPath("$.regions[0].children[*].code", contains("0101")))
                .andExpect(jsonPath("$.regions[2].days[2].saleValueGross").value(2.00))
                .andExpect(jsonPath("$.total.days[2].saleValueGross").value(22.00))
                .andExpect(jsonPath("$.total.sum.saleValueGross").value(62.00));

        for (String layout : new String[] {"DAYS_AS_ROWS", "DAYS_AS_COLUMNS"}) {
            byte[] pdf = mvc.perform(get(daily.replace("daily-sales?", "daily-sales/pdf?") + "&level=FAMILY"
                            + "&measure=MARGIN_PERCENT&layout=" + layout).cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andReturn().getResponse().getContentAsByteArray();
            assertEquals("%PDF", new String(pdf, 0, 4));
        }
        mvc.perform(get("/api/stores/" + store + "/reports/daily-sales?from=2026-01-01&to=2026-10-31")
                .cookie(owner)).andExpect(status().isBadRequest());

        // Własne kategorie sklepu: kategoria sumuje swoje rejony, reszta i sprzedaż bez nomenklatury w „Pozostałe”.
        mvc.perform(post("/api/stores/" + store + "/reports/price-check/categories").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Świeże\",\"regionCodes\":[\"01\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(get(daily + "&grouping=CATEGORY").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regions[*].name", contains("Świeże", "Pozostałe")))
                .andExpect(jsonPath("$.regions[0].level").value("CATEGORY"))
                .andExpect(jsonPath("$.regions[0].sum.saleValueGross").value(40.00))
                .andExpect(jsonPath("$.regions[0].children[*].code", contains("01")))
                .andExpect(jsonPath("$.regions[1].code").value("pozostale"))
                .andExpect(jsonPath("$.regions[1].children[*].code", contains("66", "")))
                .andExpect(jsonPath("$.regions[1].sum.saleValueGross").value(22.00))
                .andExpect(jsonPath("$.total.sum.saleValueGross").value(62.00));
        mvc.perform(get(daily.replace("daily-sales?", "daily-sales/pdf?") + "&grouping=CATEGORY&level=FAMILY"
                + "&layout=DAYS_AS_ROWS").cookie(owner)).andExpect(status().isOk());
    }

    private String url(String query) {
        return "/api/stores/" + store + "/reports/period-sales?" + PERIOD + query;
    }

    private String salesImport() {
        return salesImport(store);
    }

    private String salesImport(String store) {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 1, 1, 0, 0) returning id""", String.class, store);
        jdbc.update("""
                insert into nomenclatures (store_id, code, level, name, last_import_id)
                values (?::uuid, '01', 'REGION', '01_DELIKATESY', ?::uuid)""", store, nomenclatureImport);
        return jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', timestamp '2026-11-10 07:00:00', date '2026-07-01',
                    date '2026-11-09', 1, 1, 0, 0) returning id""", String.class, store);
    }

    private void product(String itm8, String subfamily, String brand) {
        product(store, itm8, subfamily, brand);
    }

    private void product(String store, String itm8, String subfamily, String brand) {
        String code = subfamily.substring(0, 2) + " " + subfamily.substring(2, 4) + " " + subfamily.substring(4);
        String importId = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, brand, nomenclature, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, ?, true, ?::uuid, ?::uuid)""",
                store, itm8, itm8, "ARTYKUL " + itm8.replaceFirst("^0+", ""), brand, code, importId, importId);
    }

    /** Sprzedaż bez VAT, więc brutto = netto. */
    private void sale(String itm8, String day, int quantity, String cost, String gross) {
        sale(store, salesImport, itm8, day, quantity, cost, gross);
    }

    private void sale(String store, String salesImport, String itm8, String day, int quantity, String cost,
            String gross) {
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?::date, ?, ?, ?, ?::numeric, ?::numeric, 0, ?::numeric - ?::numeric, ?::uuid)""",
                store, day, itm8, itm8, quantity, cost, gross, gross, cost, salesImport);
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
