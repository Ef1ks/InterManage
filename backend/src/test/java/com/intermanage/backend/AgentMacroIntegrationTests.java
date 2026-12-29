package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.agent.component.AgentMachineStates;
import com.intermanage.backend.agent.service.AgentMacroWaitService;
import com.intermanage.backend.agent.service.DailyDataUpdateService;
import com.intermanage.backend.agent.service.MeaCodesMacroService;
import com.intermanage.backend.basedelivery.service.BaseDeliveryRunService;
import com.intermanage.backend.agent.service.PendingLabelsMacroService;
import com.intermanage.backend.agent.service.PriceControlMacroService;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.XlsWriter;
import com.intermanage.backend.product.service.ProductImportService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Makra na wolnym komputerze sklepu: wybór komputera ze stanu zgłaszanego przez agenta (odtwarzacz, ekran,
 * bezczynność), odliczanie z odmową, która przekazuje zlecenie dalej, jedno makro naraz w sklepie, wynik z zebranymi
 * kodami i makro „Uzupełnij ITM8” składane przez serwer z linii dokumentu.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.agent.product-file-macro.enabled=true",
        "app.agent.product-file-macro.delay=PT0.2S",
        "app.agent.price-control-macro.delay=PT0.2S"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class AgentMacroIntegrationTests {

    private static final List<String> HEADERS = List.of("Sklep", "Data_Bl", "Nr_Bl", "NrNosnika", "ITM8",
            "Nazwa_Produktu", "Marka", "PAK", "Kaucja", "Data_DLV", "Dni_dla_Sklepu", "EAN", "PKWiU", "Spolka",
            "Kod_MEA", "Nr_Zam_ITM", "Coli_Do_Przyg", "Coli_Przyg", "Ciezar_REEL", "C_Cesja", "C_Publi", "VAT",
            "Kwota_VAT", "Kwota_HT", "Kwota_TTC", "Kod_Sub", "Rejon", "Rodz", "Pod_Rodz", "Typ_Sprz", "Jed_Sprz", "CN",
            "GTU", "SP", "CNUF");

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AgentMacroWaitService macroWait;

    @Autowired
    AgentMachineStates states;

    @Autowired
    XlsWriter xlsWriter;

    @Autowired
    PriceControlMacroService priceControlMacros;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    PendingLabelsMacroService pendingLabels;

    @Autowired
    MeaCodesMacroService meaCodesMacros;

    @Autowired
    DailyDataUpdateService dailyUpdate;

    @Autowired
    BaseDeliveryRunService baseRuns;

    private Cookie owner;
    private String storeId;
    private String storeNumber;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        storeNumber = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber + "\",\"name\":\"Sklep makr\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        storeId = JsonPath.read(json, "$.id");
    }

    @Test
    void macroGoesToIdleComputerAndPassesOnWhenCancelled() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        String biuro = addAgent("Biuro");
        String zaplecze = addAgent("Zaplecze");

        // Bez zgłoszeń agentów nie ma wolnego komputera: zlecenie czeka w kolejce (tu je anulujemy).
        String waiting = JsonPath.read(collect(deliveryId).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queuePosition").value(1))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("agent nie odpowiada")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cancel(waiting).andExpect(jsonPath("$.status").value("CANCELLED"));

        // Kasa używana przed chwilą, biuro wolne od 10 min, zaplecze bez odtwarzacza makr.
        poll(kasa, 20, false, true).andExpect(jsonPath("$.offer").doesNotExist());
        poll(biuro, 600, false, true);
        poll(zaplecze, 3000, false, false);
        mvc.perform(get(base() + "/computers").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'Biuro')].free").value(true))
                .andExpect(jsonPath("$[?(@.name == 'Kasa')].available").value(true))
                .andExpect(jsonPath("$[?(@.name == 'Kasa')].free").value(false))
                .andExpect(jsonPath("$[?(@.name == 'Zaplecze')].available").value(false));

        String job = JsonPath.read(collect(deliveryId).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        // Drugie makro w tym czasie idzie równolegle na inny komputer, a biuro pokazuje, że ma już makro.
        String second = JsonPath.read(collect(deliveryId).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(get(base() + "/computers").cookie(owner))
                .andExpect(jsonPath("$[?(@.name == 'Biuro')].available").value(false))
                .andExpect(jsonPath("$[?(@.name == 'Biuro')].reason").value(
                        "trwa makro: Zbierz brakujące ITM8 · bon 09516050082"));
        // Trzecie czeka, bo oba komputery z odtwarzaczem mają już makro.
        String third = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("trwa inne makro")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cancel(third).andExpect(jsonPath("$.status").value("CANCELLED"));
        cancel(second).andExpect(jsonPath("$.status").value("CANCELLED"));

        poll(kasa, 20, false, true).andExpect(jsonPath("$.offer").doesNotExist());
        poll(biuro, 600, false, true)
                .andExpect(jsonPath("$.offer.id").value(job))
                .andExpect(jsonPath("$.offer.countdownSeconds").value(2))
                .andExpect(jsonPath("$.offer.title").value("Zbierz brakujące ITM8 · bon 09516050082"));

        // Ktoś pracuje na biurze: anuluje, makro idzie na kasę.
        agentPost(biuro, "/macro-jobs/" + job + "/decline", "{}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner))
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andExpect(jsonPath("$.declined[0]").value("Biuro"));
        agentPost(biuro, "/macro-jobs/" + job + "/start", "").andExpect(status().isConflict());
        // Strona po odświeżeniu: trwające makro na górze, z bonem i komputerem, wcześniejsza próba pod nim.
        mvc.perform(get(base() + "/recent").cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs.length()").value(4))
                .andExpect(jsonPath("$.jobs[0].id").value(third))
                .andExpect(jsonPath("$.jobs[1].id").value(second))
                .andExpect(jsonPath("$.jobs[2].id").value(job))
                .andExpect(jsonPath("$.jobs[2].status").value("OFFERED"))
                .andExpect(jsonPath("$.jobs[2].reference").value("09516050082"))
                .andExpect(jsonPath("$.jobs[2].computer").value("Kasa"))
                .andExpect(jsonPath("$.jobs[2].declined[0]").value("Biuro"))
                .andExpect(jsonPath("$.jobs[3].status").value("CANCELLED"))
                .andExpect(jsonPath("$.update").doesNotExist());

        String macro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + job + "/start", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collectsCodes").value(true))
                .andExpect(jsonPath("$.openLine").value("WINOPEN|Mercalys ahk_exe Mercalys.exe"))
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(macro).startsWith("# Zbierz brakujące ITM8: bon 09516050082, dostawcy 538")
                .contains("WINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .contains("WEBCOLLECT|Mercalys|dgArticles|ITM nie istnieje|0|")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("RUNNING"));

        agentPost(kasa, "/macro-jobs/" + job + "/finish",
                "{\"ok\":true,\"message\":\"Zebrano 2 kody\",\"codes\":[\"0000061652855\",\"61700001\",\"x\"]}")
                .andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.codes", org.hamcrest.Matchers.contains("61652855", "61700001")));

        // Wpisanie kodów: makro z linii dokumentu (dostawca, opakowanie, cena, data usunięcia = bon + 2 lata).
        // Komputer z zablokowanym ekranem odpada, więc idzie na kasę mimo dłuższej bezczynności biura.
        poll(biuro, 900, true, true);
        poll(kasa, 30, false, true);
        String apply = JsonPath.read(mvc.perform(post(base() + "/itm8-apply").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"deliveryId":"%s","codes":["61652855","99999999"]}""".formatted(deliveryId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andExpect(jsonPath("$.itemCount").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String applyMacro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + apply + "/start", "")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(applyMacro).contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a5900497047708{Enter}")
                .contains("WEBKEY|Mercalys|txtZ02_Itm_TxtBox|^a61652855{Tab}")
                .contains("WEBKEY|Mercalys|lstZ04_Fournisseur_TxtBox|^a538{Tab}")
                .contains("WEBKEY|Mercalys|txnZ07_Conditionnement_TxtBox|^a12{Tab}")
                .contains("WEBKEY|Mercalys|txdZ09_DateSuppr_TxtBox|^a021128{Tab}")
                .contains("WEBKEY|Mercalys|txtZ14_PANet_TxtBox|^a3,19{Tab}");
        agentPost(kasa, "/macro-jobs/" + apply + "/finish", "{\"ok\":false,\"message\":\"Błąd makra\"}")
                .andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + apply).cookie(owner))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.message").value("Błąd makra"));
    }

    @Test
    void meaCodesFromPendingListGoToComputer() throws Exception {
        uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);

        // Kod spoza listy do wpisania (także z poleceniem makra w treści) nie przejdzie.
        meaCodes("[\"52817\",\"99999\"]").andExpect(status().isBadRequest());
        meaCodes("[\"52817|x\"]").andExpect(status().isBadRequest());
        meaCodes("[]").andExpect(status().isBadRequest());

        String job = JsonPath.read(meaCodes("[\"52817\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("MEA_CODES"))
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String macro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + job + "/start", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collectsCodes").value(false))
                .andExpect(jsonPath("$.timeoutMinutes").value(360))
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(macro).startsWith("# Kody MEA: 1\r\nWINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .contains("WEBKEY|Mercalys|txtZ1_LibelleCadencier_TxtBox|^a52817{Enter}")
                .contains("WEBIFROW|Mercalys|txtZ1_LibelleCadencier_TxtBox|dgDetail|ibtC11_Traitement|1|52817|mea-52817|30000")
                .contains("#STEP|kod MEA 52817\r\n# Kod MEA 52817\r\n")
                .endsWith("LABEL|mea-52817\r\n#ENDSTEPS\r\nWINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        agentPost(kasa, "/macro-jobs/" + job + "/finish",
                "{\"ok\":true,\"message\":\"52817: obsłużone pliki: 2 (0 wierszy)\"}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.message").value("52817: obsłużone pliki: 2 (0 wierszy)"));

        // Wpisany kod potwierdza koniec makra, w imieniu osoby, która je zleciła.
        awaitMeaPending(0);
        mvc.perform(get("/api/stores/" + storeId + "/mea-codes").cookie(owner))
                .andExpect(jsonPath("$.confirmations[0].codes[0]").value("52817"))
                .andExpect(jsonPath("$.confirmations[0].confirmedBy").isNotEmpty());
        // Udane makro nie ma czego wznawiać.
        resume(job).andExpect(status().isConflict());
    }

    /** Inwentaryzacja zostawia otwartą historię: wychodzi z niej każde następne makro na swoim początku. */
    @Test
    void everyMacroButInventoryLeavesOpenHistoryFirst() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        String leave = "WINOPEN|Mercalys ahk_exe Mercalys.exe\r\n"
                + "WEBIFSEEN|Mercalys|mnTp_ARTICLE|historia-zamknieta|5000\r\nWEBCLICK|Mercalys|mnTp_ARTICLE\r\n";
        // Bez względu na poprzednie makro: serwer nie wie o makrach ze schowka (29.12.2026: „Zamknij faktury”).
        assertThat(startedCollect(kasa, deliveryId)).contains(leave);
        assertThat(startedCollect(kasa, deliveryId)).contains(leave);
        // Aktualizacja danych, którą agent robi sam przy starcie komputera, idzie poza kolejką.
        agentPost(kasa, "/report-macro", "{\"kinds\":[],\"automatic\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.containsString(leave)));
    }

    /** Następna lista rusza od otwartej historii, więc inwentaryzacja z niej nie wychodzi. */
    @Test
    void inventoryStaysInOpenHistory() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        String job = JsonPath.read(collect(deliveryId).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.update("update agent_macro_jobs set kind = 'INVENTORY_LOAD' where id = ?::uuid", job);
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("historia-zamknieta"))));
    }

    /** Treść „Zbierz brakujące ITM8” wydana komputerowi; makro kończy się od razu. */
    private String startedCollect(String kasa, String deliveryId) throws Exception {
        poll(kasa, 900, false, true);
        String job = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("OFFERED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String macro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.macro");
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"\",\"codes\":[]}")
                .andExpect(status().isNoContent());
        return macro;
    }

    @Test
    void meaCodeWithoutFileInMercalysStaysOnList() throws Exception {
        uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        String job = JsonPath.read(meaCodes("[\"52817\"]").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"52817: obsłużone pliki: 0\"}")
                .andExpect(status().isNoContent());
        Thread.sleep(500);
        mvc.perform(get("/api/stores/" + storeId + "/mea-codes").cookie(owner))
                .andExpect(jsonPath("$.pending[0].code").value("52817"))
                .andExpect(jsonPath("$.confirmations").isEmpty());
    }

    @Test
    void unconfirmedMeaCodesGoToComputerAutomatically() throws Exception {
        // Bon bez komputera w sklepie: kod czeka na liście, makro rusza, gdy komputer jest wolny. Automat włączony
        // dopiero po wgraniu bonu, żeby jego zlecenie z tła nie ścigało się z tym poniżej (dwa zlecenia, drugie
        // w kolejce bez komputera).
        uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        ReflectionTestUtils.setField(meaCodesMacros, "enabled", true);
        try {
            meaCodesMacros.tryDispatch(UUID.fromString(storeId));
            String job = awaitMeaJob();
            mvc.perform(get(base() + "/" + job).cookie(owner))
                    .andExpect(jsonPath("$.kind").value("MEA_CODES"))
                    .andExpect(jsonPath("$.computer").value("Kasa"));
            agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
            agentPost(kasa, "/macro-jobs/" + job + "/finish",
                    "{\"ok\":true,\"message\":\"52817: obsłużone pliki: 1\"}").andExpect(status().isNoContent());
            awaitMeaPending(0);
            String confirmation = JsonPath.read(mvc.perform(get("/api/stores/" + storeId + "/mea-codes").cookie(owner))
                    .andExpect(jsonPath("$.confirmations[0].codes[0]").value("52817"))
                    .andExpect(jsonPath("$.confirmations[0].confirmedBy").value(org.hamcrest.Matchers.nullValue()))
                    .andReturn().getResponse().getContentAsString(), "$.confirmations[0].id");

            // Kod, który makro niedawno sprawdziło, nie wraca od razu do makra (plik cadencier przyjdzie później).
            mvc.perform(delete("/api/stores/" + storeId + "/mea-codes/confirmations/" + confirmation).cookie(owner)
                    .with(csrf())).andExpect(status().isOk());
            jdbc.update("update agent_macro_jobs set created_at = created_at - interval '1 hour' where id = ?::uuid",
                    job);
            meaCodesMacros.tryDispatch(UUID.fromString(storeId));
            assertThat(meaJobCount()).isEqualTo(1);
            // Także po kilku godzinach: sprawdzony kod bez pliku automat pomija, zostaje do wpisania ręcznie.
            jdbc.update("update agent_macro_jobs set created_at = created_at - interval '5 hours' where id = ?::uuid",
                    job);
            meaCodesMacros.tryDispatch(UUID.fromString(storeId));
            assertThat(meaJobCount()).isEqualTo(1);
        } finally {
            ReflectionTestUtils.setField(meaCodesMacros, "enabled", false);
        }
    }

    /** Jedyny komputer jest zajęty w chwili końca innego makra: kody MEA ruszają, gdy zgłosi się jako wolny. */
    @Test
    void meaCodesStartWhenOnlyComputerBecomesFree() throws Exception {
        uploadDelivery();
        String kasa = addAgent("Kasa");
        ReflectionTestUtils.setField(meaCodesMacros, "enabled", true);
        try {
            meaCodesMacros.tryDispatch(UUID.fromString(storeId));
            agentPost(kasa, "/macro-jobs/poll", "{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                    + "\"busy\":true,\"playerVersion\":\"0.68\"}").andExpect(status().isOk());
            meaCodesMacros.tryDispatch(UUID.fromString(storeId));
            assertThat(meaJobCount()).isZero();
            poll(kasa, "0.68");
            for (int i = 0; i < 100 && meaJobCount() == 0; i++) {
                Thread.sleep(100);
            }
            String job = awaitMeaJob();
            mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.computer").value("Kasa"));
        } finally {
            ReflectionTestUtils.setField(meaCodesMacros, "enabled", false);
        }
    }

    private String awaitMeaJob() throws Exception {
        for (int i = 0; i < 50; i++) {
            List<String> ids = jdbc.queryForList("select id::text from agent_macro_jobs where store_id = ?::uuid "
                    + "and kind = 'MEA_CODES'", String.class, storeId);
            if (!ids.isEmpty()) {
                return ids.getFirst();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Automat nie zlecił makra kodów MEA");
    }

    /**
     * Komputer włączony przez noc: agent nie zaczyna aktualizacji (robi ją przy starcie), więc od 6:15 zleca ją serwer,
     * z raportami, których sklep dziś nie wgrał, raz dziennie; w tym czasie kody MEA czekają.
     */
    @Test
    void dailyDataUpdateRunsOnComputerLeftOnOvernight() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/file-locations").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locations\":{\"import:SALES:path\":\"P:\\\\IMPORT\\\\SPRZEDAZ.xlsx\"}}"))
                .andExpect(status().isOk());
        jdbc.update("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count, imported_at)
                values (?::uuid, 'sprzedaz.xlsx', now(), current_date - 3, current_date - 2, 0, 0, 0, 0,
                    now() - interval '2 days')""", storeId);
        String kasa = addAgent("Kasa");
        poll(kasa, "0.80");
        UUID store = UUID.fromString(storeId);
        ReflectionTestUtils.setField(dailyUpdate, "from", java.time.LocalTime.MIN);
        ReflectionTestUtils.setField(dailyUpdate, "enabled", true);
        try {
            assertThat(dailyUpdate.due(store)).isTrue();
            dailyUpdate.tryDispatch(store);
            List<String> ids = jdbc.queryForList("select id::text from agent_macro_jobs where store_id = ?::uuid "
                    + "and kind = 'DATA_UPDATE'", String.class, storeId);
            assertThat(ids).hasSize(1);
            String job = ids.getFirst();
            mvc.perform(get(base() + "/" + job).cookie(owner))
                    .andExpect(jsonPath("$.title").value("Codzienna aktualizacja danych (1)"))
                    .andExpect(jsonPath("$.computer").value("Kasa"));
            assertThat(dailyUpdate.due(store)).isTrue();
            agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
            agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Zapisano\"}")
                    .andExpect(status().isNoContent());

            // Raz dziennie: po udanej nawet z brakującym raportem już nie rusza.
            dailyUpdate.tryDispatch(store);
            assertThat(dailyUpdate.due(store)).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid "
                    + "and kind = 'DATA_UPDATE'", Long.class, storeId)).isEqualTo(1);

            // Komputer, który dziś sam zaczął aktualizację (start komputera), nie dostaje drugiej.
            jdbc.update("delete from agent_macro_jobs where store_id = ?::uuid", storeId);
            agentPost(kasa, "/report-macro", "{\"kinds\":[\"SALES\"],\"automatic\":false}")
                    .andExpect(status().isOk());
            assertThat(dailyUpdate.due(store)).isFalse();
        } finally {
            ReflectionTestUtils.setField(dailyUpdate, "enabled", false);
            ReflectionTestUtils.setField(dailyUpdate, "from", java.time.LocalTime.of(6, 15));
        }
    }

    private long meaJobCount() {
        return jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid and kind = 'MEA_CODES'",
                Long.class, storeId);
    }

    private void awaitMeaPending(int expected) throws Exception {
        int left = -1;
        for (int i = 0; i < 50; i++) {
            List<?> pending = JsonPath.read(mvc.perform(get("/api/stores/" + storeId + "/mea-codes").cookie(owner))
                    .andReturn().getResponse().getContentAsString(), "$.pending");
            left = pending.size();
            if (left == expected) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Kodów MEA do wpisania: " + left + ", oczekiwano " + expected);
    }

    /**
     * Bony pobrane w tle przy włączonym automacie wprowadzają się same, po jednym w sklepie: nowe artykuły (CADBEZP na
     * 538) wczytane makrem, zbieranie ITM8, a bez bonu w Obsłudze BL bazy plik dostawy i zbieranie jeszcze raz.
     */
    @Test
    void fetchedBaseDeliveriesAreEnteredAutomaticallyOneByOne() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        poll(kasa, "0.68");
        jdbc.update("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '538',
                    'SCAPR BAZA', '5252248481')""", storeId);
        String first = uploadDelivery("09516050082");
        String second = uploadDelivery("09516050083");
        for (String[] fetch : List.of(new String[] {"09516050082", first}, new String[] {"09516050083", second})) {
            jdbc.update("""
                    insert into base_delivery_portal_fetches (id, store_id, number, document_date, seen_at, attempts,
                        fetched_at, delivery_id, auto_run_at)
                    values (gen_random_uuid(), ?::uuid, ?, current_date, now(), 1, clock_timestamp(), ?::uuid, now())""",
                    storeId, fetch[0], fetch[1]);
        }
        UUID store = UUID.fromString(storeId);
        // Automat wyłączony (domyślnie): nic nie rusza.
        assertThat(baseRuns.startNext(store)).isFalse();
        automatic("BASE_DELIVERY_MACRO", true);
        assertThat(baseRuns.startNext(store)).isTrue();
        // Kolejna dostawa czeka na koniec pierwszej.
        assertThat(baseRuns.startNext(store)).isFalse();
        assertThat(runStage(second)).isNull();
        assertThat(runStage(first)).isEqualTo("ARTICLES");
        assertThat(jdbc.queryForObject("select auto from base_delivery_runs where delivery_id = ?::uuid",
                Boolean.class, first)).isTrue();

        // CADBEZP nowego artykułu (7 UP) na dostawcę 538 zapisuje agent, a makro go wczytuje.
        String articles = jdbc.queryForObject("""
                select id::text from store_file_queue
                where store_id = ?::uuid and folder_key = 'data-entry-product-file'""", String.class, storeId);
        agentSaved(kasa, articles);
        String productJob = awaitProductJob(0);
        agentPost(kasa, "/macro-jobs/" + productJob + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.containsString("|^a538{Enter}")));
        agentPost(kasa, "/macro-jobs/" + productJob + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        String collect = awaitRunJob(first, "ITM8_COLLECT", 0);

        // W Obsłudze BL bazy nie ma bonu: plik dostawy, po zapisie zbieranie jeszcze raz.
        agentPost(kasa, "/macro-jobs/" + collect + "/start", "").andExpect(status().isOk());
        String noFile = "{\"ok\":false,\"message\":\"W Obsłudze BL bazy nie ma pliku bonu 09516050082 od dostawców "
                + "538.\"}";
        agentPost(kasa, "/macro-jobs/" + collect + "/finish", noFile).andExpect(status().isNoContent());
        awaitRunStage(first, "NOTE_FILE");
        String noteFile = jdbc.queryForObject("""
                select id::text from store_file_queue
                where store_id = ?::uuid and folder_key = 'base-delivery-note-file'""", String.class, storeId);
        assertThat(jdbc.queryForObject("select file_name from store_file_queue where id = ?::uuid", String.class,
                noteFile)).startsWith("LIVRJPOL-095_09516050082_00538-");
        agentSaved(kasa, noteFile);
        String again = awaitRunJob(first, "ITM8_COLLECT", 1);

        // Drugi raz bez bonu: przebieg staje, a kolejka bierze następną dostawę.
        agentPost(kasa, "/macro-jobs/" + again + "/start", "").andExpect(status().isOk());
        poll(kasa, "0.68");
        agentPost(kasa, "/macro-jobs/" + again + "/finish", noFile).andExpect(status().isNoContent());
        for (int i = 0; i < 50 && runStage(second) == null; i++) {
            Thread.sleep(100);
        }
        assertThat(jdbc.queryForObject("select status from base_delivery_runs where delivery_id = ?::uuid",
                String.class, first)).isEqualTo("FAILED");
        assertThat(runStage(second)).isNotNull();
    }

    /**
     * Karty artykułów przed zbieraniem ITM8: nowy artykuł z kaucją w bonie (CADBEZP jej nie przenosi) dostaje kod
     * kaucji, a artykuł z kartoteki zablokowany na kasie z kg na multikodzie priorytetowym dostaje Przejście na kasy 4.
     */
    @Test
    void baseDeliveryRunSetsDepositsAndUnblocksTillsBeforeCollect() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        poll(kasa, "1.40");
        jdbc.update("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '538',
                    'SCAPR BAZA', '5252248481')""", storeId);
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, sale_unit_code,
                    till_code, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, '0000061700001', '2000000000001', 'SUROWKA Z KAPUSTY', '14 01 01', 'kg', 1, 2, 1,
                    true, ?::uuid, ?::uuid)""", storeId, imported, imported);
        String codesImported = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows)
                values (?::uuid, 'multikody.xlsx', 1) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, sale_unit, first_import_id, last_import_id)
                values (?::uuid, '0000061700001', '2000000000001', true, 'kg', ?::uuid, ?::uuid)""", storeId,
                codesImported, codesImported);
        String delivery = uploadDelivery("09516050082");
        jdbc.update("update base_delivery_lines set deposit = 'PLA' where delivery_id = ?::uuid and ean like '%7708'",
                delivery);
        jdbc.update("""
                insert into base_delivery_portal_fetches (id, store_id, number, document_date, seen_at, attempts,
                    fetched_at, delivery_id, auto_run_at)
                values (gen_random_uuid(), ?::uuid, '09516050082', current_date, now(), 1, clock_timestamp(),
                    ?::uuid, now())""", storeId, delivery);
        automatic("BASE_DELIVERY_MACRO", true);
        assertThat(baseRuns.startNext(UUID.fromString(storeId))).isTrue();
        assertThat(runStage(delivery)).isEqualTo("ARTICLES");

        String articles = jdbc.queryForObject("""
                select id::text from store_file_queue
                where store_id = ?::uuid and folder_key = 'data-entry-product-file'""", String.class, storeId);
        agentSaved(kasa, articles);
        String productJob = awaitProductJob(0);
        agentPost(kasa, "/macro-jobs/" + productJob + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + productJob + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());

        String cards = awaitRunJob(delivery, "BASE_CARDS", 0);
        assertThat(runStage(delivery)).isEqualTo("CARDS");
        agentPost(kasa, "/macro-jobs/" + cards + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("|lstZ45_Consigne_TxtBox|^a80{Tab}"),
                        org.hamcrest.Matchers.containsString("|lstZ43_PassageCaisse_TxtBox|^a4{Tab}"),
                        org.hamcrest.Matchers.containsString("WEBTILLS|"))));
        agentPost(kasa, "/macro-jobs/" + cards + "/finish", "{\"ok\":true,\"message\":\"Pominięto "
                + "61700001: Mercalys nie zapisał zmian na karcie, popraw ją ręcznie\"}")
                .andExpect(status().isNoContent());
        awaitRunJob(delivery, "ITM8_COLLECT", 0);
        assertThat(runStage(delivery)).isEqualTo("COLLECT");
        assertThat(jdbc.queryForObject("select message from base_delivery_runs where delivery_id = ?::uuid",
                String.class, delivery)).startsWith("Karty artykułów: kaucje 1, odblokowane na kasie 0, do poprawy ręcznie 1");
    }

    /**
     * Bon pobrany, gdy żaden komputer nie pracuje (noc, restart serwera), czeka w kolejce bez przebiegu i makr, a rusza
     * sam, gdy komputer się zgłosi. Wersja odtwarzacza z bazy wystarcza nowym artykułom.
     */
    @Test
    void automaticBaseDeliveryWaitsForComputerSeenBeforeRestart() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        // Zgłoszenie zapisuje wersję, a zgłoszenie bez odtwarzacza jej nie kasuje.
        String kasa = addAgent("Kasa");
        poll(kasa, "0.68");
        // Koniec dnia: odtwarzacz zamknięty.
        poll(kasa, 900, false, false);
        assertThat(jdbc.queryForObject("select player_version from store_agents where store_id = ?::uuid",
                String.class, storeId)).isEqualTo("0.68");

        // Komputer, który zgłosił się przed restartem: wersja tylko w bazie, bez stanu w pamięci.
        addAgent("Biuro");
        jdbc.update("""
                update store_agents set player_version = case when player_version is null then '0.68' else '0.50' end
                where store_id = ?::uuid""", storeId);
        jdbc.update("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '538',
                    'SCAPR BAZA', '5252248481')""", storeId);
        String delivery = uploadDelivery("09516050082");
        jdbc.update("""
                insert into base_delivery_portal_fetches (id, store_id, number, document_date, seen_at, attempts,
                    fetched_at, delivery_id, auto_run_at)
                values (gen_random_uuid(), ?::uuid, '09516050082', current_date, now(), 1, now(), ?::uuid, now())""",
                storeId, delivery);
        automatic("BASE_DELIVERY_MACRO", true);
        UUID store = UUID.fromString(storeId);
        assertThat(baseRuns.startNext(store)).isFalse();
        // Zablokowany ekran to jeszcze nie praca.
        poll(kasa, 900, true, true);
        assertThat(baseRuns.startNext(store)).isFalse();
        assertThat(runStage(delivery)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid", Long.class,
                storeId)).isZero();

        poll(kasa, "0.50");
        awaitRunStage(delivery, "ARTICLES");
        assertThat(jdbc.queryForObject("""
                select auto_note from base_delivery_portal_fetches where delivery_id = ?::uuid""", String.class,
                delivery)).isNull();
    }

    private String runStage(String deliveryId) {
        List<String> stages = jdbc.queryForList("select stage from base_delivery_runs where delivery_id = ?::uuid",
                String.class, deliveryId);
        return stages.isEmpty() ? null : stages.getFirst();
    }

    private void awaitRunStage(String deliveryId, String stage) throws Exception {
        for (int i = 0; i < 50 && !stage.equals(runStage(deliveryId)); i++) {
            Thread.sleep(100);
        }
        assertThat(runStage(deliveryId)).isEqualTo(stage);
    }

    /** {@code index}-te makro danego rodzaju dla bonu dostawy (po numerze bonu w odnośniku makra). */
    private String awaitRunJob(String deliveryId, String kind, int index) throws Exception {
        String bon = jdbc.queryForObject("select bon_number from base_delivery_runs where delivery_id = ?::uuid",
                String.class, deliveryId);
        List<String> ids = List.of();
        for (int i = 0; i < 50 && ids.size() <= index; i++) {
            ids = jdbc.queryForList("""
                    select id::text from agent_macro_jobs where store_id = ?::uuid and kind = ? and reference = ?
                    order by created_at""", String.class, storeId, kind, bon);
            if (ids.size() <= index) {
                Thread.sleep(100);
            }
        }
        assertThat(ids).hasSizeGreaterThan(index);
        return ids.get(index);
    }

    /** Agent zapisał plik z kolejki sklepu. */
    private void agentSaved(String key, String id) throws Exception {
        MvcResult wait = mvc.perform(get("/api/store-agent/file-queue/wait?timeout=5")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)).andReturn();
        if (wait.getRequest().isAsyncStarted()) {
            wait.getAsyncResult(5_000);
        }
        agentPost(key, "/file-queue/" + id + "/saved", "").andExpect(status().isNoContent());
    }

    @Test
    void failedMacroResumesFromStepWhereItStopped() throws Exception {
        uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        String job = JsonPath.read(meaCodes("[\"52817\"]").andExpect(status().isOk())
                .andExpect(jsonPath("$.stepsTotal").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        // AutoJob od 0.89: pierwsza linia opisu błędu mówi, ile kroków skończyło się przed nim.
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":false,\"message\":\"#DONE|0\\nZatrzymane na kroku 1 "
                + "z 1: kod MEA 52817.\\nBrak okna\"}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.message").value("Zatrzymane na kroku 1 z 1: kod MEA 52817.\nBrak okna"))
                .andExpect(jsonPath("$.stepsDone").value(0))
                .andExpect(jsonPath("$.resumable").value(true));
        mvc.perform(get(base() + "/recent").cookie(owner))
                .andExpect(jsonPath("$.jobs[0].resumable").value(true));

        String again = JsonPath.read(resume(job).andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("MEA_CODES"))
                .andExpect(jsonPath("$.title").value(org.hamcrest.Matchers.endsWith(" · wznowione, krok 1 z 1")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String macro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + again + "/start", "")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(macro).contains("#STEP|kod MEA 52817").endsWith("#ENDSTEPS\r\nWINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        // Wznawia się raz; stary wynik nie ma już przycisku.
        resume(job).andExpect(status().isConflict());
        mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.resumable").value(false));

        // Błąd bez wiadomego kroku (starszy AutoJob) nie da się wznowić.
        agentPost(kasa, "/macro-jobs/" + again + "/finish", "{\"ok\":false,\"message\":\"Błąd makra\"}")
                .andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + again).cookie(owner))
                .andExpect(jsonPath("$.stepsDone").doesNotExist())
                .andExpect(jsonPath("$.resumable").value(false));
        resume(again).andExpect(status().isConflict());
    }

    private ResultActions resume(String job) throws Exception {
        return mvc.perform(post(base() + "/" + job + "/resume").cookie(owner).with(csrf()));
    }

    @Test
    void baseDeliveryIsReceivedComparedAndClosed() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        String receiving = "/api/stores/" + storeId + "/base-deliveries/" + deliveryId + "/receiving";
        // Agent bez wersji odtwarzacza (sprzed 1.8.0) i starszy odtwarzacz nie wezmą tego makra.
        poll(kasa, 900, false, true);
        String waiting = JsonPath.read(base("base-receive", deliveryId).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("RetiloDo 0.67")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        poll(kasa, "0.66");
        mvc.perform(get(base() + "/" + waiting).cookie(owner)).andExpect(jsonPath("$.status").value("QUEUED"));
        cancel(waiting);
        poll(kasa, "0.67");
        // Bez zamówień nie ma czego kończyć.
        base("base-close", deliveryId).andExpect(status().isConflict());

        String job = JsonPath.read(base("base-receive", deliveryId).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String start = agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.uploads[0].key").value("538"))
                .andExpect(jsonPath("$.uploads[0].path")
                        .value("P:\\Production\\INTERMANAGE\\EXCEL\\BON_9516050082_538.xlsx"))
                .andExpect(jsonPath("$.uploads[1].key").value("88110"))
                .andReturn().getResponse().getContentAsString();
        String macro = JsonPath.read(start, "$.macro");
        assertThat(macro).contains("WINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .contains("WEBPICKRE|Mercalys|dgDetail|(?<!\\d)0*9516050082\\D+0*538(?!\\d)|30000|brak-538")
                .contains("WEBORDERPICK|Mercalys|ibtB1_Ajouter_ImageButton1,ibtB1_Ajouter_LnkBouton|538|"
                        + "SCAPR POLSKA SP.Z.O.O.|Base;Baza|")
                .contains("WEBPICKRE|Mercalys|dgDetail|(?<!\\d)0*88110(?!\\d)|5000|zatwierdz-dostawce-88110\r\n"
                        + "LABEL|zatwierdz-dostawce-88110\r\nWEBCLICK|Mercalys|btnB2_Valider_LnkBouton\r\n")
                .contains("WEBERRORS|Mercalys|btnB2_Supprimer_LnkBouton|niezgodne jednost;nieistniej;art.ju;doręczone|30000"
                        + "|art. dostarczony nie wybrany|btnB3_TraiterAnomalie_LnkBouton|lstZ04_NumLivraison_TxtBox"
                        + "|btnB2_CreationCde_LnkBouton|btnB3_Valider_LnkBouton|88110|SCAPR CNUF88110|Base;Baza"
                        + "|txeZ1_Code_TxtBox|dgDetail|btnB2_Valider_LnkBouton|Les Mousquetaires|puste|Oui\r\n")
                .contains("|Les Mousquetaires|Te linie nie;integracj;anomalie|Oui|pytanie-88110|")
                .contains("|Les Mousquetaires|Te linie nie;integracj;anomalie|Oui|pytanie-3-88110|")
                // Pobranie bez błędów nie czeka na rozpoznanie strony: Obsługę BL otwiera z menu.
                .contains("|Suma zaimportowanych|Fermer|bez-bledow-88110|ahk_class Internet Explorer_TridentDlgFrame"
                        + "|BoiteAlerte|Fermer|pobrane-88110|")
                .contains("LABEL|bez-bledow-88110\r\nWINCLOSEALL|ahk_class AcrobatSDIWindow|30000\r\n"
                        + "WEBIFSEEN|Mercalys|btnSelection_LnkBouton|start-88110|15000\r\nWEBGOTO|start-88110\r\n")
                .contains("EXCELSAVE|P:\\Production\\INTERMANAGE\\EXCEL\\BON_9516050082_88110.xlsx|180000")
                .doesNotContain("WEBORDERKNOWN")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        // Każdy przeskok ma swoją etykietę niżej w makrze.
        List<String> lines = macro.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\|");
            String target = switch (parts[0]) {
                case "WEBGOTO" -> parts[1];
                case "WEBIFORDER" -> parts[2];
                case "WEBORDERPICK" -> parts[7];
                case "WEBIFSEEN" -> parts[3];
                case "WEBPAGE" -> parts.length > 8 ? parts[8] : null;
                case "WEBPICKRE" -> parts.length > 5 ? parts[5] : null;
                default -> null;
            };
            if (target != null) {
                assertThat(lines.subList(i + 1, lines.size())).contains("LABEL|" + target);
            }
            for (int label = 12; parts[0].equals("WEBPAGE") && label < parts.length; label += 4) {
                assertThat(lines.subList(i + 1, lines.size())).contains("LABEL|" + parts[label]);
            }
        }

        // Bon tylko z listy startu; nieczytelny plik zostaje z opisem błędu.
        mvc.perform(multipart("/api/store-agent/macro-jobs/" + job + "/files")
                        .file(new MockMultipartFile("file", "x.xlsx", null, new byte[] {1})).param("key", "77")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + kasa)).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/store-agent/macro-jobs/" + job + "/files")
                        .file(new MockMultipartFile("file", "BON_9516050082_538.xls", null, note()))
                        .param("key", "538").header(HttpHeaders.AUTHORIZATION, "Bearer " + kasa))
                .andExpect(status().isNoContent());
        mvc.perform(multipart("/api/store-agent/macro-jobs/" + job + "/files")
                        .file(new MockMultipartFile("file", "BON_9516050082_88110.xlsx", null, new byte[] {1, 2, 3}))
                        .param("key", "88110").header(HttpHeaders.AUTHORIZATION, "Bearer " + kasa))
                .andExpect(status().isNoContent());
        // Makro padło po pierwszym dostawcy: jego numer i tak zostaje.
        agentPost(kasa, "/macro-jobs/" + job + "/finish",
                "{\"ok\":false,\"message\":\"Błąd\",\"codes\":[\"538=11233\",\"61652855\"]}")
                .andExpect(status().isNoContent());
        mvc.perform(get(receiving).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.suppliers[0].order.orderNumber").value("11233"))
                .andExpect(jsonPath("$.suppliers[0].note.content.number").value("11233"))
                .andExpect(jsonPath("$.suppliers[0].note.content.lines[0].quantity").value(12))
                .andExpect(jsonPath("$.suppliers[1].order").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.suppliers[1].note.content").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.suppliers[1].note.error").isNotEmpty());

        // Powtórka zna zamówienie z pierwszego przebiegu.
        poll(kasa, "0.67");
        String again = JsonPath.read(base("base-receive", deliveryId).andReturn().getResponse().getContentAsString(),
                "$.id");
        String second = JsonPath.read(agentPost(kasa, "/macro-jobs/" + again + "/start", "")
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(second).contains("WEBORDERKNOWN|538|11233\r\n");
        agentPost(kasa, "/macro-jobs/" + again + "/finish", "{\"ok\":true,\"message\":\"\",\"codes\":[]}")
                .andExpect(status().isNoContent());
        // Numer drugiego dostawcy wpisany ręcznie.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(receiving + "/order")
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierCode\":\"88110\",\"orderNumber\":\"11240\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suppliers[1].order.enteredBy").isNotEmpty());

        poll(kasa, "0.67");
        // Zakończenie dostaw idzie w sklepie samo: czeka na makro drugiego komputera, choć kasa jest wolna, a
        // późniejsze zlecenie czeka za nim.
        String biuro = addAgent("Biuro");
        agentPost(biuro, "/macro-jobs/poll", "{\"idleSeconds\":3000,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"0.66\"}").andExpect(status().isOk());
        String other = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String close = JsonPath.read(base("base-close", deliveryId).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(2))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("to makro idzie samo")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String later = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value("czeka na wcześniejsze makro sklepu"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cancel(later);
        agentPost(biuro, "/macro-jobs/" + other + "/start", "").andExpect(status().isOk());
        agentPost(biuro, "/macro-jobs/" + other + "/finish", "{\"ok\":true}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + close).cookie(owner))
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"));
        String closeMacro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + close + "/start", "")
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(closeMacro).contains("WEBRESULT|11233|538|09516050082\r\n")
                .contains("WEBRESULT|11240|88110|09516050082\r\n")
                .contains("WEBHEADERS|Mercalys|dgDetail|1|12|")
                .contains("|txtZ13_dateLivrEstimee_TxtBox|")
                .contains("#PDFAUTOCLOSE|ahk_class AcrobatSDIWindow\r\n"
                        + "#PDFBATCH|WINCLOSEALL|ahk_class AcrobatSDIWindow|1\r\n")
                .contains("WEBCLOSE|Mercalys|dgDetail|1|12|");
        agentPost(kasa, "/macro-jobs/" + close + "/finish",
                "{\"ok\":false,\"message\":\"Błąd\",\"codes\":[\"zamkniete=11233\"]}")
                .andExpect(status().isNoContent());
        mvc.perform(get(receiving).cookie(owner))
                .andExpect(jsonPath("$.suppliers[0].order.closedAt").isNotEmpty())
                .andExpect(jsonPath("$.suppliers[1].order.closedAt").value(org.hamcrest.Matchers.nullValue()));

        // Ręczne oznaczenie zatrzymuje makra, a cofnięte przywraca dostawę z otwartym zamówieniem.
        String deliveriesPath = "/api/stores/" + storeId + "/base-deliveries";
        String completed = deliveriesPath + "/" + deliveryId + "/completed";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(completed).cookie(owner)
                        .with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.completedAt").isNotEmpty())
                .andExpect(jsonPath("$.completedBy").isNotEmpty());
        base("base-close", deliveryId).andExpect(status().isConflict());
        base("base-receive", deliveryId).andExpect(status().isConflict());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(completed).cookie(owner)
                        .with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.completedAt").value(org.hamcrest.Matchers.nullValue()));

        // Zamówienia nie ma już na liście Mercalys: makro kończy się bez kodu, a dostawa i tak jest zakończona.
        poll(kasa, "0.67");
        String rest = JsonPath.read(base("base-close", deliveryId).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(1)).andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + rest + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + rest + "/finish", "{\"ok\":true,\"message\":\"\",\"codes\":[]}")
                .andExpect(status().isNoContent());
        mvc.perform(get(receiving).cookie(owner))
                .andExpect(jsonPath("$.suppliers[1].order.closedAt").isNotEmpty());
        mvc.perform(get(deliveriesPath + "/" + deliveryId).cookie(owner))
                .andExpect(jsonPath("$.completedAt").isNotEmpty())
                .andExpect(jsonPath("$.completedBy").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(completed).cookie(owner)
                        .with(csrf())).andExpect(status().isConflict());
    }

    /** Plik nowych artykułów zapisany przez agenta sam zleca makro; w trakcie innego makra czeka na jego koniec. */
    @Test
    void productFileSavedByAgentStartsMacro() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        jdbc.update("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '0152',
                    'GOBARTO', '5252344078')""", storeId);
        // Odtwarzacz bez potrzebnych poleceń: sklep wczytuje pliki jak dotąd.
        poll(kasa, "0.67");
        saveFile(kasa, "data-entry-product-file", "0");
        poll(kasa, "0.68");
        // Inny plik (protokół) ani plik, którego nie wydał serwer, makra nie uruchamia.
        saveFile(kasa, "deli-order-proto", "PROTO1.Traite0", new byte[] {1, 2, 3});
        saveFile(kasa, "data-entry-product-file", "CADBEZP-OBCY.xls", new byte[] {1, 2, 3});
        Thread.sleep(600);
        assertThat(productJobs()).isEmpty();

        // Automat wyłączony w sklepie: plik wczytuje człowiek, a po włączeniu stary plik nie rusza.
        automatic("PRODUCT_FILE_MACRO", false);
        saveFile(kasa, "data-entry-product-file", "00");
        Thread.sleep(600);
        assertThat(productJobs()).isEmpty();
        expected("CADBEZP-GOBARTO-00.xls", false);
        automatic("PRODUCT_FILE_MACRO", true);
        Thread.sleep(600);
        assertThat(productJobs()).isEmpty();

        saveFile(kasa, "data-entry-product-file", "1");
        saveFile(kasa, "data-entry-product-file", "2");
        String job = awaitProductJob(0);
        // Plik wczyta komputer, więc przeglądarka o nic nie pyta.
        expected("CADBEZP-GOBARTO-1.xls", true);
        expected("CADBEZP-OBCY.xls", false);
        mvc.perform(get(base() + "/" + job).cookie(owner))
                .andExpect(jsonPath("$.kind").value("PRODUCT_FILES"))
                .andExpect(jsonPath("$.countdownSeconds").value(2))
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"));
        String started = agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.requiredFiles[0]")
                        .value("H:\\GCOM\\INTERMANAGE\\CAD_BEZP\\CADBEZP-GOBARTO-1.xls"))
                .andReturn().getResponse().getContentAsString();
        String macro = JsonPath.read(started, "$.macro");
        assertThat(macro).contains("WINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .contains("WEBKEY|Mercalys|lstZ4_Fournisseur_TxtBox|^a152{Enter}\r\n")
                .contains("WEBVALUE|Mercalys|chkZ7_CadComplet_CheckBox1|^nie$|")
                .contains("FILEOPEN|H:\\GCOM\\INTERMANAGE\\CAD_BEZP\\CADBEZP-GOBARTO-1.xls|")
                .contains("WEBVATCODE\r\nWEBVATCODE|5900344046236|6\r\nWEBFIXCN|Mercalys|ca-e013|")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        // Każdy przeskok ma swoją etykietę niżej w makrze.
        List<String> lines = macro.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\|");
            for (int label = 8; parts[0].equals("WEBPAGE") && label < parts.length; label += 4) {
                assertThat(lines.subList(i + 1, lines.size())).contains("LABEL|" + parts[label]);
            }
        }
        // Działające makro się nie powtarza, a plik zapisany w jego trakcie czeka.
        mvc.perform(post(base() + "/" + job + "/retry").cookie(owner).with(csrf())).andExpect(status().isConflict());
        saveFile(kasa, "data-entry-product-file", "3");
        Thread.sleep(600);
        int before = productJobs().size();
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        // Udane makro samo dodaje nowe artykuły do bazy (bez pytania), nieudane nie.
        for (int i = 0; i < 50 && drafts() == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(drafts()).isEqualTo(1);
        jdbc.update("update product_drafts set removed_at = now(), removed_reason = 'CANCELLED' where store_id = ?::uuid",
                storeId);
        String next = awaitProductJob(before);
        // Odmowa jedynego komputera: ponowić da się z przeglądarki, te same pliki.
        agentPost(kasa, "/macro-jobs/" + next + "/decline", "{}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + next).cookie(owner)).andExpect(jsonPath("$.status").value("NO_COMPUTER"));
        mvc.perform(post(base() + "/" + next + "/retry").cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}")).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(drafts()).isZero();
        // Wczytane ręcznie: artykuły dodaje człowiek, też bez prawa zlecania makr.
        mvc.perform(post(base() + "/" + next + "/loaded").cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}")).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(drafts()).isEqualTo(1);
        mvc.perform(post(base() + "/" + job + "/loaded").cookie(owner).with(csrf())).andExpect(status().isConflict());
        poll(kasa, "0.68");
        String again = JsonPath.read(mvc.perform(post(base() + "/" + next + "/retry").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OFFERED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + again + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + again + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        // Każdy plik trafił do makra, a pierwsze makro (pliki ma już następne) nie da się ponowić.
        mvc.perform(post(base() + "/" + next + "/retry").cookie(owner).with(csrf())).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue where store_id = ?::uuid
                  and macro_requested_at is not null and macro_job_id is null""", Integer.class, storeId))
                .isZero();

        // Jedyny komputer zajęty (np. aktualizacja danych rano): makro czeka w kolejce i rusza, gdy komputer wolny.
        agentPost(kasa, "/macro-jobs/poll", "{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":true,\"playerVersion\":\"0.68\"}").andExpect(status().isOk());
        int queuedBefore = productJobs().size();
        saveFile(kasa, "data-entry-product-file", "4");
        String waiting = awaitProductJob(queuedBefore);
        mvc.perform(get(base() + "/" + waiting).cookie(owner)).andExpect(jsonPath("$.status").value("QUEUED"));
        poll(kasa, "0.68");
        mvc.perform(get(base() + "/" + waiting).cookie(owner)).andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"));
    }

    /** Zmiana cen w folderze sklepu sama zleca makro na preferowanym komputerze, po „Anuluj” wraca za 10 minut. */
    @Test
    void priceChangeInFolderStartsMacroOnPreferredComputer() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        String biuro = addAgent("Biuro");
        String biuroId = jdbc.queryForObject("select id from store_agents where store_id = ?::uuid and name = 'Biuro'",
                String.class, storeId);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/" + biuroId + "/preferred").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"preferred\":true}"))
                .andExpect(status().isOk());
        pollTills(kasa, 3000, false);
        // Preferowany komputer wyłączony: zmiana czeka, choć kasa jest wolna.
        String first = priceChange();
        saveFile(kasa, "deli-order-proto", first, new byte[] {1, 2, 3});
        Thread.sleep(600);
        assertThat(priceJobs()).isEmpty();
        priceControl().andExpect(jsonPath("$.pending[0].macroWaiting").value(true));

        // Zmiana z automatu dostaw z bazy nie ma autora, a i tak dostaje makro.
        jdbc.update("update data_entry_price_control_files set created_by = null where store_id = ?::uuid", storeId);

        // Wyłączenie automatu zdejmuje czekające zmiany i nie zmienia drugiego ustawienia.
        automatic("PRICE_CONTROL_MACRO", false)
                .andExpect(jsonPath("$[?(@.feature == 'PRODUCT_FILE_MACRO')].enabled").value(true))
                .andExpect(jsonPath("$[?(@.feature == 'PRICE_CONTROL_MACRO')].enabled").value(false))
                .andExpect(jsonPath("$[?(@.feature == 'CAD_PRIORITY_MACRO')].enabled").value(false));
        priceControl().andExpect(jsonPath("$.pending[0].macroWaiting").value(false));
        pollTills(biuro, 5, false);
        agentPost(biuro, "/events", """
                {"events":[{"kind":"CREATED","folderKey":"CTRLPRIX","fileName":"%s"}]}""".formatted(first))
                .andExpect(status().isOk());
        priceControlMacros.dispatchWaiting();
        Thread.sleep(600);
        assertThat(priceJobs()).isEmpty();
        automatic("PRICE_CONTROL_MACRO", true);
        agentPost(biuro, "/events", """
                {"events":[{"kind":"PRESENT","folderKey":"CTRLPRIX","fileName":"%s"}]}""".formatted(first))
                .andExpect(status().isOk());
        for (int i = 0; i < 50 && priceJobs().isEmpty(); i++) {
            Thread.sleep(100);
        }
        pollTills(biuro, 5, false);
        priceControlMacros.dispatchWaiting();
        String job = priceJobs().getFirst();
        pollTills(kasa, 3000, false).andExpect(jsonPath("$.offer").doesNotExist());
        pollTills(biuro, 5, false).andExpect(jsonPath("$.offer.id").value(job))
                .andExpect(jsonPath("$.offer.countdownSeconds").value(2))
                .andExpect(jsonPath("$.offer.holdOnInput").value(true));
        // „Anuluj” na preferowanym nie przenosi makra na kasę, a zmiana wraca do czekania.
        agentPost(biuro, "/macro-jobs/" + job + "/decline", "{}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("NO_COMPUTER"));
        for (int i = 0; i < 50 && waitingForMacro() == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(waitingForMacro()).isEqualTo(1);
        pollTills(biuro, 5, false);
        priceControlMacros.dispatchWaiting();
        assertThat(priceJobs()).hasSize(1);
        jdbc.update("update data_entry_price_control_files set macro_retry_at = now() where store_id = ?::uuid", storeId);

        // Druga zmiana, zapisana z przeglądarki: główny agent widzi ją w folderze. Obie idą jednym makrem, bo pierwsza
        // jest starsza o kilka minut (bliższych makro nie rozróżniłoby w historii).
        first = moveBack(first, 5);
        String second = priceChange();
        pollTills(biuro, 5, false);
        agentPost(biuro, "/events", """
                {"events":[{"kind":"CREATED","folderKey":"CTRLPRIX","fileName":"%s"},
                  {"kind":"PRESENT","folderKey":"CTRLPRIX","fileName":"CTRLPRIX_20200101_101010_OBCY_x.traite0"}]}"""
                .formatted(second)).andExpect(status().isOk());
        for (int i = 0; i < 50 && priceJobs().size() < 2; i++) {
            Thread.sleep(100);
        }
        String next = priceJobs().get(1);
        String macro = JsonPath.read(agentPost(biuro, "/macro-jobs/" + next + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PRICE_CONTROL"))
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(macro).startsWith("# Wprowadzenie zmian cen: 2 ")
                .contains("WINOPEN|Mercalys ahk_exe Mercalys.exe\r\n").contains("LABEL|zmiana-cen-2\r\n")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        priceControl().andExpect(jsonPath("$.pending[0].macroWaiting").value(false));
        mvc.perform(post(base() + "/" + next + "/retry").cookie(owner).with(csrf())).andExpect(status().isConflict());

        // Pierwszą program sklepu wczytał, potem makro stanęło: ponowienie obejmuje tylko drugą.
        agentPost(biuro, "/events", "{\"events\":[{\"kind\":\"RENAMED\",\"folderKey\":\"CTRLPRIX\",\"fileName\":\"%s\"}]}"
                .formatted(first.replace(".traite0", ".Traite1"))).andExpect(status().isOk());
        agentPost(biuro, "/macro-jobs/" + next + "/finish", "{\"ok\":false,\"message\":\"Błąd makra\"}")
                .andExpect(status().isNoContent());
        Thread.sleep(600);
        assertThat(priceJobs()).hasSize(2);
        pollTills(biuro, 5, false);
        mvc.perform(post(base() + "/" + next + "/retry").cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}")).with(csrf()))
                .andExpect(status().isForbidden());
        String again = JsonPath.read(mvc.perform(post(base() + "/" + next + "/retry").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(biuro, "/macro-jobs/" + again + "/start", "").andExpect(status().isOk());
        agentPost(biuro, "/macro-jobs/" + again + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        // Kolejny przegląd folderu nie zleca drugi raz tego samego pliku.
        agentPost(biuro, "/events", "{\"events\":[{\"kind\":\"PRESENT\",\"folderKey\":\"CTRLPRIX\",\"fileName\":\"%s\"}]}"
                .formatted(second)).andExpect(status().isOk());
        Thread.sleep(600);
        assertThat(priceJobs()).hasSize(3);
    }

    @Test
    void priceChangeLoadedByProgramDuringMacroStillGetsItsMacro() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String biuro = addAgent("Biuro");
        pollTills(biuro, 5, false);
        String first = priceChange();
        agentPost(biuro, "/events", """
                {"events":[{"kind":"CREATED","folderKey":"CTRLPRIX","fileName":"%s"}]}""".formatted(first))
                .andExpect(status().isOk());
        for (int i = 0; i < 50 && priceJobs().isEmpty(); i++) {
            Thread.sleep(100);
        }
        String job = priceJobs().getFirst();
        pollTills(biuro, 5, false).andExpect(jsonPath("$.offer.id").value(job));
        agentPost(biuro, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());

        // W trakcie makra zapisana druga zmiana czeka, a makro (Pobranie danych) wczytuje ją do historii.
        Thread.sleep(1100);
        String second = priceChange();
        agentPost(biuro, "/events", """
                {"events":[{"kind":"CREATED","folderKey":"CTRLPRIX","fileName":"%s"}]}""".formatted(second))
                .andExpect(status().isOk());
        for (int i = 0; i < 50 && waitingForMacro() == 0; i++) {
            Thread.sleep(100);
        }
        agentPost(biuro, "/events", """
                {"events":[{"kind":"RENAMED","folderKey":"CTRLPRIX","fileName":"%s"},
                  {"kind":"RENAMED","folderKey":"CTRLPRIX","fileName":"%s"}]}"""
                .formatted(first.replace(".traite0", ".Traite1"), second.replace(".traite0", ".Traite1")))
                .andExpect(status().isOk());
        priceControl().andExpect(jsonPath("$.pending.length()").value(1))
                .andExpect(jsonPath("$.pending[0].fileName").value(second))
                .andExpect(jsonPath("$.pending[0].macroWaiting").value(true));
        assertThat(waitingForMacro()).isEqualTo(1);

        // Po końcu makra druga zmiana dostaje swoje makro; wgrana jest po kolejnym przetworzeniu.
        agentPost(biuro, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        pollTills(biuro, 5, false);
        for (int i = 0; i < 50 && priceJobs().size() < 2; i++) {
            Thread.sleep(100);
            priceControlMacros.dispatchWaiting();
        }
        assertThat(priceJobs()).hasSize(2);
        agentPost(biuro, "/events", """
                {"events":[{"kind":"RENAMED","folderKey":"CTRLPRIX","fileName":"%s"}]}"""
                .formatted(second.replace(".traite0", ".Traite2"))).andExpect(status().isOk());
        priceControl().andExpect(jsonPath("$.pending.length()").value(0));
    }

    /** Historia Mercalys ma tylko minuty: starsza z dwóch bliskich zmian zapisuje się ponownie i idzie osobnym makrem. */
    @Test
    void priceChangesSavedInTheSameMinuteGetSeparateMacros() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String biuro = addAgent("Biuro");
        String same = priceChange("5904634010327");
        Thread.sleep(1100);
        String older = priceChange("5904634010327", "5901663000657");
        Thread.sleep(1100);
        String newest = priceChange("5904634010327");
        // Wszystkie w jednej minucie, też gdy test trafi na jej przełom.
        String minute = newest.substring(0, 22);
        // Najpierw nazwy tymczasowe: zapis z sekundy 01-03 miałby już nazwę nadawaną innej zmianie.
        String end = newest.substring(24);
        renamed(same, "same");
        renamed(older, "older");
        renamed(newest, "newest");
        same = renamed("same", minute + "01" + end);
        older = renamed("older", minute + "02" + end);
        newest = renamed("newest", minute + "03" + end);
        jdbc.update("update data_entry_price_control_files set macro_requested_at = now() where store_id = ?::uuid",
                storeId);
        pollTills(biuro, 5, false);
        priceControlMacros.dispatchWaiting();

        // Najnowsza idzie od razu sama; pierwsza ma ceny tylko z nowszych zmian, więc jest załatwiona.
        assertThat(priceJobs()).hasSize(1);
        String job = priceJobs().getFirst();
        assertThat(jdbc.queryForObject("select macro_job_id::text from data_entry_price_control_files "
                + "where store_id = ?::uuid and file_name = ?", String.class, storeId, newest)).isEqualTo(job);
        assertThat(loaded(same)).isTrue();
        assertThat(loaded(older)).isFalse();
        assertThat(queuedPrices()).isEmpty();
        pollTills(biuro, 5, false);
        agentPost(biuro, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());

        // Po kilku minutach spokoju starsza zapisuje się z nową godziną, bez ceny, którą ma już nowsza zmiana.
        moveBack(same, 10);
        moveBack(newest, 10);
        older = moveBack(older, 10);
        agentPost(biuro, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        pollTills(biuro, 5, false);
        priceControlMacros.dispatchWaiting();
        for (int i = 0; i < 50 && queuedPrices().isEmpty(); i++) {
            Thread.sleep(100);
        }
        assertThat(queuedPrices()).singleElement().satisfies(content ->
                assertThat(content).startsWith("5901663000657").doesNotContain("5904634010327"));
        assertThat(jdbc.queryForObject("select count(*) from data_entry_price_control_files "
                + "where store_id = ?::uuid and file_name = ?", Integer.class, storeId, older)).isZero();
        assertThat(priceJobs()).hasSize(1);
    }

    /** Udane makro, po którym program sklepu pliku nie przetworzył: jeden ponowny zapis, potem stop. */
    @Test
    void priceChangeNotLoadedAfterMacroIsSavedOnceAgain() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String biuro = addAgent("Biuro");
        priceChange();
        for (int round = 0; round < 2; round++) {
            jdbc.update("update data_entry_price_control_files set macro_requested_at = now() where store_id = ?::uuid",
                    storeId);
            pollTills(biuro, 5, false);
            priceControlMacros.dispatchWaiting();
            assertThat(priceJobs()).hasSize(round + 1);
            String job = priceJobs().get(round);
            pollTills(biuro, 5, false);
            agentPost(biuro, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
            agentPost(biuro, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"\"}")
                    .andExpect(status().isNoContent());
            // Świeże makro: agent mógł jeszcze nie zgłosić nowej końcówki.
            priceControlMacros.checkNotLoaded();
            assertThat(queuedPrices()).hasSize(round);
            jdbc.update("update agent_macro_jobs set finished_at = now() - interval '8 minutes' where id = ?::uuid", job);
            priceControlMacros.checkNotLoaded();
            assertThat(queuedPrices()).hasSize(1);
        }
        assertThat(jdbc.queryForObject("select macro_failed_at is not null and macro_resaves = 1 "
                + "from data_entry_price_control_files where store_id = ?::uuid", Boolean.class, storeId)).isTrue();
    }

    private boolean loaded(String fileName) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select loaded_at is not null "
                + "from data_entry_price_control_files where store_id = ?::uuid and file_name = ?", Boolean.class,
                storeId, fileName));
    }

    private List<String> queuedPrices() {
        return jdbc.queryForList("select convert_from(content, 'UTF8') from store_file_queue "
                + "where store_id = ?::uuid and file_name like 'CTRLPRIX%'", String.class, storeId);
    }

    private String renamed(String fileName, String newName) {
        assertThat(jdbc.update("update data_entry_price_control_files set file_name = ? "
                + "where store_id = ?::uuid and file_name = ?", newName, storeId, fileName)).isEqualTo(1);
        return newName;
    }

    /** Zmiana cen zapisana {@code minutes} minut wcześniej (czas w nazwie). */
    private String moveBack(String fileName, int minutes) {
        java.time.format.DateTimeFormatter time = java.time.format.DateTimeFormatter.ofPattern("uuuuMMdd_HHmmss");
        return renamed(fileName, "CTRLPRIX_" + java.time.LocalDateTime.parse(fileName.substring(9, 24), time)
                .minusMinutes(minutes).format(time) + fileName.substring(24));
    }

    private String priceChange() throws Exception {
        return priceChange("5904634010327");
    }

    private String priceChange(String... eans) throws Exception {
        String rows = java.util.Arrays.stream(eans).map(ean -> "{\"ean\":\"" + ean + "\",\"salePrice\":4.99}")
                .collect(java.util.stream.Collectors.joining(","));
        String disposition = mvc.perform(post("/api/stores/" + storeId + "/data-entry/export/price-control")
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rows\":[" + rows + "]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
        return disposition.replaceAll(".*filename=\"([^\"]+)\".*", "$1");
    }

    private ResultActions priceControl() throws Exception {
        return mvc.perform(get("/api/stores/" + storeId + "/data-entry/price-control-files").cookie(owner))
                .andExpect(status().isOk());
    }

    private List<String> priceJobs() {
        return jdbc.queryForList("""
                select id::text from agent_macro_jobs where store_id = ?::uuid and kind = 'PRICE_CONTROL'
                order by created_at""", String.class, storeId);
    }

    private int waitingForMacro() {
        return jdbc.queryForObject("""
                select count(*) from data_entry_price_control_files
                where store_id = ?::uuid and macro_requested_at is not null and macro_job_id is null""",
                Integer.class, storeId);
    }

    /** Dostawca spoza wgranej listy, założony w Mercalys makrem: numer z ostatniej rezerwacji po NIP-ie. */
    @Test
    void newSupplierUsesReservedNumber() throws Exception {
        jdbc.update("""
                insert into mercalys_supplier_creations (id, store_id, nip, code, name, created_at)
                values (gen_random_uuid(), ?::uuid, '5252344078', '293', 'NOWY', now())""", storeId);
        mvc.perform(post("/api/stores/" + storeId + "/data-entry/export/product-file").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(productFile("1"))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select supplier_code from product_file_exports where store_id = ?::uuid",
                String.class, storeId)).isEqualTo("293");
    }

    private static String productFile(String invoice) {
        return """
                {"supplierId":null,"sellerNip":"5252344078","sellerName":"GOBARTO","invoiceNumber":"%s",
                 "rows":[{"ean":"5900344046236","name":"PASTELLA LOSOS TWAROZEK 80G","brand":"LISNER","unit":"kg",
                   "netContent":0.08,"purchasePrice":2.25,"vatPercent":5,"salePrice":3.99,"subfamilyCode":"216103",
                   "cn":"645645"}]}""".formatted(invoice);
    }

    /** Plik wydany przez serwer (dostawca po NIP-ie sprzedawcy), zapisany przez agenta. */
    /** Każdą funkcję agenta sklep wyłącza osobno; zmienia ją osoba z edycją wprowadzania danych. */
    @Test
    void storeSwitchesAgentFeatures() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        String features = "/api/stores/" + storeId + "/agents/features";
        mvc.perform(get(features).cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}"))).andExpect(status().isForbidden());
        mvc.perform(get(features).cookie(employee("{\"DATA_ENTRY\":\"EDIT\"}"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(20));

        automatic("PRICE_FILES", false);
        automatic("PRICE_CONTROL_FILES", false);
        automatic("PRODUCT_FILE_CLEANUP", false);
        agentPost(kasa, "/hello", "{\"version\":\"1.12.2\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.watches[?(@.kind == 'TRACEART')]").isEmpty())
                .andExpect(jsonPath("$.watches[?(@.kind == 'CTRLPRIX')]").isEmpty())
                .andExpect(jsonPath("$.cleanProductFiles").value(false));
        automatic("FILE_SAVING", false);
        mvc.perform(get("/api/stores/" + storeId + "/agents/status").cookie(owner))
                .andExpect(jsonPath("$.active").value(true)).andExpect(jsonPath("$.folders").isEmpty());
        automatic("DATA_UPDATE", false);
        agentPost(kasa, "/report-macro", "{\"kinds\":[],\"automatic\":true}").andExpect(status().isConflict());
        agentPost(kasa, "/report-macro", "{\"kinds\":[],\"automatic\":false}").andExpect(status().isOk());
        automatic("CAD_PRIORITY_MACRO", true)
                .andExpect(jsonPath("$[?(@.feature == 'CAD_PRIORITY_MACRO')].enabled").value(true));
        assertThat(jdbc.queryForObject("select automatic from cad_priority_settings where store_id = ?::uuid",
                Boolean.class, storeId)).isTrue();
    }

    private org.springframework.test.web.servlet.ResultActions automatic(String name, boolean value)
            throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/features/" + name).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":" + value + "}"))
                .andExpect(status().isOk());
    }

    /**
     * Makro nowych artykułów bazy stanęło: serwer od razu przywraca Pochodz. 1, a do tego czasu inne makra sklepu
     * czekają. Nieudane przywracanie ponawia osoba albo potwierdza, że sprawdziła dostawców w Mercalys.
     */
    @Test
    void storeMacrosWaitUntilBaseSuppliersAreRestored() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        poll(kasa, "0.68");
        jdbc.update("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '538',
                    'GOBARTO', '5252344078')""", storeId);
        String delivery = uploadDelivery("09516050082");
        String origin = base() + "/supplier-origin";
        mvc.perform(post(origin + "/restore").cookie(owner).with(csrf())).andExpect(status().isConflict());

        // Błąd w trakcie: przywracanie rusza przed zleceniem, które czekało w kolejce.
        saveFile(kasa, "data-entry-product-file", "1");
        String files = awaitProductJob(0);
        agentPost(kasa, "/macro-jobs/" + files + "/start", "").andExpect(status().isOk());
        String waiting = JsonPath.read(base("itm8-collect", delivery).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(get(base() + "/recent").cookie(owner))
                .andExpect(jsonPath("$.supplierOrigin").value(org.hamcrest.Matchers.nullValue()));
        // Wszystkie pliki wczytane, stanęło na powrocie dostawcy.
        agentPost(kasa, "/macro-jobs/" + files + "/finish", "{\"ok\":false,\"message\":\"#DONE|1\\nPochodz.\"}")
                .andExpect(status().isNoContent());
        String restore = originJobs().getFirst();
        mvc.perform(get(base() + "/" + restore).cookie(owner)).andExpect(jsonPath("$.status").value("OFFERED"));
        mvc.perform(get(base() + "/" + waiting).cookie(owner)).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("Pochodz. 2")));
        mvc.perform(get(base() + "/recent").cookie(owner))
                .andExpect(jsonPath("$.supplierOrigin.suppliers[0]").value("538"))
                .andExpect(jsonPath("$.supplierOrigin.restoring").value(true));

        // Przywracanie też stanęło: dalej nic nie rusza, kolejną próbę zleca osoba.
        agentPost(kasa, "/macro-jobs/" + restore + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers
                        .containsString("WEBKEY|Mercalys|lstZ02_Origine_TxtBox|^a1{Tab}")));
        agentPost(kasa, "/macro-jobs/" + restore + "/finish", "{\"ok\":false,\"message\":\"Brak pola\"}")
                .andExpect(status().isNoContent());
        poll(kasa, "0.68");
        assertThat(originJobs()).hasSize(1);
        mvc.perform(get(base() + "/" + waiting).cookie(owner)).andExpect(jsonPath("$.status").value("QUEUED"));
        mvc.perform(post(base() + "/" + files + "/retry").cookie(owner).with(csrf())).andExpect(status().isConflict());
        mvc.perform(post(origin + "/confirm").cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}")).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(drafts()).isZero();
        String again = JsonPath.read(mvc.perform(post(origin + "/restore").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + again + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + again + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + waiting).cookie(owner)).andExpect(jsonPath("$.status").value("OFFERED"));
        mvc.perform(get(base() + "/recent").cookie(owner))
                .andExpect(jsonPath("$.supplierOrigin").value(org.hamcrest.Matchers.nullValue()));
        // Pliki były wczytane, więc nowe artykuły trafiają do bazy.
        for (int i = 0; i < 50 && drafts() == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(drafts()).isEqualTo(1);
        agentPost(kasa, "/macro-jobs/" + waiting + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + waiting + "/finish", "{\"ok\":true,\"message\":\"\"}")
                .andExpect(status().isNoContent());

        // Osoba sprawdziła dostawcę w Mercalys: czekające przywracanie jest zbędne.
        saveFile(kasa, "data-entry-product-file", "2");
        String second = awaitProductJob(1);
        agentPost(kasa, "/macro-jobs/" + second + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + second + "/finish", "{\"ok\":false,\"message\":\"#DONE|0\\nBłąd\"}")
                .andExpect(status().isNoContent());
        mvc.perform(post(origin + "/confirm").cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + originJobs().getLast()).cookie(owner))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get(base() + "/recent").cookie(owner))
                .andExpect(jsonPath("$.supplierOrigin").value(org.hamcrest.Matchers.nullValue()));
    }

    private List<String> originJobs() {
        return jdbc.queryForList("""
                select id::text from agent_macro_jobs where store_id = ?::uuid and kind = 'SUPPLIER_ORIGIN'
                order by created_at""", String.class, storeId);
    }

    private void saveFile(String key, String folderKey, String invoice) throws Exception {
        byte[] content = mvc.perform(post("/api/stores/" + storeId + "/data-entry/export/product-file").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(productFile(invoice)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        saveFile(key, folderKey, "CADBEZP-GOBARTO-" + invoice + ".xls", content);
    }

    private void saveFile(String key, String folderKey, String fileName, byte[] content) throws Exception {
        String id = JsonPath.read(mvc.perform(multipart("/api/stores/" + storeId + "/file-queue").cookie(owner)
                        .with(csrf())
                        .file(new MockMultipartFile("file", fileName, null, content))
                        .param("folderKey", folderKey).param("folderLabel", "Plik").param("fileName", fileName))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        MvcResult wait = mvc.perform(get("/api/store-agent/file-queue/wait?timeout=5")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)).andReturn();
        if (wait.getRequest().isAsyncStarted()) {
            wait.getAsyncResult(5_000);
        }
        agentPost(key, "/file-queue/" + id + "/saved", "").andExpect(status().isNoContent());
    }

    private void expected(String fileName, boolean value) throws Exception {
        mvc.perform(get(base() + "/product-file").param("fileName", fileName).cookie(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expected").value(value));
    }

    /** Oczekujące szkice artykułów sklepu. */
    private int drafts() {
        return jdbc.queryForObject("""
                select count(*) from product_drafts where store_id = ?::uuid and removed_at is null
                  and matched_product_id is null""", Integer.class, storeId);
    }

    private List<String> productJobs() {
        return jdbc.queryForList("""
                select id::text from agent_macro_jobs where store_id = ?::uuid and kind = 'PRODUCT_FILES'
                order by created_at""", String.class, storeId);
    }

    private String awaitProductJob(int index) throws Exception {
        for (int i = 0; i < 50 && productJobs().size() <= index; i++) {
            Thread.sleep(100);
        }
        return productJobs().get(index);
    }

    private byte[] note() {
        return xlsWriter.write("Arkusz1", List.of("SCAPR POLSKA SP.Z.O.O."), List.of(
                List.of("Dostawca 538"), List.of("Numer dostawy: 11233"), List.of("Data : 24/11/2026 13:21:00"),
                Arrays.<Object>asList("Kod ITM8", "EAN Prio", "Referencja dostawcy", "Nazwa artykulu", "VAT",
                        "Ilosc dost.", "Jednostk. cena zakupu", "Jednostkowa C.S.", "Wartosc zakupu netto", "Marza %"),
                Arrays.<Object>asList("0000061652855", "5900497047708", "61652855", "7 UP 0.5L PET",
                        new BigDecimal("23"), new BigDecimal("12"), new BigDecimal("3.19"), new BigDecimal("4.99"),
                        new BigDecimal("38.28"), new BigDecimal("20")),
                List.of("Ilosc linii: 000001")));
    }

    private ResultActions base(String macro, String deliveryId) throws Exception {
        return mvc.perform(post(base() + "/" + macro).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"deliveryId\":\"" + deliveryId + "\"}"));
    }

    private void poll(String key, String playerVersion) throws Exception {
        agentPost(key, "/macro-jobs/poll", ("{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"%s\"}").formatted(playerVersion)).andExpect(status().isOk());
    }

    /** Oczekujące etykiety: tylko po włączeniu w sklepie, z nowym odtwarzaczem, co godzinę, nie podjęte po 15 min. */
    @Test
    void pendingLabelsMacroRunsHourlyWhenSwitchedOn() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String biuro = addAgent("Biuro");
        mvc.perform(get("/api/stores/" + storeId + "/agents/features").cookie(owner))
                .andExpect(jsonPath("$[?(@.feature == 'PENDING_LABELS_MACRO')].enabled").value(false));
        UUID store = UUID.fromString(storeId);
        Instant now = Instant.now();
        poll(biuro, "1.00");
        pendingLabels.dispatchHourly();
        pendingLabels.dispatch(store, now);
        assertThat(labelJobs()).isEmpty();

        automatic("PENDING_LABELS_MACRO", true)
                .andExpect(jsonPath("$[?(@.feature == 'PENDING_LABELS_MACRO')].enabled").value(true))
                .andExpect(jsonPath("$[?(@.feature == 'PRICE_CONTROL_MACRO')].enabled").value(true));
        // Odtwarzacz bez WEBTILLS i ponawiania przy blokadzie (przed 1.01) nie dostaje makra.
        pendingLabels.dispatch(store, now);
        assertThat(labelJobs()).isEmpty();

        poll(biuro, "1.01");
        pendingLabels.dispatch(store, now);
        String job = labelJobs().getFirst();
        mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("OFFERED"));
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job))
                .contains("WEBLABELS|Mercalys|Les Mousquetaires|40|PRINT|10,46,99:25|900000\r\n"
                        + "WEBTILLS|Mercalys|SEND|900000\r\n");
        pendingLabels.dispatch(store, now);
        assertThat(labelJobs()).hasSize(1);

        // „Anuluj” na komputerze: kolejna próba po 15 minutach, nie po godzinie.
        agentPost(biuro, "/macro-jobs/" + job + "/decline", "{}").andExpect(status().isNoContent());
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(10)));
        assertThat(labelJobs()).hasSize(1);
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(16)));
        assertThat(labelJobs()).hasSize(2);

        // Makro skończone: następne o minucie sklepu, najwcześniej pół godziny po poprzednim.
        String second = labelJobs().getLast();
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?::uuid", second);
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(25)));
        assertThat(labelJobs()).hasSize(2);
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(91)));
        assertThat(labelJobs()).hasSize(3);
        mvc.perform(get(base() + "/pending-labels").cookie(owner))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.nextAt").exists());

        String third = labelJobs().getLast();
        // Komputer dostaje prawdziwe numery z nomenklatury sklepu, w bazie zostaje samo makro.
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 4, 4, 0, 0) returning id::text""", String.class, storeId);
        for (String code : List.of("01", "0139", "013901", "013902")) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                    values (?::uuid, ?, ?, (select id from nomenclatures where store_id = ?::uuid and code = ?), ?,
                        ?::uuid)""", storeId, code,
                    code.length() == 2 ? "REGION" : code.length() == 4 ? "FAMILY" : "SUBFAMILY", storeId,
                    code.substring(0, code.length() - 2), "Pozycja " + code, nomenclatureImport);
        }
        String sent = JsonPath.read(agentPost(biuro, "/macro-jobs/" + third + "/start", "")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(sent).endsWith("\r\n#NOMENKLATURA|013901-02\r\n");

        // „Wywołaj teraz”: od razu, drugi raz w trakcie 409, a harmonogram automatu dalej od jego ostatniego makra.
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?::uuid", third);
        poll(biuro, "1.01");
        String manual = JsonPath.read(mvc.perform(post(base() + "/pending-labels").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PENDING_LABELS"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(base() + "/pending-labels").cookie(owner).with(csrf())).andExpect(status().isConflict());
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now(), "
                + "created_at = now() + interval '30 minutes' where id = ?::uuid", manual);
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(91)));
        assertThat(labelJobs()).hasSize(5);
    }

    /** Dwa błędy automatu wstrzymują go do jutra, a udane „Wywołaj teraz” zeruje ten licznik. */
    @Test
    void successfulManualPendingLabelsResetsFailureCount() throws Exception {
        Instant now = Instant.now();
        Instant later = now.plus(Duration.ofMinutes(91));
        org.junit.jupiter.api.Assumptions.assumeTrue(now.atZone(com.intermanage.backend.common.component.StoreTime.ZONE)
                .toLocalDate().equals(later.atZone(com.intermanage.backend.common.component.StoreTime.ZONE)
                        .toLocalDate()), "test przez północ");
        mvc.perform(put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String biuro = addAgent("Biuro");
        automatic("PENDING_LABELS_MACRO", true);
        UUID store = UUID.fromString(storeId);
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, now);
        jdbc.update("update agent_macro_jobs set status = 'FAILED', finished_at = now() where id = ?::uuid",
                labelJobs().getLast());
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, later);
        assertThat(labelJobs()).hasSize(2);
        jdbc.update("update agent_macro_jobs set status = 'FAILED', finished_at = now() where id = ?::uuid",
                labelJobs().getLast());

        // Dwa błędy dziś: automat czeka do jutra.
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, later.plus(Duration.ofMinutes(1)));
        assertThat(labelJobs()).hasSize(2);
        mvc.perform(get(base() + "/pending-labels").cookie(owner)).andExpect(jsonPath("$.pausedToday").value(true));

        // Nieudane „Wywołaj teraz” licznika nie zeruje.
        String failedManual = JsonPath.read(mvc.perform(post(base() + "/pending-labels").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.update("update agent_macro_jobs set status = 'FAILED', finished_at = now() where id = ?::uuid",
                failedManual);
        mvc.perform(get(base() + "/pending-labels").cookie(owner)).andExpect(jsonPath("$.pausedToday").value(true));

        // Udane „Wywołaj teraz”: automat znów działa (następny godzinę po swoim ostatnim makrze).
        poll(biuro, "1.01");
        String manual = JsonPath.read(mvc.perform(post(base() + "/pending-labels").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now() where id = ?::uuid", manual);
        mvc.perform(get(base() + "/pending-labels").cookie(owner)).andExpect(jsonPath("$.pausedToday").value(false));
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, later.plus(Duration.ofMinutes(1)));
        assertThat(labelJobs()).hasSize(5);
    }

    /**
     * Po zmianie cen (makro promocji ze Schowka, makro promocji, zmiana cen) etykiety i kasy ruszają po 10 min spokoju,
     * najpóźniej 30 min od pierwszej zmiany, także poza godzinami automatu.
     */
    @Test
    void pendingLabelsRunSoonAfterPriceChanges() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String biuro = addAgent("Biuro");
        UUID store = UUID.fromString(storeId);
        // Baza trzyma mikrosekundy i zaokrągla (także w górę), a test sprawdza granice co do chwili.
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        // Funkcja wyłączona: zmiana cen nic nie zleca.
        mvc.perform(post(base() + "/pending-labels/price-change").cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from agent_price_changes where store_id = ?::uuid",
                Integer.class, storeId)).isZero();

        automatic("PENDING_LABELS_MACRO", true);
        poll(biuro, "1.01");
        pendingLabels.dispatch(store, now);
        finishLabels(biuro, now);

        // Makro promocji skopiowane do Schowka: wysyłka 10 min po skopiowaniu, poza godzinami też.
        mvc.perform(post(base() + "/pending-labels/price-change").cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        Instant next = Instant.parse(JsonPath.read(mvc.perform(get(base() + "/pending-labels").cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$.nextAt"));
        assertThat(next).isBetween(now.plus(Duration.ofMinutes(9)), now.plus(Duration.ofMinutes(11)));
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(5)), false);
        assertThat(labelJobs()).hasSize(1);
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(11)), false);
        assertThat(labelJobs()).hasSize(2);
        finishLabels(biuro, now.plus(Duration.ofMinutes(11)));

        // Zmiany co 8 min odsuwają wysyłkę, ale najpóźniej 30 min od pierwszej.
        for (int minute = 20; minute <= 44; minute += 8) {
            pendingLabels.priceChanged(store, now.plus(Duration.ofMinutes(minute)));
            pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(minute + 1)), false);
        }
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(49)), false);
        assertThat(labelJobs()).hasSize(2);
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(50)), false);
        assertThat(labelJobs()).hasSize(3);
        finishLabels(biuro, now.plus(Duration.ofMinutes(50)));

        // Wysłane: nic więcej nie czeka.
        pendingLabels.dispatch(store, now.plus(Duration.ofMinutes(70)), false);
        assertThat(labelJobs()).hasSize(3);
    }

    /** Ostatnie makro etykiet skończone, jakby ruszyło o {@code at}. */
    private void finishLabels(String agent, Instant at) throws Exception {
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = now(), created_at = ? "
                + "where id = ?::uuid", java.sql.Timestamp.from(at), labelJobs().getLast());
        poll(agent, "1.01");
    }

    private List<String> labelJobs() {
        return jdbc.queryForList("select id::text from agent_macro_jobs where store_id = ?::uuid "
                + "and kind = 'PENDING_LABELS' order by created_at", String.class, storeId);
    }

    /** Zamknięcie faktur na komputerze sklepu: potwierdzenie na stronie, odtwarzacz o nie już nie pyta. */
    @Test
    void invoiceClosingsAreClosedOnComputerAfterConfirmationOnPage() throws Exception {
        String first = invoiceClosing("538", "FV/1/2026");
        String second = invoiceClosing("", "FV/2/2026");
        String kasa = addAgent("Kasa");
        poll(kasa, "0.66");
        String ids = "[\"" + second + "\",\"" + first + "\"]";

        // Bez potwierdzenia na stronie nic nie rusza; za stary odtwarzacz nie dostanie makra.
        invoiceClose(ids, false, false).andExpect(status().isBadRequest());
        String early = JsonPath.read(invoiceClose(ids, false, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cancel(early);

        poll(kasa, "0.67");
        String job = JsonPath.read(invoiceClose(ids, true, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("INVOICE_CLOSE"))
                .andExpect(jsonPath("$.itemCount").value(2))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":false,\"message\":\"Integracja zajęta\"}")
                .andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.resumable").value(true));

        // Po błędzie te same faktury jeszcze raz od początku, ale nieudane makro wznawia się tylko raz.
        String failed = job;
        job = JsonPath.read(resume(failed).andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("INVOICE_CLOSE"))
                .andExpect(jsonPath("$.itemCount").value(2))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        resume(failed).andExpect(status().isConflict());
        mvc.perform(get(base() + "/" + failed).cookie(owner)).andExpect(jsonPath("$.resumable").value(false));

        String macro = JsonPath.read(agentPost(kasa, "/macro-jobs/" + job + "/start", "")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.macro");
        assertThat(macro).startsWith("# Zamknięcie faktur: 2\r\nWEBLIST||FV/2/2026\r\nWEBLIST|538|FV/1/2026\r\n"
                + "WINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .contains("WEBROWS|Mercalys|dgDetail|10|btnB4_CreationCommande_LnkBouton|pgrDetail_ibtSuivant|2|")
                .contains("WEBCLOSE|Mercalys|dgDetail|1|12|btnB3_Cloturer_LnkBouton|")
                .endsWith("PDFPRINTALL|ahk_class AcrobatSDIWindow|20000\r\nWEBCLICK|Mercalys|mnTp_ARTICLE\r\n"
                        + "WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/invoice-closings").cookie(owner))
                .andExpect(jsonPath("$[0].generatedAt").exists())
                .andExpect(jsonPath("$[1].generatedAt").exists());

        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Zamknięte:\\n1 FV/1/2026\"}")
                .andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.message").value("Zamknięte:\n1 FV/1/2026"));

        // Usunięta z listy faktura nie trafi do makra.
        mvc.perform(post("/api/stores/" + storeId + "/data-entry/invoice-closings/delete").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + first + "\"]}"))
                .andExpect(status().isOk());
        invoiceClose(ids, false, true).andExpect(status().isConflict());
    }

    private String invoiceClosing(String supplierCode, String number) {
        UUID export = jdbc.queryForObject("""
                insert into data_entry_xml_exports (store_id, file_name, document_number, document_date, line_count,
                    net_value, content, kind, saved_at)
                values (?::uuid, 'plik.xml', ?, current_date, 1, 10, '\\x00'::bytea, 'SAVED', now()) returning id""",
                UUID.class, storeId, number);
        return jdbc.queryForObject("""
                insert into data_entry_invoice_closings (store_id, export_id, supplier_code, document_number,
                    document_date, net_value) values (?::uuid, ?, ?, ?, current_date, 10) returning id::text""",
                String.class, storeId, export, supplierCode, number);
    }

    private ResultActions invoiceClose(String ids, boolean print, boolean confirmed) throws Exception {
        return mvc.perform(post(base() + "/invoice-close").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":%s,\"print\":%s,\"confirmed\":%s}".formatted(ids, print, confirmed)));
    }

    private ResultActions meaCodes(String codes) throws Exception {
        return mvc.perform(post(base() + "/mea-codes").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":" + codes + "}"));
    }

    /** Czekanie na makro (agent od 1.9.0): odpowiedź w chwili zlecenia, jedno żądanie na komputer, bez powtórki. */
    @Test
    void waitingComputerGetsMacroAtOnce() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        UUID kasaId = jdbc.queryForObject("select id from store_agents where store_id = ?::uuid and name = 'Kasa'",
                UUID.class, storeId);
        MvcResult first = await(kasa, "null");
        assertThat(macroWait.waiting(kasaId)).isTrue();
        // Kolejne żądanie (zmiana stanu) zastępuje poprzednie.
        MvcResult second = await(kasa, "null");
        assertThat(first.getAsyncResult(5_000).toString()).contains("offer=null");

        String job = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(second.getAsyncResult(5_000).toString()).contains(job);
        mvc.perform(asyncDispatch(second)).andExpect(status().isOk())
                .andExpect(jsonPath("$.offer.id").value(job))
                .andExpect(jsonPath("$.offer.countdownSeconds").value(2));

        // Makra, które agent już odlicza, nie dostaje drugi raz; bez tego tak (np. po zerwanym połączeniu).
        MvcResult counting = await(kasa, "\"" + job + "\"");
        assertThatThrownBy(() -> counting.getAsyncResult(300)).isInstanceOf(IllegalStateException.class);
        assertThat(await(kasa, "null").getAsyncResult(5_000).toString()).contains(job);
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());

        // Zły klucz nie czeka.
        mvc.perform(post("/api/store-agent/macro-jobs/wait").header(HttpHeaders.AUTHORIZATION, "Bearer ima_x")
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
    }

    /**
     * „Połącz zdalnie”: agent zgłasza w czekaniu ID AnyDeska i gotowość AutoJob, prośba budzi czekającego agenta
     * od razu, nie wraca po wykonaniu, a zgubiona odpowiedź nie gubi prośby. Komputer bez AutoJob 0.91 = 409.
     */
    @Test
    void remoteHelpWakesWaitingComputerOnce() throws Exception {
        String kasa = addAgent("Kasa");
        String kasaId = jdbc.queryForObject("select id::text from store_agents where store_id = ?::uuid and name = 'Kasa'",
                String.class, storeId);
        String help = "/api/stores/" + storeId + "/agents/" + kasaId + "/remote-help";

        // Agent bez gotowego AutoJob: nie ma kto uruchomić AnyDeska.
        awaitHelp(kasa, false, "null");
        mvc.perform(post(help).cookie(owner).with(csrf())).andExpect(status().isConflict());

        MvcResult waiting = awaitHelp(kasa, true, "null");
        mvc.perform(get("/api/stores/" + storeId + "/agents").cookie(owner))
                .andExpect(jsonPath("$.agents[0].anydeskId").value("123456789"))
                .andExpect(jsonPath("$.agents[0].remoteHelp").value(true));
        mvc.perform(post(help).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.anydeskId").value("123456789"));
        mvc.perform(asyncDispatch(waiting)).andExpect(status().isOk())
                .andExpect(jsonPath("$.offer").doesNotExist())
                .andExpect(jsonPath("$.remoteHelp").isNotEmpty());
        String token = JsonPath.read(waiting.getResponse().getContentAsString(), "$.remoteHelp");

        // Odpowiedź przepadła: następne czekanie bez wykonanej prośby dostaje ją od razu.
        assertThat(awaitHelp(kasa, true, "null").getAsyncResult(5_000).toString()).contains(token);
        // Wykonana nie wraca: agent czeka dalej.
        MvcResult done = awaitHelp(kasa, true, "\"" + token + "\"");
        assertThatThrownBy(() -> done.getAsyncResult(300)).isInstanceOf(IllegalStateException.class);

        // Agent spoza sklepu = 404.
        mvc.perform(post("/api/stores/" + storeId + "/agents/" + UUID.randomUUID() + "/remote-help").cookie(owner)
                .with(csrf())).andExpect(status().isNotFound());
    }

    private MvcResult awaitHelp(String key, boolean ready, String handled) throws Exception {
        return agentPost(key, "/macro-jobs/wait", ("{\"idleSeconds\":5,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"0.91\",\"handled\":null,\"timeout\":25,"
                + "\"anydeskId\":\"123 456 789\",\"anydeskReady\":%s,\"remoteHelpHandled\":%s}")
                .formatted(ready, handled))
                .andExpect(request().asyncStarted()).andReturn();
    }

    /**
     * Aktualizacja danych ze strony to zwykłe makro serwera (bez nowego agenta): to samo co „Zaktualizuj wszystkie
     * pliki”; „brakujące” = raporty, których dziś nie wgrano. W trakcie agent nie zaczyna własnej aktualizacji.
     */
    @Test
    void dataUpdateFromPageIsMacroOnComputer() throws Exception {
        String update = base() + "/data-update";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/stores/" + storeId + "/file-locations").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locations\":{\"import:SALES:path\":\"P:\\\\IMPORT\\\\SPRZEDAZ.xlsx\",\"import:mercalys\":\"3\"}}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        mvc.perform(post(update).cookie(employee("{\"DATA_ENTRY\":\"VIEW\"}")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"ALL\"}"))
                .andExpect(status().isForbidden());

        MvcResult waiting = await(kasa, "null");
        String job = JsonPath.read(mvc.perform(post(update).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"MISSING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("DATA_UPDATE"))
                .andExpect(jsonPath("$.title").value("Aktualizuj brakujące raporty (5, 3 Mercalys)"))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(asyncDispatch(waiting)).andExpect(jsonPath("$.offer.id").value(job));
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("DATA_UPDATE"))
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.containsString("SPRZEDAZ.xlsx")))
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.containsString("#LANES|3")));

        // Sprzedaż (ścieżka z ustawień) i pozostałe codzienne raporty (ścieżki domyślne każdego sklepu).
        // Makro trwa: własna aktualizacja agenta i druga ze strony czekają.
        agentPost(kasa, "/report-macro", "{\"kinds\":[],\"automatic\":false}").andExpect(status().isConflict());
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":true,\"message\":\"Zapisano\"}")
                .andExpect(status().isNoContent());
        // Liczba Mercalys ze sklepu obowiązuje też własną aktualizację agenta (komputer ma u siebie 1).
        agentPost(kasa, "/report-macro", "{\"kinds\":[],\"automatic\":false,\"mercalys\":1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.containsString("#LANES|3")));
        mvc.perform(post(update).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"ALL\"}")).andExpect(status().isConflict());
    }

    /** „Wybrane raporty”: tylko zaznaczone w oknie raporty z makra, pusty wybór = 400. */
    @Test
    void dataUpdateFromPageTakesSelectedReports() throws Exception {
        String update = base() + "/data-update";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/stores/" + storeId + "/file-locations").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locations\":{\"import:SALES:path\":\"P:\\\\IMPORT\\\\SPRZEDAZ.xlsx\"}}"))
                .andExpect(status().isOk());
        String kasa = addAgent("Kasa");
        mvc.perform(post(update).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"SELECTED\",\"kinds\":[]}")).andExpect(status().isBadRequest());

        MvcResult waiting = await(kasa, "null");
        String job = JsonPath.read(mvc.perform(post(update).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"SELECTED\",\"kinds\":[\"SALES\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Aktualizuj wybrane raporty (1)"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(asyncDispatch(waiting)).andExpect(jsonPath("$.offer.id").value(job));
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.containsString("SPRZEDAZ.xlsx")));
    }

    /** Dokończenie nieudanej aktualizacji: jej raporty niewgrane od zlecenia, choćby były już dziś wgrane wcześniej. */
    @Test
    void failedDataUpdateIsFinishedEvenWhenReportWasImportedEarlierToday() throws Exception {
        String update = base() + "/data-update";
        String kasa = addAgent("Kasa");
        importProductCodes("now() - interval '1 second'");
        MvcResult waiting = await(kasa, "null");
        String job = JsonPath.read(mvc.perform(post(update).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SELECTED\",\"kinds\":[\"PRODUCT_CODES\"]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(asyncDispatch(waiting)).andExpect(jsonPath("$.offer.id").value(job));
        agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + job + "/finish", "{\"ok\":false,\"message\":\"Błąd\"}")
                .andExpect(status().isNoContent());

        String finish = "{\"mode\":\"MISSING\",\"jobId\":\"" + job + "\"}";
        String next = JsonPath.read(mvc.perform(post(update).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(finish))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Aktualizuj wybrane raporty (1)"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, next))
                .contains("#PART|3|Multikody\r\n").doesNotContain("Baza danych");

        importProductCodes("now() + interval '1 second'");
        mvc.perform(post(update).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(finish))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Wszystkie raporty z tej aktualizacji są już wgrane"));
        mvc.perform(post(update).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"MISSING\",\"jobId\":\"" + java.util.UUID.randomUUID() + "\"}"))
                .andExpect(status().isNotFound());
    }

    private void importProductCodes(String at) {
        jdbc.update("insert into product_code_imports (store_id, file_name, total_rows, imported_at) "
                + "values (?::uuid, 'multikody.xlsx', 1, " + at + ")", storeId);
    }

    /** Restart serwera (pusty stan komputerów) w trakcie makra: makro zostaje, aż komputer milczy 2 minuty. */
    @Test
    void serverRestartDoesNotFailRunningMacro() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        String job = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");

        Instant started = (Instant) ReflectionTestUtils.getField(states, "startedAt");
        Map<?, ?> known = (Map<?, ?>) ReflectionTestUtils.getField(states, "states");
        try {
            // Restart w trakcie odliczania: komputer dalej może zacząć.
            known.clear();
            ReflectionTestUtils.setField(states, "startedAt", Instant.now());
            mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("OFFERED"));
            agentPost(kasa, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk());

            // Restart w trakcie makra.
            mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("RUNNING"));
            ReflectionTestUtils.setField(states, "startedAt", Instant.now().minus(Duration.ofMinutes(1)));
            mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("RUNNING"));
            ReflectionTestUtils.setField(states, "startedAt", Instant.now().minus(Duration.ofMinutes(3)));
            mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("FAILED"));
        } finally {
            ReflectionTestUtils.setField(states, "startedAt", started);
        }
    }

    private MvcResult await(String key, String handled) throws Exception {
        return agentPost(key, "/macro-jobs/wait", ("{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"0.67\",\"handled\":%s,\"timeout\":25}").formatted(handled))
                .andExpect(request().asyncStarted()).andReturn();
    }

    @Test
    void chosenComputerOnlyAndCancelBeforeStart() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        String biuro = addAgent("Biuro");
        poll(kasa, 5, false, true);
        poll(biuro, 900, false, true);
        String kasaId = jdbc.queryForObject("select id from store_agents where store_id = ?::uuid and name = 'Kasa'",
                String.class, storeId);
        String job = JsonPath.read(mvc.perform(post(base() + "/itm8-collect").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryId\":\"" + deliveryId + "\",\"agentId\":\"" + kasaId + "\"}"))
                .andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        // Wybrany komputer odmawia: innego nie szukamy, zlecenie czeka w kolejce i wróci na kasę za 10 min.
        agentPost(kasa, "/macro-jobs/" + job + "/decline", "{}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + job).cookie(owner)).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("Kasa")));
        poll(kasa, 900, false, true).andExpect(jsonPath("$.offer").doesNotExist());

        String second = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(base() + "/" + second + "/cancel").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        poll(biuro, 900, false, true).andExpect(jsonPath("$.offer").doesNotExist());
        agentPost(biuro, "/macro-jobs/" + second + "/start", "").andExpect(status().isConflict());

        // Bez prawa zmian we wprowadzaniu danych makra nie da się zlecić.
        Cookie viewer = employee("{\"DATA_ENTRY\":\"VIEW\"}");
        mvc.perform(get(base() + "/computers").cookie(viewer)).andExpect(status().isOk());
        mvc.perform(post(base() + "/itm8-collect").cookie(viewer).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"deliveryId\":\"" + deliveryId + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void preferredFirstThenComputerChosenForKindAndMoveBeforeStart() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        String biuro = addAgent("Biuro");
        String kasaId = agentId("Kasa");
        String biuroId = agentId("Biuro");
        // Kasa wolna od 15 min, biuro używane przed chwilą, ale preferowane: makro idzie na biuro.
        poll(kasa, 900, false, true);
        poll(biuro, 5, false, true);
        mvc.perform(put("/api/stores/" + storeId + "/agents/" + biuroId + "/preferred").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"preferred\":true}")).andExpect(status().isOk());
        String first = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cancel(first);

        // Komputer wybrany w ustawieniach dla rodzaju makra ma pierwszeństwo przed preferowanym.
        mvc.perform(put("/api/stores/" + storeId + "/agents/macro-computers/ITM8_COLLECT").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"agentId\":\"" + kasaId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.kind == 'ITM8_COLLECT')].agentId").value(kasaId))
                .andExpect(jsonPath("$[?(@.kind == 'MEA_CODES')].agentId").value(org.hamcrest.Matchers.contains(
                        org.hamcrest.Matchers.nullValue())));
        String second = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        cancel(second);

        // Komputer wybrany przy zleceniu wygrywa z ustawieniem, a przed startem makro da się przenieść.
        String third = JsonPath.read(mvc.perform(post(base() + "/itm8-collect").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryId\":\"" + deliveryId + "\",\"agentId\":\"" + biuroId + "\"}"))
                .andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(base() + "/" + third + "/move").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"agentId\":\"" + kasaId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"));
        agentPost(biuro, "/macro-jobs/" + third + "/start", "").andExpect(status().isConflict());
        poll(kasa, 900, false, true).andExpect(jsonPath("$.offer.id").value(third));
    }

    /** Wyłączony komputer oddaje czekające makra innym, nie dostaje nowych i wraca do swoich po włączeniu. */
    @Test
    void pausedComputerHandsOverMacrosAndGetsThemBackWhenSwitchedOn() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        String biuro = addAgent("Biuro");
        String kasaId = agentId("Kasa");
        String biuroId = agentId("Biuro");
        poll(kasa, 900, false, true);
        poll(biuro, 5, false, true);
        mvc.perform(put("/api/stores/" + storeId + "/agents/macro-computers/ITM8_COLLECT").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"agentId\":\"" + biuroId + "\"}"))
                .andExpect(status().isOk());
        String first = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.computer").value("Biuro"))
                .andReturn().getResponse().getContentAsString(), "$.id");

        // Odliczane makro przechodzi na drugi komputer, choć było wybrane dla wyłączonego.
        setPaused(biuroId, true);
        agentPost(biuro, "/macro-jobs/" + first + "/start", "").andExpect(status().isConflict());
        poll(kasa, 900, false, true).andExpect(jsonPath("$.offer.id").value(first));
        mvc.perform(get(base() + "/computers").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("Kasa"));
        mvc.perform(post(base() + "/itm8-collect").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryId\":\"" + deliveryId + "\",\"agentId\":\"" + biuroId + "\"}"))
                .andExpect(status().isConflict());
        cancel(first);

        // Wszystkie komputery wyłączone: makro czeka, a włączony z powrotem dostaje je od razu.
        setPaused(kasaId, true);
        String second = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        setPaused(biuroId, false);
        mvc.perform(get(base() + "/" + second).cookie(owner))
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Biuro"));
    }

    /** Makra na powolnym komputerze mają dłuższe limity: w odtwarzaczu ({@code #SLOW}) i na serwerze. */
    @Test
    void slowComputerGetsLongerLimits() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        setSlow(agentId("Kasa"), true);
        String slow = JsonPath.read(collect(deliveryId).andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + slow + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.endsWith("\n#SLOW|3\r\n")))
                .andExpect(jsonPath("$.timeoutMinutes").value(240));
        agentPost(kasa, "/macro-jobs/" + slow + "/finish", "{\"ok\":true}").andExpect(status().is2xxSuccessful());

        setSlow(agentId("Kasa"), false);
        poll(kasa, 900, false, true);
        String usual = JsonPath.read(collect(deliveryId).andReturn().getResponse().getContentAsString(), "$.id");
        agentPost(kasa, "/macro-jobs/" + usual + "/start", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.macro").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("#SLOW"))))
                .andExpect(jsonPath("$.timeoutMinutes").value(120));
    }

    /** Powolny komputer dostaje makro mimo zgłoszonej blokady ekranu, ale dopiero z ARetilo, które jej nie sprawdza. */
    @Test
    void slowComputerRunsMacrosWithLockedScreen() throws Exception {
        String deliveryId = uploadDelivery();
        String zdalny = addAgent("Zdalny");
        String id = agentId("Zdalny");
        setSlow(id, true);
        jdbc.update("update store_agents set last_version = '1.22.0' where id = ?::uuid", id);
        poll(zdalny, 900, true, true);
        String job = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn().getResponse().getContentAsString(), "$.id");

        jdbc.update("update store_agents set last_version = '1.23.0' where id = ?::uuid", id);
        poll(zdalny, 900, true, true).andExpect(jsonPath("$.offer.id").value(job))
                .andExpect(jsonPath("$.offer.ignoreLock").value(true));
        cancel(job);

        // Zwykły komputer z zablokowanym ekranem dalej makra nie dostaje.
        setSlow(id, false);
        poll(zdalny, 900, true, true);
        collect(deliveryId).andExpect(jsonPath("$.status").value("QUEUED"));
    }

    private void setSlow(String agentId, boolean slow) throws Exception {
        mvc.perform(put("/api/stores/" + storeId + "/agents/" + agentId + "/slow").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"slow\":" + slow + "}"))
                .andExpect(status().isOk());
    }

    private void setPaused(String agentId, boolean paused) throws Exception {
        mvc.perform(put("/api/stores/" + storeId + "/agents/" + agentId + "/paused").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"paused\":" + paused + "}"))
                .andExpect(status().isOk());
    }

    private String agentId(String name) {
        return jdbc.queryForObject("select id from store_agents where store_id = ?::uuid and name = ?", String.class,
                storeId, name);
    }

    /** Kilka zadań jednej osoby czeka w kolejce na jeden komputer, choć drugi jest wolny. */
    @Test
    void tasksOfOnePersonStayOnOneComputer() throws Exception {
        String kasa = addAgent("Kasa");
        String biuro = addAgent("Biuro");
        poll(kasa, 900, false, true);
        poll(biuro, 300, false, true);
        String first = JsonPath.read(transfer(owner, "").andExpect(jsonPath("$.computer").value("Kasa"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String second = JsonPath.read(transfer(owner, "").andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(org.hamcrest.Matchers.containsString("tym samym komputerze")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        // Komputer wybrany przy zleceniu i zadanie innej osoby nie czekają.
        String chosen = JsonPath.read(transfer(owner, ",\"agentId\":\"" + agentId("Biuro") + "\"")
                .andExpect(jsonPath("$.computer").value("Biuro")).andReturn().getResponse().getContentAsString(),
                "$.id");
        cancel(chosen);
        String other = JsonPath.read(transfer(employee("{\"DATA_ENTRY\":\"EDIT\"}"), "")
                .andExpect(jsonPath("$.computer").value("Biuro")).andReturn().getResponse().getContentAsString(),
                "$.id");
        cancel(other);
        poll(biuro, 300, false, true).andExpect(jsonPath("$.offer").doesNotExist());

        // Preferowane jest już Biuro, ale kolejka osoby zostaje na Kasie.
        mvc.perform(put("/api/stores/" + storeId + "/agents/" + agentId("Biuro") + "/preferred").cookie(owner)
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"preferred\":true}"))
                .andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + first + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + first + "/finish", "{\"ok\":true}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + second).cookie(owner)).andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.computer").value("Kasa"));

        // Komputer odmówił: zadanie nie utyka, bierze je drugi.
        agentPost(kasa, "/macro-jobs/" + second + "/decline", "{}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + second).cookie(owner)).andExpect(jsonPath("$.computer").value("Biuro"));
    }

    /** Przeniesienie za każdym razem innych artykułów (ten sam artykuł czeka z innego powodu). */
    private org.springframework.test.web.servlet.ResultActions transfer(Cookie user, String agent) throws Exception {
        int pair = transfers++;
        return mvc.perform(post(base() + "/stock-transfer").cookie(user).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"ean\":\"" + ean(2 * pair) + "\",\"quantity\":-1},{\"ean\":\""
                        + ean(2 * pair + 1) + "\",\"quantity\":1}]" + agent + "}"))
                .andExpect(status().isOk());
    }

    private int transfers;

    private static String ean(int number) {
        String digits = "59012340%04d".formatted(number);
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (digits.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return digits + (10 - sum % 10) % 10;
    }

    @Test
    void macrosWaitInQueueAndStartOneAfterAnother() throws Exception {
        String deliveryId = uploadDelivery();
        String kasa = addAgent("Kasa");
        poll(kasa, 900, false, true);
        String first = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.status").value("OFFERED"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String second = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.queuePosition").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String third = JsonPath.read(collect(deliveryId).andExpect(jsonPath("$.queuePosition").value(2))
                .andReturn().getResponse().getContentAsString(), "$.id");
        // Kolejka nie wygasa i jest w bazie: widać ją po odświeżeniu strony bez względu na wiek zlecenia.
        jdbc.update("update agent_macro_jobs set created_at = created_at - interval '3 days' where id in (?::uuid,"
                + " ?::uuid)", second, third);
        mvc.perform(get(base() + "/recent").cookie(owner))
                .andExpect(jsonPath("$.jobs[?(@.id == '" + third + "')].queuePosition").value(2));

        // Koniec pierwszego: drugie od razu dostaje komputer.
        agentPost(kasa, "/macro-jobs/" + first + "/start", "").andExpect(status().isOk());
        agentPost(kasa, "/macro-jobs/" + first + "/finish", "{\"ok\":true}").andExpect(status().isNoContent());
        poll(kasa, 900, false, true).andExpect(jsonPath("$.offer.id").value(second));
        mvc.perform(get(base() + "/" + third).cookie(owner)).andExpect(jsonPath("$.queuePosition").value(1));

        // „Anuluj” na jedynym komputerze: drugie czeka 10 min, a trzecie nie stoi za nim.
        agentPost(kasa, "/macro-jobs/" + second + "/decline", "{}").andExpect(status().isNoContent());
        mvc.perform(get(base() + "/" + second).cookie(owner)).andExpect(jsonPath("$.status").value("QUEUED"));
        poll(kasa, 900, false, true).andExpect(jsonPath("$.offer.id").value(third));

        // Anulowane przez zlecającego wraca „Przywróć” na swoje miejsce.
        cancel(third).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post(base() + "/" + third + "/restore").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"));
        mvc.perform(get(base() + "/" + second).cookie(owner)).andExpect(jsonPath("$.queuePosition").value(1));

        // Wynik makra nie doszedł (np. restart serwera dłuższy niż ponawianie w agencie): komputer zgłasza się jako
        // wolny, więc makro kończy się z opisem i kolejka nie stoi.
        agentPost(kasa, "/macro-jobs/" + third + "/start", "").andExpect(status().isOk());
        poll(kasa, 900, false, true);
        mvc.perform(get(base() + "/" + third).cookie(owner)).andExpect(jsonPath("$.status").value("RUNNING"));
        jdbc.update("update agent_macro_jobs set started_at = started_at - interval '1 minute' where id = ?::uuid",
                third);
        poll(kasa, 900, false, true);
        mvc.perform(get(base() + "/" + third).cookie(owner)).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("wynik nie doszedł")));
    }

    /**
     * Kartoteka bez faktury: plik nowego artykułu, jego makro i od razu makro kaucji albo PLU. Nieudany etap wraca po
     * „Ponów”, a towar na wagę dostaje wolny kod 24.
     */
    @Test
    void newArticleGoesThroughFileAndCardMacros() throws Exception {
        String supplierId = newArticleStore();
        String kasa = addAgent("Kasa");
        poll(kasa, "1.14");

        String cola = newArticle(articleJson(supplierId, "5900398100038", "NAPOJ MANGO 0,5L", false, "70"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ean").value("5900398100038"))
                .andExpect(jsonPath("$.status").value("LOADING"))
                .andReturn().getResponse().getContentAsString();
        String colaId = JsonPath.read(cola, "$.id");
        // Ten sam kod drugi raz, kod wagi bez zaznaczenia, zła kaucja, dostawca bez numeru i sam podgląd.
        newArticle(articleJson(supplierId, "5900398100038", "NAPOJ MANGO", false, null)).andExpect(status().isConflict());
        newArticle(articleJson(supplierId, "2400100000000", "SER", false, null)).andExpect(status().isBadRequest());
        newArticle(articleJson(supplierId, "5900398100045", "NAPOJ", false, "71")).andExpect(status().isBadRequest());
        newArticle(articleJson(UUID.randomUUID().toString(), "5900398100045", "NAPOJ", false, null))
                .andExpect(status().isBadRequest());
        Cookie viewer = employee("{\"DATA_ENTRY\":\"VIEW\"}");
        mvc.perform(post(newArticles("")).cookie(viewer).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(articleJson(supplierId, "5900398100045", "NAPOJ", false, null)))
                .andExpect(status().isForbidden());
        mvc.perform(get(newArticles("")).cookie(viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // Plik wczytany: od razu makro kaucji z kodem towaru.
        savedByAgent(kasa, colaId);
        String fileJob = awaitProductJob(0);
        String macro = run(kasa, fileJob, true);
        assertThat(macro).contains("a152{Enter}");
        for (int i = 0; i < 50 && drafts() == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(drafts()).isEqualTo(1);
        String depositJob = awaitCardJob(colaId, null);
        mvc.perform(get(base() + "/" + depositJob).cookie(owner)).andExpect(jsonPath("$.kind").value("DEPOSIT"));
        assertThat(run(kasa, depositJob, false)).contains("5900398100038");
        awaitStatus(colaId, "FAILED");
        mvc.perform(delete(newArticles("/" + colaId)).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(newArticles("")).cookie(owner)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(newArticles("/" + colaId + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.articleLoaded").value(true));
        poll(kasa, "1.14");
        mvc.perform(post(newArticles("/" + colaId + "/retry")).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CARD"));
        run(kasa, awaitCardJob(colaId, depositJob), true);
        // Po kaucji etykiety i ceny na kasy; nieudane można ponowić.
        awaitStatus(colaId, "PRICES");
        String pricesJob = awaitPricesJob(colaId, null);
        assertThat(run(kasa, pricesJob, false)).contains("WEBLABELS|").contains("WEBTILLS|");
        awaitStatus(colaId, "FAILED");
        poll(kasa, "1.14");
        mvc.perform(post(newArticles("/" + colaId + "/retry")).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PRICES"))
                .andExpect(jsonPath("$.cardReady").value(true));
        run(kasa, awaitPricesJob(colaId, pricesJob), true);
        awaitStatus(colaId, "DONE");
        mvc.perform(delete(newArticles("/" + colaId)).cookie(owner).with(csrf())).andExpect(status().isConflict());

        // Na wagę: wolny kod 24, po nieudanym pliku „Ponów”, potem makro PLU.
        poll(kasa, "1.14");
        String cheese = newArticle(articleJson(supplierId, null, "SER GOUDA", true, null))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String cheeseId = JsonPath.read(cheese, "$.id");
        assertThat(JsonPath.<String>read(cheese, "$.ean")).startsWith("24").hasSize(13);
        String second = JsonPath.read(newArticle(articleJson(supplierId, null, "SER EDAM", true, null))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.ean");
        assertThat(second).isNotEqualTo(JsonPath.read(cheese, "$.ean"));
        savedByAgent(kasa, cheeseId);
        run(kasa, awaitProductJob(1), false);
        awaitStatus(cheeseId, "FAILED");
        poll(kasa, "1.14");
        mvc.perform(post(newArticles("/" + cheeseId + "/retry")).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LOADING"));
        run(kasa, awaitProductJob(2), true);
        String pluJob = awaitCardJob(cheeseId, null);
        mvc.perform(get(base() + "/" + pluJob).cookie(owner)).andExpect(jsonPath("$.kind").value("PLU_CODES"));
        run(kasa, pluJob, true);
        run(kasa, awaitPricesJob(cheeseId, null), true);
        awaitStatus(cheeseId, "DONE");
    }

    /** Kartoteka na dostawcę bazy: na czas wczytywania pliku dostawca ma Pochodz. 2, a na końcu znowu 1. */
    @Test
    void newArticleOnBaseSupplierChangesItsOrigin() throws Exception {
        String supplierId = newArticleStore();
        String kasa = addAgent("Kasa");
        int job = 0;
        for (String code : List.of("00538", "88110")) {
            jdbc.update("update suppliers set code = ? where id = ?::uuid", code, supplierId);
            poll(kasa, "1.14");
            String id = JsonPath.read(newArticle(articleJson(supplierId, job == 0 ? "5900398100038" : "5900398100045",
                    "BATON", false, null)).andExpect(status().isCreated()).andReturn().getResponse()
                    .getContentAsString(), "$.id");
            savedByAgent(kasa, id);
            String macro = jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class,
                    awaitProductJob(job++));
            assertThat(macro).containsSubsequence("lstZ01_Code_TxtBox|^a" + code.replaceFirst("^0+", "") + "{Tab}",
                    "lstZ02_Origine_TxtBox|^a2{Tab}", "FILEOPEN|", "lstZ02_Origine_TxtBox|^a1{Tab}");
            run(kasa, productJobs().getLast(), true);
            run(kasa, awaitPricesJob(id, null), true);
            awaitStatus(id, "DONE");
        }
    }

    /** Nowy wyrób z kalkulatora cen: artykuł na sztuki z kodem PLU, a po raporcie kartoteki łączy się z kalkulacją. */
    @Test
    void newArticleFromCalculationIsLinkedAfterCatalogImport() throws Exception {
        String supplierId = newArticleStore();
        jdbc.update("update nomenclatures set code = '36' || substr(code, 3) where store_id = ?::uuid", storeId);
        String kasa = addAgent("Kasa");
        poll(kasa, "1.14");
        String calculation = jdbc.queryForObject("""
                insert into price_calculations (id, store_id, name, mode, vat_rate, piece_count, created_at, updated_at)
                values (gen_random_uuid(), ?::uuid, 'Pasztecik', 'PER_KG', 5, 4, now(), now()) returning id::text""",
                String.class, storeId);
        String body = articleJson(supplierId, null, "PASZTECIK", true, null)
                .replaceFirst("\\{", "{\"calculationId\":\"" + calculation + "\",");
        newArticle(body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.subfamilyCode").exists());
        body = body.replace("660101", "360101");
        String created = newArticle(body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.byPiece").value(true)).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");
        String ean = JsonPath.read(created, "$.ean");
        newArticle(body).andExpect(status().isConflict());
        mvc.perform(get(newArticles("")).param("calculationId", calculation).cookie(owner))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(id));

        savedByAgent(kasa, id);
        run(kasa, awaitProductJob(0), true);
        assertThat(run(kasa, awaitCardJob(id, null), true)).contains("lstZ16_TypePLU_TxtBox|^a1{Tab}")
                .doesNotContain("lstZ28_Unite_TxtBox");
        run(kasa, awaitPricesJob(id, null), true);
        awaitStatus(id, "DONE");

        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, '0000099000111', ?, 'PASZTECIK', '36 01 01', 'szt.', 1, true, ?::uuid, ?::uuid)""",
                storeId, ean, imported, imported);
        events.publishEvent(new ProductImportService.CatalogImported(UUID.fromString(storeId)));
        assertThat(jdbc.queryForObject("""
                select p.ean from price_calculations c join products p on p.id = c.product_id
                where c.id = ?::uuid""", String.class, calculation)).isEqualTo(ean);
        mvc.perform(get(newArticles("")).param("calculationId", calculation).cookie(owner))
                .andExpect(jsonPath("$.length()").value(0));
    }

    /** Kilka kartotek z jednego makra plików: jedno makro PLU, jedno kaucji i ceny raz, po ostatniej karcie. */
    @Test
    void newArticlesLoadedTogetherShareMacrosAndPricesGoLast() throws Exception {
        String supplierId = newArticleStore();
        String kasa = addAgent("Kasa");
        poll(kasa, "1.14");
        List<String> ids = new ArrayList<>();
        for (String article : List.of(articleJson(supplierId, "5900398100038", "BATON", false, null),
                articleJson(supplierId, "5900398100045", "NAPOJ", false, "70"),
                articleJson(supplierId, null, "SER GOUDA", true, null),
                articleJson(supplierId, null, "SER EDAM", true, null))) {
            ids.add(JsonPath.read(newArticle(article).andExpect(status().isCreated()).andReturn().getResponse()
                    .getContentAsString(), "$.id"));
        }
        // Jedno pobranie oddaje agentowi wszystkie pliki naraz.
        savedByAgent(kasa, ids.getFirst());
        for (String id : ids.subList(1, ids.size())) {
            agentPost(kasa, "/file-queue/" + jdbc.queryForObject("select file_item_id::text from new_articles "
                    + "where id = ?::uuid", String.class, id) + "/saved", "").andExpect(status().isNoContent());
        }
        run(kasa, awaitProductJob(0), true);
        String deposit = awaitCardJob(ids.get(1), null);
        String plu = awaitCardJob(ids.get(2), null);
        assertThat(awaitCardJob(ids.get(3), null)).isEqualTo(plu);
        run(kasa, deposit, true);
        awaitStatus(ids.get(1), "PRICES");
        assertThat(jdbc.queryForObject("select count(prices_job_id) from new_articles where store_id = ?::uuid",
                Integer.class, storeId)).isZero();
        run(kasa, plu, true);
        String prices = awaitPricesJob(ids.get(3), null);
        assertThat(jdbc.queryForList("select distinct prices_job_id::text from new_articles where store_id = ?::uuid",
                String.class, storeId)).containsExactly(prices);
        run(kasa, prices, true);
        for (String id : ids) {
            awaitStatus(id, "DONE");
        }
    }

    /** Plik, którego automat nie wczyta, wczytuje człowiek; niezapisany plik znika przy anulowaniu i wraca. */
    @Test
    void newArticleConfirmedByHandAndCancelled() throws Exception {
        String supplierId = newArticleStore();
        automatic("PRODUCT_FILE_MACRO", false);
        String kasa = addAgent("Kasa");
        poll(kasa, "1.14");
        String id = JsonPath.read(newArticle(articleJson(supplierId, "5900398100038", "BATON", false, null))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(newArticles("/" + id + "/confirm")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(delete(newArticles("/" + id)).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        assertThat(waitingFiles()).isZero();
        mvc.perform(post(newArticles("/" + id + "/restore")).cookie(owner).with(csrf())).andExpect(status().isOk());
        assertThat(waitingFiles()).isEqualTo(1);
        savedByAgent(kasa, id);
        awaitStatus(id, "LOAD_BY_HAND");
        mvc.perform(post(newArticles("/" + id + "/confirm")).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PRICES"));
        assertThat(drafts()).isEqualTo(1);
        run(kasa, awaitPricesJob(id, null), true);
        awaitStatus(id, "DONE");
        // Założony, ale jeszcze bez raportu kartoteki: drugi raz nie.
        newArticle(articleJson(supplierId, "5900398100038", "BATON", false, null)).andExpect(status().isConflict());
    }

    /** Sklep z agentem, dostawcą z numerem, podrodziną i kaucją 70; zwraca dostawcę. */
    private String newArticleStore() throws Exception {
        mvc.perform(put("/api/stores/" + storeId + "/agents/settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 3, 3, 0, 0) returning id::text""", String.class, storeId);
        for (String code : List.of("66", "6601", "660101")) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, parent_id, name, last_import_id)
                    values (?::uuid, ?, ?, (select id from nomenclatures where store_id = ?::uuid and code = ?), ?,
                        ?::uuid)""", storeId, code,
                    code.length() == 2 ? "REGION" : code.length() == 4 ? "FAMILY" : "SUBFAMILY", storeId,
                    code.substring(0, code.length() - 2), "Pozycja " + code, nomenclatureImport);
        }
        String deposits = jdbc.queryForObject("""
                insert into deposit_kind_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, missing_count)
                values (?::uuid, 'kaucje.xlsx', now(), 1, 1, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into deposit_kinds (store_id, code, name, vat_code, value, first_import_id, last_import_id)
                values (?::uuid, 70, 'KAUCJA PUSZKA METALOWA', 7, 0.50, ?::uuid, ?::uuid)""", storeId, deposits,
                deposits);
        return jdbc.queryForObject("""
                insert into suppliers (id, store_id, code, name, nip) values (gen_random_uuid(), ?::uuid, '0152',
                    'GOBARTO', '5252344078') returning id::text""", String.class, storeId);
    }

    private static String articleJson(String supplierId, String ean, String name, boolean weighed, String deposit) {
        return """
                {"ean":%s,"name":"%s","brand":"MARKA","unit":"szt.","netContent":1,"subfamilyCode":"660101",
                 "vatPercent":23,"purchasePrice":2.49,"salePrice":3.99,"supplierId":"%s","depositCode":%s,
                 "weighed":%s%s}""".formatted(ean == null ? "null" : "\"" + ean + "\"", name, supplierId, deposit,
                weighed, weighed ? ",\"pluSection\":\"1\",\"labelFormat\":\"83\",\"shelfLifeDays\":4" : "");
    }

    private String newArticles(String path) {
        return "/api/stores/" + storeId + "/new-articles" + path;
    }

    private ResultActions newArticle(String content) throws Exception {
        return mvc.perform(post(newArticles("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(content));
    }

    private int waitingFiles() {
        return jdbc.queryForObject("""
                select count(*) from store_file_queue where store_id = ?::uuid and saved_at is null
                  and removed_at is null""", Integer.class, storeId);
    }

    /** Agent zapisał plik tego artykułu w folderze sklepu. */
    private void savedByAgent(String key, String articleId) throws Exception {
        String item = jdbc.queryForObject("select file_item_id::text from new_articles where id = ?::uuid",
                String.class, articleId);
        MvcResult wait = mvc.perform(get("/api/store-agent/file-queue/wait?timeout=5")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)).andReturn();
        if (wait.getRequest().isAsyncStarted()) {
            wait.getAsyncResult(5_000);
        }
        agentPost(key, "/file-queue/" + item + "/saved", "").andExpect(status().isNoContent());
    }

    /** Makro uruchomione i zakończone na komputerze sklepu; zwraca jego treść. */
    private String run(String key, String job, boolean ok) throws Exception {
        poll(key, "1.14");
        String started = agentPost(key, "/macro-jobs/" + job + "/start", "").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        agentPost(key, "/macro-jobs/" + job + "/finish", "{\"ok\":" + ok + ",\"message\":\"\"}")
                .andExpect(status().isNoContent());
        return JsonPath.read(started, "$.macro");
    }

    private String awaitCardJob(String articleId, String previous) throws Exception {
        return awaitJob("card_job_id", articleId, previous);
    }

    private String awaitPricesJob(String articleId, String previous) throws Exception {
        return awaitJob("prices_job_id", articleId, previous);
    }

    private String awaitJob(String column, String articleId, String previous) throws Exception {
        String job = null;
        for (int i = 0; i < 50 && (job == null || job.equals(previous)); i++) {
            Thread.sleep(100);
            job = jdbc.queryForObject("select " + column + "::text from new_articles where id = ?::uuid", String.class,
                    articleId);
        }
        assertThat(job).isNotNull().isNotEqualTo(previous);
        return job;
    }

    private void awaitStatus(String articleId, String expected) throws Exception {
        String current = null;
        for (int i = 0; i < 50 && !expected.equals(current); i++) {
            Thread.sleep(100);
            List<String> found = JsonPath.read(mvc.perform(get(newArticles("")).cookie(owner)).andReturn()
                    .getResponse().getContentAsString(), "$[?(@.id == '" + articleId + "')].status");
            current = found.isEmpty() ? null : found.getFirst();
        }
        assertThat(current).isEqualTo(expected);
    }

    private ResultActions cancel(String job) throws Exception {
        return mvc.perform(post(base() + "/" + job + "/cancel").cookie(owner).with(csrf())).andExpect(status().isOk());
    }

    private ResultActions collect(String deliveryId) throws Exception {
        return mvc.perform(post(base() + "/itm8-collect").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"deliveryId\":\"" + deliveryId + "\"}"));
    }

    /** Komputer z odtwarzaczem, który wysyła ceny na kasy (makro zmian cen kończy się {@code WEBTILLS}). */
    private ResultActions pollTills(String key, int idle, boolean locked) throws Exception {
        return agentPost(key, "/macro-jobs/poll", ("{\"idleSeconds\":%d,\"locked\":%s,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"1.09\"}").formatted(idle, locked)).andExpect(status().isOk());
    }

    private ResultActions poll(String key, int idle, boolean locked, boolean player) throws Exception {
        return agentPost(key, "/macro-jobs/poll", "{\"idleSeconds\":%d,\"locked\":%s,\"playerRunning\":%s,\"busy\":false}"
                .formatted(idle, locked, player)).andExpect(status().isOk());
    }

    private ResultActions agentPost(String key, String path, String body) throws Exception {
        var request = post("/api/store-agent" + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + key);
        if (!body.isEmpty()) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    private String base() {
        return "/api/stores/" + storeId + "/agent-macros";
    }

    private String addAgent(String name) throws Exception {
        String body = mvc.perform(post("/api/stores/" + storeId + "/agents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> keys = JsonPath.read(body, "$.agents[?(@.key)].key");
        return keys.getFirst();
    }

    private String uploadDelivery() throws Exception {
        return uploadDelivery("09516050082");
    }

    private String uploadDelivery(String bon) throws Exception {
        List<List<Object>> rows = List.of(
                line("61652855", "7 UP 0.5L PET", "12", "5900497047708", "3.19", "66"),
                line("61700001", "SUROWKA Z KAPUSTY", "10", "2000000000001", "2.10", "14"));
        rows.forEach(row -> row.set(2, bon));
        String json = mvc.perform(multipart("/api/stores/" + storeId + "/base-deliveries")
                        .file(new MockMultipartFile("file", bon + ".xls", "application/vnd.ms-excel",
                                xlsWriter.write("Arkusz1", HEADERS, rows)))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private List<Object> line(String itm8, String name, String pack, String ean, String price, String region) {
        BigDecimal net = new BigDecimal(pack).multiply(new BigDecimal(price));
        return Arrays.asList(new BigDecimal(storeNumber), "2026-11-02", "09516050082", "42799515", itm8, name, "",
                pack, "NIE", "2027-03-31", BigDecimal.ZERO, ean, "----------", "538", "52817", "10023304",
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, new BigDecimal(price), new BigDecimal("4.99"),
                new BigDecimal("23"), BigDecimal.ZERO, net, net, null, region, "01", "01", BigDecimal.ONE, "U",
                "22030001", "-----", "N", "00538");
    }

    private Cookie employee(String permissions) throws Exception {
        String username = "am" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), TestRanks.role(jdbc, permissions).toString());
        TestRanks.join(jdbc, userId, storeId);
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
