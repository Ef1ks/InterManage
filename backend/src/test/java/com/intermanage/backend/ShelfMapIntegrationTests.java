package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.basedelivery.service.BaseDeliveryService.BaseDeliverySaved;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.shelf.service.ExpiryService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Mapa sklepu i daty ważności: przełącznik tylko u właściciela, mapa z półkami i produktami, partie z wskaźnikiem,
 * strażnik dat, akcje z cofnięciem, partie z dostawy z bazy i obchód na kolektorze.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ShelfMapIntegrationTests {

    private static final String DAIRY = "0000000000011";
    private static final String YOGURT = "0000000000012";
    private static final String SOAP = "0000000000021";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    ExpiryService expiry;

    private Cookie owner;
    private String store;
    private String storeNumber;
    private final LocalDate today = LocalDate.now(StoreTime.ZONE);

    private final String aisle = UUID.randomUUID().toString();
    private final String rack = UUID.randomUUID().toString();
    private final String pallet = UUID.randomUUID().toString();
    private final String segment = UUID.randomUUID().toString();

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        storeNumber = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        store = JsonPath.read(mvc.perform(post("/api/settings/stores").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber + "\",\"name\":\"Sklep\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'baza.xlsx', now(), 3, 3, 0, 0, 0) returning id""", String.class, store);
        product(productImport, DAIRY, "5900000000011", "MLEKO 1L", "01 01 01");
        product(productImport, YOGURT, "5900000000012", "JOGURT 150G", "01 02 01");
        product(productImport, SOAP, "5900000000021", "MYDLO 100G", "50 01 01");
    }

    @Test
    void featureIsOffByDefaultAndOnlyOwnerSwitchesIt() throws Exception {
        mvc.perform(get(path("/feature")).cookie(owner)).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get(path("")).cookie(owner)).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/me").cookie(owner)).andExpect(jsonPath("$.shelfMapStores", not(hasItem(store))));

        Cookie manager = employee("{\"SHELF_MAP\":\"EDIT\"}");
        mvc.perform(put(path("/feature")).with(csrf()).cookie(manager).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}")).andExpect(status().isForbidden());

        enable();
        mvc.perform(get(path("")).cookie(owner)).andExpect(status().isOk());
        mvc.perform(get(path("")).cookie(manager)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(owner)).andExpect(jsonPath("$.shelfMapStores", hasItem(store)));

        // Bez kategorii nie ma dostępu, z VIEW nie ma edycji mapy.
        mvc.perform(get(path("")).cookie(employee("{\"INVENTORY\":\"VIEW\"}"))).andExpect(status().isForbidden());
        mvc.perform(put(path("")).with(csrf()).cookie(employee("{\"SHELF_MAP\":\"VIEW\"}"))
                .contentType(MediaType.APPLICATION_JSON).content(layout(3, true)))
                .andExpect(status().isForbidden());

        mvc.perform(put(path("/feature")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get(path("/batches")).cookie(owner)).andExpect(status().isForbidden());
    }

    @Test
    void mapHasShelvesAndProductsMoveFreely() throws Exception {
        enable();
        String map = saveMap(layout(3, true));
        assertThat((List<?>) JsonPath.read(map, "$.elements[?(@.id=='" + rack + "')].shelves[*]")).hasSize(3);
        assertThat((List<?>) JsonPath.read(map, "$.elements[?(@.id=='" + pallet + "')].shelves[*]")).hasSize(1);
        String shelf1 = shelf(map, rack, 1);
        String shelf3 = shelf(map, rack, 3);
        String palletShelf = shelf(map, pallet, 1);

        // Nabiał z nomenklatury 01 jako punkt wyjścia, mydło spoza niej nie.
        mvc.perform(post(path("/shelves/" + shelf1 + "/products/from-nomenclatures")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"01\"]}"))
                .andExpect(jsonPath("$.ids", hasSize(2)));
        String items = mvc.perform(get(path("/shelves/" + shelf1 + "/products")).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andReturn().getResponse().getContentAsString();
        String yogurtEntry = ((List<String>) JsonPath.read(items, "$.items[?(@.itm8=='" + YOGURT + "')].id"))
                .getFirst();

        // Sprzątanie: jogurtu tu nie ma, cofnięcie oddaje go.
        mvc.perform(post(path("/shelf-products/remove")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + yogurtEntry + "\"]}"))
                .andExpect(jsonPath("$.ids", hasSize(1)));
        mvc.perform(get(path("/shelves/" + shelf1 + "/products")).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(1)));
        mvc.perform(post(path("/shelf-products/restore")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + yogurtEntry + "\"]}"))
                .andExpect(jsonPath("$.ids", hasSize(1)));

        // Przeniesienie na paletę bez względu na nomenklaturę; mydło dopisane ręcznie na najwyższą półkę.
        mvc.perform(post(path("/shelf-products/move")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":[\"" + yogurtEntry + "\"],\"shelfId\":\"" + palletShelf + "\"}"))
                .andExpect(jsonPath("$.ids", hasSize(1)));
        mvc.perform(get(path("/locations")).param("itm8", YOGURT).cookie(owner))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].label").value("Alejka 1 · Paleta A"));
        mvc.perform(post(path("/shelves/" + shelf3 + "/products")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"21\"}"))
                .andExpect(jsonPath("$.ids", hasSize(1)));

        // Mniej półek, gdy na zdejmowanej stoją produkty: najpierw trzeba je zdjąć.
        mvc.perform(put(path("")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content(layout(2, true))).andExpect(status().isConflict());

        // Wyszukiwarka półki: gdzie już stoją znalezione artykuły (z wpisem do przeniesienia) i kopia na drugą półkę.
        mvc.perform(post(path("/placements")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + SOAP + "\",\"" + YOGURT + "\"]}"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.itm8=='" + SOAP + "')].location.label").value("Alejka 1 · Regał B · półka 3"))
                .andExpect(jsonPath("$[0].productId").isNotEmpty());
        mvc.perform(post(path("/shelves/" + shelf1 + "/products/batch")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itm8s\":[\"21\",\"" + SOAP + "\"]}"))
                .andExpect(jsonPath("$.ids", hasSize(1)));
        mvc.perform(post(path("/placements")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + SOAP + "\"]}"))
                .andExpect(jsonPath("$", hasSize(2)));
        // Wydruk regału: schemat i zawartość półek.
        byte[] rackPdf = mvc.perform(get(path("/elements/" + rack + "/pdf")).cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(rackPdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        // Podgląd wydruku: -DargLine=-Dshelf.pdf.out=<folder>.
        String out = System.getProperty("shelf.pdf.out");
        if (out != null) {
            java.nio.file.Files.write(java.nio.file.Path.of(out, "regal.pdf"), rackPdf);
        }
        mvc.perform(post(path("/shelf-products/remove")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":" + JsonPath.read(
                        mvc.perform(get(path("/shelves/" + shelf1 + "/products")).cookie(owner)).andReturn()
                                .getResponse().getContentAsString(),
                        "$.items[?(@.itm8=='" + SOAP + "')].id").toString() + "}"));

        // Usunięcie regału zdejmuje jego produkty, „Przywróć” oddaje wszystko.
        String removed = saveMap(layout(3, false));
        String at = JsonPath.read(removed, "$.removedAt");
        assertThat((List<?>) JsonPath.read(removed, "$.elements[?(@.id=='" + rack + "')]")).isEmpty();
        mvc.perform(get(path("/locations")).param("itm8", SOAP).cookie(owner)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(post(path("/restore")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"at\":\"" + at + "\"}")).andExpect(status().isOk());
        mvc.perform(get(path("/locations")).param("itm8", SOAP).cookie(owner))
                .andExpect(jsonPath("$[0].label").value("Alejka 1 · Regał B · półka 3"));
    }

    @Test
    void batchesHaveScoreGuardAndUndoableActions() throws Exception {
        enable();
        // Partia mleka sprzed 5 dni: 10 szt. + 2 stare na półce, sprzedano 18 (wskaźnik 1,5 = do sprawdzenia).
        String milk = createBatch(DAIRY, today.plusDays(1), "10", "2");
        jdbc.update("update product_batches set sales_from = ? where id = ?::uuid", today.minusDays(5), milk);
        sales(DAIRY, today.minusDays(3), 18);
        // Jogurt: 2 szt., sprzedano 18 → prawdopodobnie zeszło; termin za 10 dni → poza oknem alertu.
        String yogurt = createBatch(YOGURT, today.plusDays(1), "2", null);
        jdbc.update("update product_batches set sales_from = ? where id = ?::uuid", today.minusDays(5), yogurt);
        sales(YOGURT, today.minusDays(2), 18);
        createBatch(SOAP, today.plusDays(30), "5", null);

        String list = mvc.perform(get(path("/batches")).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andReturn().getResponse().getContentAsString();
        assertThat((List<Object>) JsonPath.read(list, "$.items[?(@.id=='" + milk + "')].risk"))
                .containsExactly("MEDIUM_RISK");
        assertThat((List<Object>) JsonPath.read(list, "$.items[?(@.id=='" + milk + "')].score"))
                .containsExactly(1.5);
        assertThat((List<Object>) JsonPath.read(list, "$.items[?(@.id=='" + yogurt + "')].risk"))
                .containsExactly("LIKELY_SOLD");
        assertThat((List<Object>) JsonPath.read(list, "$.items[?(@.itm8=='" + SOAP + "')].inAlert"))
                .containsExactly(false);

        // Strażnik kolejności: nowa dostawa mydła z krótszą datą niż na półce.
        mvc.perform(post(path("/batches")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content(batch(SOAP, today.plusDays(20), "3", null)))
                .andExpect(jsonPath("$.shorterThanShelf").value(true))
                .andExpect(jsonPath("$.oldestExpiry").value(today.plusDays(30).toString()));

        // Przecena wycisza alert do dnia daty ważności, cofnięcie go przywraca.
        act(milk, "DISCOUNTED").andExpect(jsonPath("$.status").value("DISCOUNTED"))
                .andExpect(jsonPath("$.inAlert").value(false));
        mvc.perform(post(path("/batches/" + milk + "/revert")).with(csrf()).cookie(owner))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.inAlert").value(true));

        // Spis na półce liczy sprzedaż od nowa; brak na półce zamyka partię.
        mvc.perform(post(path("/batches/" + milk + "/actions")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"ADJUST\",\"quantity\":4}"))
                .andExpect(jsonPath("$.currentQty").value(4))
                .andExpect(jsonPath("$.salesFrom").value(today.toString()))
                .andExpect(jsonPath("$.risk").value("HIGH_RISK"));
        act(yogurt, "DEPLETED").andExpect(jsonPath("$.status").value("DEPLETED"));
        act(yogurt, "WRITTEN_OFF").andExpect(status().isConflict());
        mvc.perform(get(path("/batches")).param("closed", "true").cookie(owner))
                .andExpect(jsonPath("$.items[0].id").value(yogurt));
        mvc.perform(get(path("/batches/" + milk + "/movements")).cookie(owner))
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].reason").value("MANUAL_AUDIT"));
    }

    @Test
    void alertRulesAskAboutOldStockAndChangeWindow() throws Exception {
        enable();
        mvc.perform(get(path("/batches/check")).param("itm8", DAIRY).cookie(owner))
                .andExpect(jsonPath("$.askLegacy").value(false))
                .andExpect(jsonPath("$.alertDays").value(3));
        mvc.perform(post(path("/alert-rules")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"01\",\"alertDays\":5,\"askLegacy\":true}"))
                .andExpect(jsonPath("$.rules[0].name").value("NABIAL"));
        mvc.perform(post(path("/alert-rules")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"" + YOGURT + "\",\"alertDays\":1,\"askLegacy\":false}"))
                .andExpect(jsonPath("$.rules", hasSize(2)));
        mvc.perform(put(path("/alert-rules/default")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"days\":14}"))
                .andExpect(jsonPath("$.defaultDays").value(14));
        mvc.perform(get(path("/batches/check")).param("itm8", DAIRY).cookie(owner))
                .andExpect(jsonPath("$.askLegacy").value(true))
                .andExpect(jsonPath("$.alertDays").value(5));
        mvc.perform(get(path("/batches/check")).param("itm8", YOGURT).cookie(owner))
                .andExpect(jsonPath("$.alertDays").value(1));
        mvc.perform(get(path("/batches/check")).param("itm8", SOAP).cookie(owner))
                .andExpect(jsonPath("$.alertDays").value(14));
        // Z partią na półce nie pytamy o stare sztuki.
        createBatch(DAIRY, today.plusDays(9), "3", null);
        mvc.perform(get(path("/batches/check")).param("itm8", DAIRY).cookie(owner))
                .andExpect(jsonPath("$.askLegacy").value(false));
    }

    @Test
    void baseDeliveryMakesBatchesOnceAndCollectorWalksRound() throws Exception {
        enable();
        String delivery = jdbc.queryForObject("""
                insert into base_deliveries (store_id, number, delivery_date, file_name, line_count)
                values (?::uuid, '09516050082', ?, 'bon.xls', 2) returning id""", String.class, store, today);
        baseLine(delivery, 1, "11", "5900000000011", today.plusDays(2), "2", "6");
        // Ten sam artykuł pod EAN-em i z inną datą: osobna partia.
        baseLine(delivery, 2, "61999999", "5900000000011", today.plusDays(20), "1", "6");
        UUID storeId = UUID.fromString(store);
        expiry.onBaseDelivery(new BaseDeliverySaved(storeId, UUID.fromString(delivery), null));
        expiry.onBaseDelivery(new BaseDeliverySaved(storeId, UUID.fromString(delivery), null));
        String list = mvc.perform(get(path("/batches")).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].source").value("BASE_DELIVERY"))
                .andExpect(jsonPath("$.items[0].initialQty").value(12))
                .andExpect(jsonPath("$.items[0].confirmed").value(false))
                .andReturn().getResponse().getContentAsString();
        String batch = JsonPath.read(list, "$.items[0].id");

        String map = saveMap(layout(3, true));
        mvc.perform(post(path("/shelves/" + shelf(map, rack, 2) + "/products")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"" + DAIRY + "\"}"));
        String added = mvc.perform(post("/api/stores/" + store + "/collectors").with(csrf())
                        .cookie(owner).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Kolektor 1\"}"))
                .andReturn().getResponse().getContentAsString();
        String collector = JsonPath.read(added, "$[0].id");
        String code = JsonPath.read(added, "$[0].pairCode");
        String pairing = mvc.perform(post("/api/collector/pair").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("code=" + code + "&device=MC3190&version=1.9.0"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String key = pairing.lines().filter(l -> l.startsWith("key=")).findFirst().orElseThrow().substring(4);

        String round = JsonPath.read(mvc.perform(post(path("/rounds")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"collectorId\":\"" + collector + "\",\"parts\":[{\"aisleId\":\"" + aisle
                                + "\",\"segmentId\":\"" + segment + "\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Alejka 1 – lodówki"))
                .andReturn().getResponse().getContentAsString(), "$.id");

        String data = collectorGet(key, "/api/collector/shelf/data");
        assertThat(data).contains("O\t" + round + "\tAlejka 1 – lodówki").contains("B\t" + batch + "\t" + DAIRY);
        // Kolektor od 1.16.0 pobiera dane tylko po zmianie wersji z /status (shelfv = nagłówek X-Shelf-Version).
        String shelfVersion = mvc.perform(get("/api/collector/shelf/data")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + key))
                .andReturn().getResponse().getHeader("X-Shelf-Version");
        assertThat(shelfVersion).isNotBlank();
        assertThat(collectorGet(key, "/api/collector/status")).contains("shelf=1").contains("shelfv=" + shelfVersion);
        String lines = collectorGet(key, "/api/collector/shelf/rounds/" + round);
        assertThat(lines.lines()).hasSize(1);
        assertThat(lines).startsWith("L\t1\t" + batch + "\t" + DAIRY).contains("Alejka 1 · Regał B · półka 2");

        String action = UUID.randomUUID() + "\tDEPLETED\t" + batch + "\t" + DAIRY + "\t\t\t\t" + round + "\t";
        assertThat(collectorPost(key, action)).contains("accepted=1");
        assertThat(collectorPost(key, action)).contains("skipped=1");
        String newBatch = UUID.randomUUID() + "\tNEW\t\t" + SOAP + "\t" + today.plusDays(40).toString()
                .replace("-", "") + "\t6\t1\t" + round + "\t";
        assertThat(collectorPost(key, newBatch)).contains("accepted=1");
        mvc.perform(get(path("/batches/" + batch + "/movements")).cookie(owner))
                .andExpect(jsonPath("$[0].reason").value("CLOSED_EMPTY"))
                .andExpect(jsonPath("$[0].collectorName").value("Kolektor 1"))
                .andExpect(jsonPath("$[0].userName").isNotEmpty());
        mvc.perform(post("/api/collector/shelf/rounds/" + round + "/finished")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)).andExpect(status().isOk());
        assertThat(collectorGet(key, "/api/collector/shelf/data")).doesNotContain("O\t" + round);
        assertThat(collectorGet(key, "/api/collector/status")).doesNotContain("shelfv=" + shelfVersion);

        mvc.perform(put(path("/feature")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"));
        mvc.perform(get("/api/collector/shelf/data").header(HttpHeaders.AUTHORIZATION, "Bearer " + key))
                .andExpect(status().isForbidden());
        assertThat(collectorGet(key, "/api/collector/shelf/status")).contains("enabled=0");
    }

    @Test
    void shelvesHaveCodesLabelsAndCollectorArrangesThem() throws Exception {
        enable();
        String map = saveMap(layout(3, true));
        String rackCode = ((List<String>) JsonPath.read(map, "$.elements[?(@.id=='" + rack + "')].code")).getFirst();
        assertThat(rackCode).matches("R[0-9]{6}");
        String shelf2 = shelf(map, rack, 2);
        String shelfCode = ((List<String>) JsonPath.read(map,
                "$.elements[?(@.id=='" + rack + "')].shelves[?(@.position==2)].code")).getFirst();
        assertThat(shelfCode).matches("P[0-9]{6}");
        // Kody zostają po kolejnym zapisie mapy.
        assertThat((List<String>) JsonPath.read(saveMap(layout(3, true)),
                "$.elements[?(@.id=='" + rack + "')].shelves[?(@.position==2)].code")).containsExactly(shelfCode);

        byte[] pdf = mvc.perform(get(path("/labels/pdf")).param("elementIds", aisle).cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        // Z każdą półką: więcej naklejek niż same regały.
        byte[] withShelves = mvc.perform(get(path("/labels/pdf")).param("elementIds", aisle).param("shelves", "true")
                        .cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(withShelves.length).isGreaterThan(pdf.length);

        mvc.perform(post(path("/shelves/" + shelf2 + "/products")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"" + SOAP + "\"}"));
        String added = mvc.perform(post("/api/stores/" + store + "/collectors").with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Kolektor 2\"}"))
                .andReturn().getResponse().getContentAsString();
        String pairing = mvc.perform(post("/api/collector/pair").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("code=" + JsonPath.read(added, "$[0].pairCode") + "&device=MC3190&version=1.9.1"))
                .andReturn().getResponse().getContentAsString();
        String key = pairing.lines().filter(l -> l.startsWith("key=")).findFirst().orElseThrow().substring(4);

        String data = collectorGet(key, "/api/collector/shelf/data");
        assertThat(data).contains("K\t" + rack + "\t" + rackCode + "\tRegał B\tAlejka 1\tRACK")
                .contains("S\t" + shelf2 + "\t" + shelfCode + "\t" + rack + "\t2")
                .contains("P\t" + shelf2 + "\t" + SOAP + "\t5900000000021\tMYDLO 100G");

        // Półka przeniesiona w całości: wyczyść, potem zeskanowane nowe; powtórka akcji nic nie dubluje.
        String clear = UUID.randomUUID() + "\tSHELF_CLEAR\t" + shelf2 + "\t\t\t\t\t\t";
        String add = UUID.randomUUID() + "\tSHELF_ADD\t" + shelf2 + "\t11\t\t\t\t\t";
        String add2 = UUID.randomUUID() + "\tSHELF_ADD\t" + shelf2 + "\t" + YOGURT + "\t\t\t\t\t";
        String remove = UUID.randomUUID() + "\tSHELF_REMOVE\t" + shelf2 + "\t" + YOGURT + "\t\t\t\t\t";
        assertThat(collectorPost(key, clear + "\n" + add + "\n" + add2 + "\n" + remove)).contains("accepted=4");
        assertThat(collectorPost(key, clear + "\n" + add)).contains("skipped=2");
        mvc.perform(get(path("/shelves/" + shelf2 + "/products")).cookie(owner))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].itm8").value(DAIRY));

        // Czyszczenie półki w przeglądarce.
        mvc.perform(post(path("/shelves/" + shelf2 + "/clear")).with(csrf()).cookie(owner))
                .andExpect(jsonPath("$.ids", hasSize(1)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void palletsAndShelvesSwapPlaces() throws Exception {
        enable();
        String map = saveMap(layout(3, true));
        String shelf1 = shelf(map, rack, 1);
        String palletShelf = shelf(map, pallet, 1);
        Cookie worker = employee("{\"SHELF_MAP\":\"VIEW\"}");

        // Paleta stanęła na miejscu regału, a regał na miejscu palety: środki, obrót, odcinek i kolejność się
        // zamieniają, wymiary zostają. Druga zamiana cofa.
        String swapped = mvc.perform(post(path("/elements/swap")).with(csrf()).cookie(worker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"first\":\"" + rack + "\",\"second\":\"" + pallet + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String rackPath = "$.elements[?(@.id=='" + rack + "')]";
        String palletPath = "$.elements[?(@.id=='" + pallet + "')]";
        assertThat((List<Object>) JsonPath.read(swapped, rackPath + ".x")).containsExactly(410);
        assertThat((List<Object>) JsonPath.read(swapped, rackPath + ".y")).containsExactly(60);
        assertThat((List<Object>) JsonPath.read(swapped, rackPath + ".rotation")).containsExactly(90);
        assertThat((List<Object>) JsonPath.read(swapped, rackPath + ".routeOrder")).containsExactly(2);
        assertThat((List<Object>) JsonPath.read(swapped, rackPath + ".length")).containsExactly(300);
        assertThat((List<Object>) JsonPath.read(swapped, palletPath + ".x")).containsExactly(190);
        assertThat((List<Object>) JsonPath.read(swapped, palletPath + ".y")).containsExactly(-10);
        assertThat((List<Object>) JsonPath.read(swapped, palletPath + ".segmentId")).containsExactly(segment);
        String back = mvc.perform(post(path("/elements/swap")).with(csrf()).cookie(worker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"first\":\"" + rack + "\",\"second\":\"" + pallet + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<Object>) JsonPath.read(back, rackPath + ".x")).containsExactly(100);
        assertThat((List<Object>) JsonPath.read(back, palletPath + ".rotation")).containsExactly(90);
        // Alejka nie zamienia się miejscem.
        mvc.perform(post(path("/elements/swap")).with(csrf()).cookie(worker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"first\":\"" + rack + "\",\"second\":\"" + aisle + "\"}"))
                .andExpect(status().isBadRequest());

        // Półki: mleko stoi na obu i zostaje, mydło idzie na paletę, jogurt na półkę regału.
        mvc.perform(post(path("/shelves/" + shelf1 + "/products/batch")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"itm8s\":[\"" + DAIRY + "\",\"" + SOAP + "\"]}")).andExpect(status().isOk());
        mvc.perform(post(path("/shelves/" + palletShelf + "/products/batch")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"itm8s\":[\"" + DAIRY + "\",\"" + YOGURT + "\"]}")).andExpect(status().isOk());
        mvc.perform(post(path("/shelves/swap")).with(csrf()).cookie(worker).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"first\":\"" + shelf1 + "\",\"second\":\"" + palletShelf + "\"}"))
                .andExpect(jsonPath("$.toSecond").value(1))
                .andExpect(jsonPath("$.toFirst").value(1));
        mvc.perform(get(path("/shelves/" + shelf1 + "/products")).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(DAIRY, YOGURT)));
        mvc.perform(get(path("/shelves/" + palletShelf + "/products")).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(DAIRY, SOAP)));
        mvc.perform(post(path("/shelves/swap")).with(csrf()).cookie(worker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"first\":\"" + shelf1 + "\",\"second\":\"" + palletShelf + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(path("/shelves/" + shelf1 + "/products")).cookie(owner))
                .andExpect(jsonPath("$.items[*].itm8", containsInAnyOrder(DAIRY, SOAP)));
    }

    // --- Pomocnicze ---

    private String layout(int rackShelves, boolean withRack) {
        String rackJson = withRack ? """
                ,{"id":"%s","kind":"RACK","name":"Regał B","x":100,"y":0,"length":300,"width":60,"rotation":0,
                  "shelfCount":%d,"aisleId":"%s","segmentId":"%s","routeOrder":1}""".formatted(rack, rackShelves,
                aisle, segment) : "";
        return """
                {"elements":[
                  {"id":"%s","kind":"AISLE","name":"Alejka 1","x":0,"y":0,"length":1000,"width":200,"rotation":0,
                   "shelfCount":0,"routeOrder":1},
                  {"id":"%s","kind":"PALLET","name":"Paleta A","x":500,"y":50,"length":120,"width":80,"rotation":90,
                   "shelfCount":1,"aisleId":"%s","routeOrder":2}%s],
                 "segments":[{"id":"%s","aisleId":"%s","name":"Alejka 1 – lodówki","position":1}]}"""
                .formatted(aisle, pallet, aisle, rackJson, segment, aisle);
    }

    private String saveMap(String json) throws Exception {
        return mvc.perform(put(path("")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content(json)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @SuppressWarnings("unchecked")
    private static String shelf(String map, String element, int position) {
        return ((List<String>) JsonPath.read(map, "$.elements[?(@.id=='" + element + "')].shelves[?(@.position=="
                + position + ")].id")).getFirst();
    }

    private String createBatch(String itm8, LocalDate expiryDate, String quantity, String legacy) throws Exception {
        return JsonPath.read(mvc.perform(post(path("/batches")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content(batch(itm8, expiryDate, quantity, legacy)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.batch.id");
    }

    private static String batch(String itm8, LocalDate expiryDate, String quantity, String legacy) {
        return "{\"itm8\":\"" + itm8 + "\",\"expiryDate\":\"" + expiryDate + "\",\"quantity\":" + quantity
                + (legacy == null ? "" : ",\"legacyQty\":" + legacy) + "}";
    }

    private org.springframework.test.web.servlet.ResultActions act(String batch, String action) throws Exception {
        return mvc.perform(post(path("/batches/" + batch + "/actions")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"" + action + "\"}"));
    }

    private void enable() throws Exception {
        mvc.perform(put(path("/feature")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
    }

    private void product(String productImport, String itm8, String ean, String name, String nomenclature) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, brand, unit, net_content, sale_price, stock, active,
                    nomenclature, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, 'MARKA', 'szt.', 1, 4.99, 5, true, ?, ?::uuid, ?::uuid)""",
                store, itm8, ean, name, nomenclature, productImport, productImport);
        String region = nomenclature.substring(0, 2);
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 1, 1, 0, 0) returning id""", String.class, store);
        jdbc.update("""
                insert into nomenclatures (store_id, code, level, name, last_import_id)
                select ?::uuid, ?, 'REGION', ?, ?::uuid
                where not exists (select 1 from nomenclatures where store_id = ?::uuid and code = ?)""",
                store, region, "01".equals(region) ? "NABIAL" : "CHEMIA", nomenclatureImport, store, region);
    }

    private void sales(String itm8, LocalDate day, int quantity) {
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), ?, ?, 1, 1, 0, 0) returning id""",
                String.class, store, day, day);
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, null, ?, 0, 10, 0, 0, ?::uuid)""", store, day, itm8, quantity, salesImport);
    }

    private void baseLine(String delivery, int lineNo, String itm8, String ean, LocalDate bestBefore, String coli,
            String pack) {
        jdbc.update("""
                insert into base_delivery_lines (delivery_id, line_no, carrier, itm8, name, pack, best_before, ean,
                    supplier_code, coli_ordered, coli_prepared, purchase_price, vat_rate, vat_value, net_value,
                    gross_value, region_code, family_code, subfamily_code)
                values (?::uuid, ?, '42799515', ?, 'MLEKO', ?::numeric, ?, ?, '538', ?::numeric, ?::numeric, 1, 5, 0,
                    0, 0, '01', '01', '01')""",
                delivery, lineNo, itm8, pack, bestBefore, ean, coli, coli);
    }

    private String collectorGet(String key, String url) throws Exception {
        return new String(mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + key))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private String collectorPost(String key, String lines) throws Exception {
        return mvc.perform(post("/api/collector/shelf/actions").header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("lines", lines))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private Cookie employee(String permissions) throws Exception {
        String username = "sm" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), TestRanks.role(jdbc, permissions));
        TestRanks.join(jdbc, userId, store);
        return login(username, "haslo-pracownika");
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String path(String suffix) {
        return "/api/stores/" + store + "/shelf-map" + suffix;
    }
}
