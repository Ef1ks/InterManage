package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.product.service.ProductImportService;
import com.jayway.jsonpath.JsonPath;
import com.lowagie.text.pdf.PdfReader;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class InventoryIntegrationTests {

    private static final String BUTTER = "0000006893790";
    private static final String EAN = "5900000000001";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ApplicationEventPublisher events;

    private Cookie owner;
    private String storeId;
    private String files;
    private String inventories;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        storeId = JsonPath.read(json("/api/settings/stores",
                "{\"number\":\"" + number + "\",\"name\":\"Sklep inwentury\",\"active\":true}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        files = "/api/stores/" + storeId + "/collector-files";
        inventories = "/api/stores/" + storeId + "/inventories";
    }

    @Test
    void oneInventoryAtATimeAndClosingCanBeUndone() throws Exception {
        mvc.perform(get(inventories + "/current").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.inventory").isEmpty());
        String id = open(48, Duration.ofHours(1));
        json(inventories, inventory(49, Duration.ZERO)).andExpect(status().isConflict());
        json(inventories, inventory(0, Duration.ZERO)).andExpect(status().isBadRequest());
        mvc.perform(put(inventories + "/" + id).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(inventory(50, Duration.ofDays(-1)))).andExpect(status().isBadRequest());
        mvc.perform(put(inventories + "/" + id).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(inventory(50, Duration.ofHours(2)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(50));

        mvc.perform(post(inventories + "/" + id + "/close").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.closedBy").isNotEmpty());
        String next = open(51, Duration.ZERO);
        mvc.perform(post(inventories + "/" + id + "/reopen").cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(post(inventories + "/" + next + "/close").cookie(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(post(inventories + "/" + id + "/reopen").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.closedAt").isEmpty());
        mvc.perform(get(inventories).cookie(owner)).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].number").value(50));
    }

    @Test
    void listFromCollectorIsLoadedOnceIntoOpenInventory() throws Exception {
        String key = newCollector();
        // Bez trwającej inwentury: plik czeka, kolektor dostaje powód, a nic samo później nie rusza.
        String early = UUID.randomUUID().toString();
        assertThat(send(key, early, "Nabiał", "1", "2")).contains("output=ok").contains("macro=Nie ma trwającej");
        assertThat(jobs()).isZero();
        String inventory = open(48, Duration.ofHours(1));
        assertThat(jobs()).isZero();
        assertThat(mvc.perform(get("/api/collector/status").header(HttpHeaders.AUTHORIZATION, "Bearer " + key))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("inventory=48 Testowa");
        mvc.perform(get(inventories + "/" + inventory).cookie(owner))
                .andExpect(jsonPath("$.files.length()").value(1))
                .andExpect(jsonPath("$.files[0].status").value("WAITING"))
                .andExpect(jsonPath("$.files[0].lists[0]").value("Nabiał"));
        String waiting = JsonPath.read(mvc.perform(get(files).cookie(owner)).andReturn().getResponse()
                .getContentAsString(), "$[0].id");
        load(waiting, false).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("INVENTORY_LOAD"))
                .andExpect(jsonPath("$.title", containsString("do inwentury 48")));
        // Drugi raz ani przyciskiem, ani plikiem, ani drugą inwentaryzacją z tej samej listy, ani po cofnięciu.
        load(waiting, true).andExpect(status().isConflict());
        mvc.perform(get(files + "/" + waiting + "/file").cookie(owner)).andExpect(status().isConflict());
        json(files + "/" + waiting + "/loaded", "{\"fileName\":\"INVENTAIRE_x.Traite0\"}")
                .andExpect(status().isConflict());
        json(files, "{\"kind\":\"INVENTORY\",\"listIds\":[\"" + early + "\"]}").andExpect(status().isConflict());
        mvc.perform(delete(files + "/" + waiting).cookie(owner).with(csrf())).andExpect(status().isConflict());
        String mark = jdbc.queryForObject("select id::text from collector_list_protocols where list_id = ?::uuid",
                String.class, early);
        mvc.perform(delete("/api/stores/" + storeId + "/collector-lists/" + early + "/protocols/" + mark)
                .cookie(owner).with(csrf())).andExpect(status().isConflict());

        // Druga lista (0 = policzono i nie ma) od razu z kolektora; powtórzona wysyłka nie zleca drugiego makra.
        String second = UUID.randomUUID().toString();
        assertThat(send(key, second, "Zaplecze", "0", "3.5")).contains("macro=ok");
        assertThat(send(key, second, "Zaplecze", "0", "3.5")).contains("macro=ok");
        assertThat(send(key, UUID.randomUUID().toString(), "Puste", "0", "0")).contains("macro=ok");
        assertThat(jobs()).isEqualTo(3);
        List<String> names = jdbc.queryForList("select file_name from store_file_queue where store_id = ?::uuid",
                String.class, storeId);
        assertThat(names).hasSize(3).allMatch(name -> name.matches(
                "INVENTAIRE_\\d{8}_\\d{6}_IM[A-Z2-9]{6}_[A-Za-z0-9]+\\.Traite0"));

        mvc.perform(get(inventories + "/" + inventory + "/articles").cookie(owner))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].ean").value(EAN))
                .andExpect(jsonPath("$.items[0].counted").value(5.5))
                .andExpect(jsonPath("$.items[0].parts.length()").value(3))
                .andExpect(jsonPath("$.items[0].parts[0].fileId").value(waiting));
        mvc.perform(get(inventories + "/" + inventory + "/articles?search=mas%C5%82o_").cookie(owner))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get(inventories + "/" + inventory + "/articles?search=maslo").cookie(owner))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void collectorNotificationSaysWhatTheListBecame() throws Exception {
        String key = newCollector();
        MvcResult stream = mvc.perform(get("/api/stores/" + storeId + "/live").cookie(owner))
                .andExpect(request().asyncStarted()).andReturn();
        send(key, UUID.randomUUID().toString(), "Nabial", "1", "2");
        assertThat(received(stream, 1).getFirst()).contains("\"output\":\"INVENTORY\"")
                .contains("\"label\":\"Inwentaryzacja\"").contains("\"macro\":\"Nie ma");

        open(48, Duration.ofHours(1));
        String id = UUID.randomUUID().toString();
        send(key, id, "Zaplecze", "0", "3");
        assertThat(received(stream, 2).getLast()).contains("\"name\":\"Zaplecze\"").contains("\"macro\":\"ok\"")
                .contains("\"inventory\":\"48 Testowa\"");
        // Urwane potwierdzenie: ta sama lista nie daje drugiego powiadomienia, następna daje.
        send(key, id, "Zaplecze", "0", "3");
        send(key, UUID.randomUUID().toString(), "Chlodnia", "0", "1");
        assertThat(received(stream, 3)).hasSize(3);
    }

    /** Wiadomości na żywo o listach z kolektora, gdy jest ich już {@code count} (strumień pisze inny wątek). */
    private static List<String> received(MvcResult stream, int count) throws Exception {
        List<String> found = List.of();
        for (int i = 0; i < 100; i++) {
            found = stream.getResponse().getContentAsString(StandardCharsets.UTF_8).lines()
                    .filter(line -> line.contains("\"action\":\"received\"")).toList();
            if (found.size() >= count) {
                return found;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Wiadomości: " + found);
    }

    @Test
    void failedMacroCanBeRepeatedOnlyWhenFileDidNotEnter() throws Exception {
        open(48, Duration.ofHours(1));
        String id = table(EAN, 4);
        String job = JsonPath.read(load(id, false).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");

        // Zatrzymane przed wczytaniem: od razu jeszcze raz.
        failed(job, "0");
        mvc.perform(get(files).cookie(owner)).andExpect(jsonPath("$[0].load.again").value("ALLOWED"))
                .andExpect(jsonPath("$[0].load.status").value("FAILED"));
        String second = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/agent-macros/" + job + "/retry")
                        .cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.title", startsWith("Inwentaryzacja IM")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, second))
                .contains("PDFPRINTALL|ahk_class AcrobatSDIWindow|180000|2");

        // Po „Tak”: tylko z potwierdzeniem, że pliku w Mercalys nie ma.
        failed(second, "1");
        mvc.perform(get(files).cookie(owner)).andExpect(jsonPath("$[0].load.again").value("CONFIRM"));
        load(id, false).andExpect(status().isConflict());
        load(id, true).andExpect(status().isOk());
        assertThat(jobs()).isEqualTo(3);
        // Plik do folderu sklepu poszedł raz, makro znajduje go po znaczniku.
        assertThat(jdbc.queryForObject("select count(*) from store_file_queue where store_id = ?::uuid",
                Integer.class, storeId)).isEqualTo(1);
    }

    @Test
    void fileFromBeforeInventoryAndSavedByHandAreGuarded() throws Exception {
        String id = table(EAN, 1);
        load(id, false).andExpect(status().isConflict());
        mvc.perform(get(files + "/" + id + "/file").cookie(owner)).andExpect(status().isOk());
        json(files + "/" + id + "/loaded", "{\"fileName\":\"INVENTAIRE_20261227_215554_IMABCDEF_jan.Traite0\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.load.again").value("CONFIRM"))
                .andExpect(jsonPath("$.load.jobId").isEmpty());
        jdbc.update("update collector_files set loaded_at = now() - interval '2 days' where id = ?::uuid", id);
        String inventory = open(48, Duration.ofHours(1));
        load(id, true).andExpect(status().isConflict());
        mvc.perform(get(inventories + "/" + inventory).cookie(owner)).andExpect(jsonPath("$.files.length()").value(0));
    }

    /**
     * Stan z ostatniego raportu, dopóki nie ma raportu z dnia zatrzymania; potem zatrzymany i kolejny raport ani zmiana
     * ceny go nie ruszają. Pojedyncza sztuka z czteropaka to 0,25, niepoliczony ze stanem 0 nigdy się nie pokazuje.
     */
    @Test
    void differencesUseStockFrozenOnChosenDay() throws Exception {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate tomorrow = today.plusDays(1);
        catalog(today, "10", "-1", "0", "3");
        String id = JsonPath.read(json(inventories, "{\"number\":48,\"startedAt\":\"" + Instant.now()
                .minus(Duration.ofHours(1)) + "\",\"stockDate\":\"" + tomorrow + "\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.stockFrozenAt").isEmpty())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String articles = inventories + "/" + id + "/articles";
        load(table(EAN, 4), false).andExpect(status().isOk());
        load(JsonPath.read(json(files, "{\"kind\":\"INVENTORY\",\"items\":[{\"itm8\":\"" + BUTTER + "\",\"ean\":"
                + "\"5900000000099\",\"name\":\"MASLO SZT\",\"quantity\":0.25}]}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.file.id"), false).andExpect(status().isOk());

        // Policzone dwoma kodami to jeden artykuł: 4,25 wobec 10 po 2 zł.
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].counted").value(4.25)).andExpect(jsonPath("$.items[0].stock").value(10))
                .andExpect(jsonPath("$.items[0].difference").value(-5.75))
                .andExpect(jsonPath("$.items[0].differenceValue").value(-11.5))
                .andExpect(jsonPath("$.items[0].parts.length()").value(2));
        // Stan -1 bez liczenia: różnica +1.
        mvc.perform(get(articles + "?scope=UNCOUNTED&sort=NAME").cookie(owner))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value("CHLEB")).andExpect(jsonPath("$.items[0].difference").value(1))
                .andExpect(jsonPath("$.items[0].counted").isEmpty())
                .andExpect(jsonPath("$.items[1].name").value("SOK")).andExpect(jsonPath("$.items[1].difference").value(-3));

        catalog(today, "9", "-1", "0", "3");
        imported();
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.items[0].stock").value(9));
        catalog(tomorrow, "8", "-1", "0", "3");
        imported();
        catalog(tomorrow.plusDays(1), "100", "50", "50", "50");
        jdbc.update("update products set purchase_price = 99, name = 'INNY' where store_id = ?::uuid", storeId);
        imported();
        mvc.perform(get(inventories + "/" + id).cookie(owner))
                .andExpect(jsonPath("$.inventory.stockFrozenAt", startsWith(tomorrow + "T06:15")))
                .andExpect(jsonPath("$.stockReportAt", startsWith(tomorrow + "T06:15")));
        mvc.perform(get(articles + "?scope=ALL").cookie(owner)).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[0].name").value("MASLO")).andExpect(jsonPath("$.items[0].stock").value(8))
                .andExpect(jsonPath("$.items[0].differenceValue").value(-7.5))
                .andExpect(jsonPath("$.summary.shortValue").value(-13.5))
                .andExpect(jsonPath("$.summary.overValue").value(2))
                .andExpect(jsonPath("$.summary.netValue").value(-11.5));

        mvc.perform(get(articles + "?scope=ALL&minimum=7&measure=VALUE").cookie(owner))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(articles + "?scope=ALL&minimum=3&measure=QUANTITY").cookie(owner))
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get(articles + "?scope=ALL&difference=OVER").cookie(owner))
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].name").value("CHLEB"));
        mvc.perform(get(articles + "?scope=ALL&nomenclatures=0101,33").cookie(owner))
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get(articles + "?minimum=-1").cookie(owner)).andExpect(status().isBadRequest());
        mvc.perform(get(inventories + "/" + id + "/nomenclatures").cookie(owner))
                .andExpect(jsonPath("$[0].code").value("01")).andExpect(jsonPath("$[0].counted").value(1))
                .andExpect(jsonPath("$[0].uncounted").value(1)).andExpect(jsonPath("$[0].shortValue").value(-7.5))
                .andExpect(jsonPath("$[0].uncountedValue").value(-6))
                .andExpect(jsonPath("$[0].families.length()").value(2));

        byte[] pdf = mvc.perform(get(articles + "/pdf?scope=ALL&difference=SHORT").cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        PdfReader reader = new PdfReader(pdf);
        assertThat(reader.getPageSizeWithRotation(1).getHeight())
                .isGreaterThan(reader.getPageSizeWithRotation(1).getWidth());
        reader.close();

        // Inny dzień odpina zatrzymane stany, powrót je przywraca.
        moveStockDay(id, today.plusDays(30)).andExpect(jsonPath("$.stockFrozenAt").isEmpty());
        moveStockDay(id, today.plusDays(90)).andExpect(status().isBadRequest());
        moveStockDay(id, tomorrow).andExpect(jsonPath("$.stockFrozenAt", startsWith(tomorrow + "T06:15")));
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.items[0].stock").value(8));
    }

    @Test
    void stockIsFrozenByHandAndWhenInventoryCloses() throws Exception {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        String id = JsonPath.read(json(inventories, "{\"number\":48,\"startedAt\":\"" + Instant.now()
                .minus(Duration.ofHours(1)) + "\",\"stockDate\":\"" + today.plusDays(1) + "\"}")
                .andReturn().getResponse().getContentAsString(), "$.id");
        String path = inventories + "/" + id;
        mvc.perform(post(path + "/freeze").cookie(owner).with(csrf())).andExpect(status().isConflict());
        catalog(today, "10", "-1", "0", "3");
        mvc.perform(post(path + "/close").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.stockFrozenAt", startsWith(today + "T06:15")));
        catalog(today, "0", "0", "0", "0");
        imported();
        mvc.perform(get(path + "/articles?scope=UNCOUNTED").cookie(owner)).andExpect(jsonPath("$.total").value(3));
        // Cofnięte zakończenie znów czeka na raport z wybranego dnia.
        mvc.perform(post(path + "/reopen").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.stockFrozenAt").isEmpty());
        mvc.perform(get(path + "/articles?scope=UNCOUNTED").cookie(owner)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(post(path + "/freeze").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.stockFrozenAt").isNotEmpty());
    }

    /** Zmiana ręczna liczy się jako różnica: lista wgrana później dolicza się do niej, jak w Mercalys. */
    @Test
    void quantityChangedByHandCountsInProgressAndLaterListsAddToIt() throws Exception {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        catalog(today, "10", "-1", "0", "3");
        String path = inventories + "/" + open(48, Duration.ofHours(1));
        String articles = path + "/articles";
        load(table(EAN, 4), false).andExpect(status().isOk());

        // Woda ma stan 0, więc nie wchodzi do postępu.
        mvc.perform(get(path + "/progress").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.all.counted").value(1)).andExpect(jsonPath("$.all.total").value(3))
                // 10 - 1 + 0 + 3: stan na minusie zmniejsza sumę.
                .andExpect(jsonPath("$.quantity.stock").value(12)).andExpect(jsonPath("$.quantity.counted").value(4))
                .andExpect(jsonPath("$.groups[0].code").value("01"))
                .andExpect(jsonPath("$.groups[0].part.counted").value(1))
                .andExpect(jsonPath("$.groups[0].part.total").value(2))
                .andExpect(jsonPath("$.groups[0].groups[1].code").value("0102"))
                .andExpect(jsonPath("$.groups[0].groups[1].groups[0].code").value("010201"));

        // Mięso, drób i garmaż (24, 36, 46) zostają w nomenklaturach, ale nie wchodzą do wyniku sklepu.
        breadNomenclature("360101");
        mvc.perform(get(path + "/progress").cookie(owner)).andExpect(jsonPath("$.all.total").value(2))
                .andExpect(jsonPath("$.quantity.stock").value(13))
                .andExpect(jsonPath("$.groups[1].code").value("36"))
                .andExpect(jsonPath("$.groups[1].production").value(true))
                .andExpect(jsonPath("$.groups[0].production").value(false));
        breadNomenclature("330101");
        // Anomalie: policzono 1 z 2 artykułów rejonu 01, więc raportu jeszcze nie ma.
        mvc.perform(get("/api/stores/" + storeId + "/stocktake-anomalies/" + path.substring(path.lastIndexOf('/') + 1))
                        .cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.scopes[0].regions").value("01"))
                .andExpect(jsonPath("$.scopes[0].counted").value(1))
                .andExpect(jsonPath("$.scopes[0].blocked").value("NOT_COUNTED"));

        correct(path, BUTTER, "4", "12").andExpect(status().isNoContent());
        correct(path, BUTTER, "4", "13").andExpect(status().isConflict());
        correct(path, BUTTER, "12", "12").andExpect(status().isBadRequest());
        correct(path, BUTTER, "12", "-1").andExpect(status().isBadRequest());
        correct(path, "0000000000099", "null", "1").andExpect(status().isNotFound());
        load(table(EAN, 3), false).andExpect(status().isOk());
        mvc.perform(get(articles).cookie(owner)).andExpect(jsonPath("$.items[0].counted").value(15))
                .andExpect(jsonPath("$.items[0].code").value(BUTTER))
                .andExpect(jsonPath("$.items[0].parts.length()").value(2))
                .andExpect(jsonPath("$.items[0].corrections[0].before").value(4))
                .andExpect(jsonPath("$.items[0].corrections[0].change").value(8))
                .andExpect(jsonPath("$.items[0].corrections[0].createdBy").isNotEmpty());

        // Wpisane 0 przy niepoliczonym: policzony.
        correct(path, "0000000000002", "null", "0").andExpect(status().isNoContent());
        mvc.perform(get(path + "/progress").cookie(owner)).andExpect(jsonPath("$.all.counted").value(2))
                .andExpect(jsonPath("$.quantity.counted").value(15));

        // Cofnąć da się tylko ostatnią zmianę artykułu.
        correct(path, BUTTER, "15", "20").andExpect(status().isNoContent());
        List<String> ids = JsonPath.read(mvc.perform(get(articles + "?search=maslo").cookie(owner)).andReturn()
                .getResponse().getContentAsString(), "$.items[0].corrections[*].id");
        undo(path, ids.get(0)).andExpect(status().isConflict());
        undo(path, ids.get(1)).andExpect(status().isNoContent());
        undo(path, ids.get(1)).andExpect(status().isConflict());
        undo(path, ids.get(0)).andExpect(status().isNoContent());
        mvc.perform(get(articles + "?search=maslo").cookie(owner)).andExpect(jsonPath("$.items[0].counted").value(7))
                .andExpect(jsonPath("$.items[0].corrections.length()").value(0));

        mvc.perform(post(path + "/close").cookie(owner).with(csrf())).andExpect(status().isOk());
        correct(path, BUTTER, "7", "8").andExpect(status().isConflict());
    }

    @Test
    void articlesAreFilteredByBrandAndLastSupplier() throws Exception {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        catalog(today, "10", "-1", "0", "3");
        jdbc.update("update products set brand = 'Dom, Las' where store_id = ?::uuid and name = 'MASLO'", storeId);
        jdbc.update("update products set brand = 'DOM' where store_id = ?::uuid and name = 'SOK'", storeId);
        delivery("1", "SOK SA", "0000000000004", today.minusDays(9));
        delivery("2", "HURT", "0000000000004", today.minusDays(2));
        delivery("3", "SOK SA", BUTTER, today.minusDays(5));
        String path = inventories + "/" + open(48, Duration.ofHours(1));
        mvc.perform(get(path + "/filter-options").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.brands.length()").value(3))
                .andExpect(jsonPath("$.brands[2].value").value("-")).andExpect(jsonPath("$.brands[2].count").value(1))
                .andExpect(jsonPath("$.suppliers.length()").value(3))
                .andExpect(jsonPath("$.suppliers[0].label", containsString("HURT")));

        String all = path + "/articles?scope=ALL&sort=NAME";
        String comma = JsonPath.read(mvc.perform(get(path + "/filter-options").cookie(owner)).andReturn().getResponse()
                .getContentAsString(), "$.brands[1].value");
        mvc.perform(get(all).param("brands", "", comma).cookie(owner)).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("MASLO"));
        mvc.perform(get(all).param("brands", "", "-").cookie(owner)).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("CHLEB"));
        // Liczy się ostatnia dostawa, nie każda.
        mvc.perform(get(all).param("suppliers", "", "2").cookie(owner)).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("SOK"));
        mvc.perform(get(all).param("suppliers", "", "1").cookie(owner)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get(path + "/articles/pdf?scope=ALL").param("suppliers", "", "2", "-").cookie(owner))
                .andExpect(status().isOk());
    }

    private void delivery(String supplier, String name, String itm8, LocalDate day) {
        String report = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines) values (?::uuid, 'raport.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, storeId);
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', ?, ?, 1, 20, 0, ?::uuid, ?::uuid) returning id::text""", String.class, storeId,
                supplier + day, day.atTime(8, 0), report, report);
        jdbc.update("""
                insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value,
                    supplier_code, supplier_name)
                values (gen_random_uuid(), ?::uuid, 1, ?, ?, 'X', 10, 20, ?, ?)""", document, itm8, EAN, supplier, name);
    }

    private ResultActions correct(String path, String code, String previous, String quantity) throws Exception {
        return json(path + "/corrections", "{\"code\":\"" + code + "\",\"previous\":" + previous + ",\"quantity\":"
                + quantity + "}");
    }

    private ResultActions undo(String path, String correction) throws Exception {
        return mvc.perform(delete(path + "/corrections/" + correction).cookie(owner).with(csrf()));
    }

    private ResultActions moveStockDay(String id, LocalDate day) throws Exception {
        return mvc.perform(put(inventories + "/" + id).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"number\":48,\"startedAt\":\""
                        + Instant.now().minus(Duration.ofHours(1)) + "\",\"stockDate\":\"" + day + "\"}"));
    }

    /** W zatrzymanych stanach, a przed zatrzymaniem w kartotece. */
    private void breadNomenclature(String code) {
        jdbc.update("update products set nomenclature = ? where store_id = ?::uuid and name = 'CHLEB'", code, storeId);
        jdbc.update("update store_inventory_stocks s set nomenclature = ? from store_inventory_snapshots x "
                + "where x.id = s.snapshot_id and x.inventory_id in (select id from store_inventories "
                + "where store_id = ?::uuid) and s.name = 'CHLEB'", code, storeId);
    }

    private void imported() {
        events.publishEvent(new ProductImportService.CatalogImported(UUID.fromString(storeId)));
    }

    /** Raport kartoteki z 6:15 tego dnia: masło, chleb, woda i sok z tymi stanami, zakup po 2 zł. */
    private void catalog(LocalDate day, String... stocks) {
        UUID report = UUID.randomUUID();
        jdbc.update("insert into product_imports (id, store_id, file_name, report_generated_at, imported_at, total_rows, "
                + "created_count, updated_count, unchanged_count, missing_count) values (?, ?::uuid, 'raport.xlsx', ?, "
                + "clock_timestamp(), 4, 4, 0, 0, 0)", report, storeId, day.atTime(6, 15));
        String[][] products = {{BUTTER, EAN, "MASLO", "010101"}, {"0000000000002", "5900000000002", "CHLEB", "330101"},
                {"0000000000003", "5900000000003", "WODA", "010101"}, {"0000000000004", "5900000000004", "SOK", "010201"}};
        for (int i = 0; i < products.length; i++) {
            if (jdbc.update("update products set stock = ?::numeric where store_id = ?::uuid and itm8 = ?", stocks[i],
                    storeId, products[i][0]) == 0) {
                jdbc.update("insert into products (id, store_id, itm8, ean, name, nomenclature, purchase_price, stock, "
                        + "first_seen_import_id, last_seen_import_id) values (gen_random_uuid(), ?::uuid, ?, ?, ?, ?, 2, "
                        + "?::numeric, ?, ?)", storeId, products[i][0], products[i][1], products[i][2], products[i][3],
                        stocks[i], report, report);
            }
        }
    }

    private void failed(String job, String stepsDone) {
        jdbc.update("update agent_macro_jobs set status = 'FAILED', started_at = now(), finished_at = now(), "
                + "steps_done = ? where id = ?::uuid", Integer.valueOf(stepsDone), job);
    }

    private int jobs() {
        return jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid and kind = "
                + "'INVENTORY_LOAD'", Integer.class, storeId);
    }

    private String open(int number, Duration ago) throws Exception {
        return JsonPath.read(json(inventories, inventory(number, ago)).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString(), "$.id");
    }

    private static String inventory(int number, Duration ago) {
        return "{\"number\":" + number + ",\"name\":\"Testowa\",\"startedAt\":\"" + Instant.now().minus(ago) + "\"}";
    }

    private String table(String ean, int quantity) throws Exception {
        return JsonPath.read(json(files, "{\"kind\":\"INVENTORY\",\"items\":[{\"itm8\":\"" + BUTTER + "\",\"ean\":\""
                + ean + "\",\"name\":\"MASLO\",\"quantity\":" + quantity + "}]}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.file.id");
    }

    private ResultActions load(String id, boolean confirmed) throws Exception {
        return json(files + "/" + id + "/load", "{\"copies\":2,\"confirmed\":" + confirmed + "}");
    }

    private ResultActions json(String url, String body) throws Exception {
        return mvc.perform(post(url).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String send(String key, String id, String name, String print, String quantity) throws Exception {
        String line = BUTTER + "\t" + EAN + "\t" + EAN + "\tMASLO EXTRA\t\t" + quantity + "\t" + quantity + "\t1\n";
        return mvc.perform(post("/api/collector/lists").header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("id=" + id
                                + "&started=20261227081500&name=" + URLEncoder.encode(name, StandardCharsets.UTF_8)
                                + "&output=inventory&print=" + print + "&lines="
                                + URLEncoder.encode(line, StandardCharsets.UTF_8)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String newCollector() throws Exception {
        String code = JsonPath.read(json("/api/stores/" + storeId + "/collectors", "{\"name\":\"Kolektor\"}")
                .andReturn().getResponse().getContentAsString(), "$[0].pairCode");
        return mvc.perform(post("/api/collector/pair").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("code=" + code + "&device=MC3190&version=1.0.0")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString().lines().filter(line -> line.startsWith("key="))
                .findFirst().orElseThrow().substring(4);
    }
}
