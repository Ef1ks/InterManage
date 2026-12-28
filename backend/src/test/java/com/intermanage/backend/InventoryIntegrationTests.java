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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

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
                .andExpect(jsonPath("$.items[0].quantity").value(5.5))
                .andExpect(jsonPath("$.items[0].parts.length()").value(3))
                .andExpect(jsonPath("$.items[0].parts[0].fileId").value(waiting));
        mvc.perform(get(inventories + "/" + inventory + "/articles?search=mas%C5%82o_").cookie(owner))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get(inventories + "/" + inventory + "/articles?search=maslo").cookie(owner))
                .andExpect(jsonPath("$.total").value(1));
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
