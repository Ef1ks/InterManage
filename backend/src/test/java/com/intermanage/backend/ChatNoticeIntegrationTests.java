package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.dataentry.component.CorrectionMacro;
import com.intermanage.backend.intake.service.DeliveryInvoiceService;
import com.intermanage.backend.notice.service.NoticeService;
import com.intermanage.backend.push.component.ExpoPushClient;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Rozmowa „Retilo”: aplikacja pisze do osób z uprawnieniem o sprawach do załatwienia, łączy sprawy jednego rodzaju,
 * nie pisze w nocy, przypomina raz po dobie i sama oznacza to, co ktoś załatwił.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ChatNoticeIntegrationTests {

    private static final Instant NOON = LocalDate.now(StoreTime.ZONE).plusDays(1).atTime(12, 0)
            .atZone(StoreTime.ZONE).toInstant();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    NoticeService notices;

    @Autowired
    DeliveryInvoiceService invoices;

    @MockitoSpyBean
    ExpoPushClient pushClient;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        storeId = store();
    }

    @Test
    void deliveriesMergeIntoOneMessageAndCloseThemselves() throws Exception {
        Account anna = account(storeId, "MANAGER");
        Account piotr = worker("{\"CHAT\":\"VIEW\",\"DELIVERY_INTAKE\":\"VIEW\"}");
        String maspex = delivery("Maspex", "WZ 1", "MANUAL", null);
        String mlekpol = delivery("Mlekpol", "WZ 2", "MANUAL", null);
        run(0);
        // Druga sprawa mogła dopiero dochodzić, więc wiadomość idzie po chwili.
        assertThat(conversation(anna)).isEmpty();
        run(2);

        String thread = thread(anna);
        assertThat((String) JsonPath.read(thread, "$.messages[0].authorName")).isEqualTo("Retilo");
        assertThat((String) JsonPath.read(thread, "$.messages[0].notice.title"))
                .isEqualTo("2 dostawy do wprowadzenia ręcznie");
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[*].label"))
                .containsExactlyInAnyOrder("Maspex, WZ 1", "Mlekpol, WZ 2");
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[*].url"))
                .contains("/nowe-dostawy?dostawa=" + maspex);
        assertThat((String) JsonPath.read(thread, "$.messages[0].notice.storeId")).isEqualTo(storeId);
        assertThat((Boolean) JsonPath.read(thread, "$.messages[0].notice.canFinish")).isFalse();
        // Sam podgląd dostaw nic nie wprowadzi, a właściciel dostaje tylko makra.
        assertThat(conversation(piotr)).isEmpty();
        assertThat(received(ownerId())).isZero();
        assertThat(unread(anna)).isEqualTo(1);
        assertThat(pushed().stream().map(ExpoPushClient.Message::title)).isEmpty();

        // Nikt nie odpisze w tej rozmowie.
        String conversation = conversation(anna).getFirst();
        mvc.perform(post("/api/chat/conversations/" + conversation + "/messages").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"ok\"}"))
                .andExpect(status().is4xxClientError());

        // Załatwiona jedna: wiadomość dalej czeka. Po obu nie liczy się już jako nieprzeczytana.
        enter(maspex, anna);
        run(3);
        assertThat((List<?>) JsonPath.read(thread(anna), "$.messages[0].notice.items[?(@.doneAt != null)]"))
                .hasSize(1);
        assertThat(unread(anna)).isEqualTo(1);
        enter(mlekpol, anna);
        run(4);
        String done = thread(anna);
        assertThat((Object) JsonPath.read(done, "$.messages[0].notice.doneAt")).isNotNull();
        assertThat((String) JsonPath.read(done, "$.messages[0].notice.doneBy")).startsWith("Osoba ");
        assertThat(unread(anna)).isZero();
        assertThat((List<?>) JsonPath.read(done, "$.messages")).hasSize(1);
    }

    @Test
    void nightWaitsAndOneReminderComesAfterDay() throws Exception {
        Account anna = account(storeId, "MANAGER");
        delivery("Maspex", "WZ 3", "FAILED", "Brak ceny przy pozycji 4");
        Instant night = NOON.plus(Duration.ofHours(10));
        notices.run(UUID.fromString(storeId), night);
        notices.run(UUID.fromString(storeId), night.plus(Duration.ofMinutes(10)));
        assertThat(conversation(anna)).isEmpty();

        Instant morning = night.plus(Duration.ofHours(8));
        notices.run(UUID.fromString(storeId), morning);
        assertThat((String) JsonPath.read(thread(anna), "$.messages[0].notice.items[0].detail"))
                .isEqualTo("Brak ceny przy pozycji 4");
        for (int hours : new int[] {23, 25, 26, 50}) {
            notices.run(UUID.fromString(storeId), morning.plus(Duration.ofHours(hours)));
        }
        assertThat((List<String>) JsonPath.read(thread(anna), "$.messages[*].notice.title"))
                .containsExactlyInAnyOrder("Dostawa stanęła przy wprowadzaniu",
                        "Przypomnienie: dostawa stanęła przy wprowadzaniu");
    }

    @Test
    void stoppedMacroIsFinishedByHandAndCanComeBack() throws Exception {
        Account anna = account(storeId, "MANAGER");
        macro("MEA_CODES", null, "FAILED", "Brak okna Mercalys");
        macro("BASE_RECEIVE", "88110", "FAILED", "Nie widać bonu");
        macro("BASE_RECEIVE", "88110", "DONE", null);
        run(0);
        run(2);
        String thread = thread(anna);
        assertThat((List<String>) JsonPath.read(thread, "$.messages[*].notice.items[*].detail"))
                .containsExactly("Brak okna Mercalys");
        assertThat((String) JsonPath.read(thread, "$.messages[0].notice.items[0].url")).endsWith("?makra=tak");
        assertThat(received(ownerId())).isEqualTo(1);

        String message = JsonPath.read(thread, "$.messages[0].id");
        finish(anna, message, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.notice.doneBy").isNotEmpty())
                .andExpect(jsonPath("$.notice.canReopen").value(true));
        run(10);
        run(20);
        assertThat((List<?>) JsonPath.read(thread(anna), "$.messages")).hasSize(1);
        finish(anna, message, false).andExpect(status().isOk())
                .andExpect(jsonPath("$.notice.doneAt").doesNotExist());

        // Udane makro tego samego rodzaju zamyka sprawę samo.
        macro("MEA_CODES", null, "DONE", null);
        run(30);
        assertThat((Object) JsonPath.read(thread(anna), "$.messages[0].notice.doneAt")).isNotNull();
    }

    @Test
    void stoppedMacroIsRepeatedFromMessage() throws Exception {
        Account anna = account(storeId, "MANAGER");
        String macro = CorrectionMacro.build(List.of(new CorrectionMacro.Item("1152600", "0000099018320",
                BigDecimal.ONE, BigDecimal.ONE, true)), LocalDate.of(2026, 12, 31), "9", false);
        String where = "\n\nMakro zatrzymane na linii 216:\n";
        macro("CORRECTION", "11111111-1111-7111-8111-111111111111", "FAILED", "Pole straciło kursor" + where
                + "WEBKEY|ahk_id 0x1|txtZ6_CodeArticle_TxtBox|^a0000099018320{Enter}", macro);
        macro("CORRECTION", "22222222-2222-7222-8222-222222222222", "FAILED", "PDF się nie otworzył" + where
                + "WINCLOSEALL|ahk_class AcrobatSDIWindow|20000", macro);
        run(0);
        run(2);
        String thread = thread(anna);
        List<String> paths = JsonPath.read(thread, "$.messages[0].notice.items[?(@.retry != null)].retry.path");
        assertThat(paths).hasSize(1).allMatch(path -> path.endsWith("/retry"));
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[?(@.retry != null)].retry.confirm"))
                .singleElement().asString().contains("w nowym protokole");
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[*].detail"))
                .anyMatch(detail -> detail.contains("mogła się już zakończyć"));

        retry(anna, paths.getFirst()).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("CORRECTION"));
        // Drugie kliknięcie nie zleca tej samej korekty jeszcze raz, a zakończonej nie ponowi nikt.
        retry(anna, paths.getFirst()).andExpect(status().isConflict());
        String closed = jdbc.queryForObject("select id::text from agent_macro_jobs where store_id = ?::uuid "
                + "and reference like '2222%'", String.class, storeId);
        retry(anna, "agent-macros/" + closed + "/retry").andExpect(status().isConflict());

        // Ponowiona dalej czeka na wynik, a po kolejnym błędzie znów można spróbować, z nowym powodem.
        run(3);
        thread = thread(anna);
        assertThat((List<?>) JsonPath.read(thread, "$.messages[0].notice.items[?(@.progress != null)]")).hasSize(1);
        assertThat((List<?>) JsonPath.read(thread, "$.messages[0].notice.items[?(@.doneAt != null)]")).isEmpty();
        jdbc.update("update agent_macro_jobs set status = 'FAILED', finished_at = clock_timestamp(), result_message = ?"
                + " where store_id = ?::uuid and status = 'QUEUED'", "Nowy powód" + where
                + "WINOPEN|Mercalys ahk_exe Mercalys.exe", storeId);
        thread = thread(anna);
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[?(@.retry != null)].detail"))
                .singleElement().asString().startsWith("Nowy powód");
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[?(@.retry != null)].retry.path"))
                .isNotEqualTo(paths);
    }

    @Test
    void stoppedInventoryIsRepeatedOnlyWhenQuantitiesDidNotEnter() throws Exception {
        Account anna = account(storeId, "MANAGER");
        jdbc.update("insert into store_inventories (id, store_id, number, name, started_at, created_at) values "
                + "(gen_random_uuid(), ?::uuid, 48, 'Testowa', now() - interval '1 hour', now())", storeId);
        String before = inventory("INVENTAIRE_20270102_080000_IMABCDEF_kolektor.Traite0", 0);
        String after = inventory("INVENTAIRE_20270102_080100_IMGHJKLM_kolektor.Traite0", 1);
        String removed = inventory("INVENTAIRE_20270102_080200_IMNPQRST_kolektor.Traite0", 0);
        jdbc.update("update collector_files set deleted_at = now() where file_name = ?", removed);
        run(0);
        run(2);
        String thread = thread(anna);
        assertThat((List<?>) JsonPath.read(thread, "$.messages[*].notice.items[*]")).hasSize(2);
        assertThat((String) JsonPath.read(thread, "$.messages[0].notice.items[0].url"))
                .isEqualTo("/kolektory/inwentaryzacje?makra=tak");
        assertThat((List<String>) JsonPath.read(thread, "$.messages[0].notice.items[?(@.retry == null)].detail"))
                .singleElement().asString().contains("Ilości mogły już wejść");
        List<String> paths = JsonPath.read(thread, "$.messages[0].notice.items[?(@.retry != null)].retry.path");
        assertThat(paths).containsExactly("agent-macros/" + jobOf(before) + "/retry");

        retry(anna, paths.getFirst()).andExpect(status().isOk());
        retry(anna, "agent-macros/" + jobOf(after) + "/retry").andExpect(status().isConflict());
        run(3);
        assertThat((List<?>) JsonPath.read(thread(anna), "$.messages[0].notice.items[?(@.progress != null)]"))
                .hasSize(1);
        // Udane ponowienie zamyka sprawę samo.
        jdbc.update("update agent_macro_jobs set status = 'DONE', finished_at = clock_timestamp() "
                + "where store_id = ?::uuid and status = 'QUEUED'", storeId);
        run(4);
        assertThat((List<?>) JsonPath.read(thread(anna), "$.messages[0].notice.items[?(@.doneAt != null)]"))
                .hasSize(1);
    }

    /** Wgrana inwentaryzacja, której makro stanęło po tylu krokach; zwraca nazwę pliku. */
    private String inventory(String fileName, int steps) {
        jdbc.update("""
                insert into collector_files (id, store_id, kind, status, file_name, loaded_at, created_at)
                values (gen_random_uuid(), ?::uuid, 'INVENTORY', 'LOADED', ?, now(), now())""", storeId, fileName);
        macro("INVENTORY_LOAD", fileName, "FAILED", "Brak okna Mercalys");
        jdbc.update("update agent_macro_jobs set started_at = created_at, steps_done = ? where reference = ?", steps,
                fileName);
        return fileName;
    }

    private String jobOf(String reference) {
        return jdbc.queryForObject("select id::text from agent_macro_jobs where reference = ? and status = 'FAILED'",
                String.class, reference);
    }

    @Test
    void stoppedAutomaticMacroHasRunNow() throws Exception {
        Account anna = worker("{\"CHAT\":\"VIEW\",\"STORE_AGENT\":\"EDIT\"}");
        jdbc.update("""
                insert into chat_notices (id, store_id, kind, subject_id, label, detail, url, created_at)
                values (gen_random_uuid(), ?::uuid, 'MACRO_STORE', 'PENDING_LABELS', 'Błąd makra', 'Powód', '/x', now())
                """, storeId);
        run(2);
        assertThat((String) JsonPath.read(thread(anna), "$.messages[0].notice.items[0].retry.path"))
                .isEqualTo("agent-macros/pending-labels");
        macro("PENDING_LABELS", null, "RUNNING", null);
        String thread = thread(anna);
        assertThat((Object) JsonPath.read(thread, "$.messages[0].notice.items[0].retry")).isNull();
        assertThat((Object) JsonPath.read(thread, "$.messages[0].notice.items[0].progress")).isNotNull();
    }

    private org.springframework.test.web.servlet.ResultActions retry(Account me, String path) throws Exception {
        return mvc.perform(post("/api/stores/" + storeId + "/" + path).cookie(me.cookie()).with(csrf()));
    }

    @Test
    void leafletCollectorAndOverdueDeliveryAreMatters() throws Exception {
        Account anna = account(storeId, "MANAGER");
        jdbc.update("""
                insert into promo_leaflets (id, store_id, year, week, file_name, line_count, uploaded_at, from_portal)
                values (gen_random_uuid(), ?::uuid, 2026, 52, 'gazetka.xlsx', 12, now(), true)""", storeId);
        String order = jdbc.queryForObject("""
                insert into collector_files (id, store_id, kind, status, note, created_at)
                values (gen_random_uuid(), ?::uuid, 'ORDER', 'WAITING', 'nabiał', now()) returning id::text""",
                String.class, storeId);
        String late = delivery("Sofian", "WZ 9", null, null);
        jdbc.update("update stores set test_mode = true where id = ?::uuid", storeId);
        jdbc.update("update deliveries set created_at = now() - interval '3 days' where id = ?::uuid", late);
        invoices.notifyOverdue();
        invoices.notifyOverdue();
        run(0);
        run(2);
        assertThat((List<String>) JsonPath.read(thread(anna), "$.messages[*].notice.kind"))
                .containsExactlyInAnyOrder("LEAFLET", "COLLECTOR_ORDER", "DELIVERY_OVERDUE");

        jdbc.update("update collector_files set status = 'LOADED', loaded_by = ?::uuid where id = ?::uuid",
                anna.id(), order);
        run(3);
        assertThat((List<String>) JsonPath.read(thread(anna),
                "$.messages[?(@.notice.doneAt != null)].notice.kind")).containsExactly("COLLECTOR_ORDER");
    }

    private void run(int minutes) {
        notices.run(UUID.fromString(storeId), NOON.plus(Duration.ofMinutes(minutes)));
    }

    private String delivery(String supplier, String number, String entryState, String error) {
        return jdbc.queryForObject("""
                insert into deliveries (id, store_id, kind, supplier_name, document_number, status, category,
                    entry_state, entry_error, entry_started_at, created_by, created_at)
                values (gen_random_uuid(), ?::uuid, 'DOCUMENT', ?, ?, 'NEW', 'STANDARD', ?, ?,
                    case when ?::text is null then null else now() end, ?::uuid, now())
                returning id::text""", String.class, storeId, supplier, number, entryState, error, entryState,
                ownerId());
    }

    private void enter(String delivery, Account by) {
        jdbc.update("update deliveries set entry_state = 'ENTERED', entry_auto = false, entry_started_by = ?::uuid, "
                + "entry_started_at = ?, entered_at = now() where id = ?::uuid", by.id(),
                Timestamp.from(NOON.plus(Duration.ofMinutes(3))), delivery);
    }

    private void macro(String kind, String reference, String status, String message) {
        macro(kind, reference, status, message, "#");
    }

    private void macro(String kind, String reference, String status, String message, String macro) {
        jdbc.update("""
                insert into agent_macro_jobs (id, store_id, kind, title, reference, macro, item_count, status,
                    result_message, created_at, finished_at)
                values (gen_random_uuid(), ?::uuid, ?, 'Makro testowe', ?, ?, 1, ?, ?, clock_timestamp(),
                    clock_timestamp())""", storeId, kind, reference, macro, status, message);
    }

    private org.springframework.test.web.servlet.ResultActions finish(Account me, String message, boolean done)
            throws Exception {
        return mvc.perform(put("/api/chat/messages/" + message + "/notice").cookie(me.cookie()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"done\":" + done + "}"));
    }

    private String ownerId() {
        return jdbc.queryForObject("select id::text from users where username = 'wlasciciel'", String.class);
    }

    /** Wiadomości „Retilo” o tym sklepie u danej osoby. */
    private int received(String userId) {
        return jdbc.queryForObject("""
                select count(*) from chat_notice_messages n join chat_messages m on m.id = n.message_id
                join chat_conversations c on c.id = m.conversation_id
                where c.direct_key = ? and n.store_id = ?::uuid""", Integer.class, userId + ":system", storeId);
    }

    private String conversations(Account me) throws Exception {
        return mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(me.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private List<String> conversation(Account me) throws Exception {
        return JsonPath.read(conversations(me), "$[?(@.kind == 'SYSTEM')].id");
    }

    private int unread(Account me) throws Exception {
        return ((List<Integer>) JsonPath.read(conversations(me), "$[?(@.kind == 'SYSTEM')].unread")).getFirst();
    }

    private String thread(Account me) throws Exception {
        List<String> found = conversation(me);
        assertThat(found).hasSize(1);
        return mvc.perform(get("/api/chat/conversations/" + found.getFirst() + "/messages").cookie(me.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Osoba o samych podanych uprawnieniach. */
    private Account worker(String permissions) throws Exception {
        String username = "chat" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Podgląd', ?, ?::uuid) returning id""", String.class, username,
                passwordEncoder.encode("haslo-pracownika"), TestRanks.role(jdbc, permissions));
        TestRanks.join(jdbc, userId, storeId);
        return new Account(userId, login(username, "haslo-pracownika"));
    }

    /** Wiadomości wysłane do usługi push (wysyłka idzie w tle po zatwierdzeniu, więc czekamy na nią). */
    @SuppressWarnings("unchecked")
    private List<ExpoPushClient.Message> pushed() throws InterruptedException {
        Thread.sleep(500);
        ArgumentCaptor<List<ExpoPushClient.Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(pushClient, timeout(3000).atLeast(0)).send(captor.capture());
        return captor.getAllValues().stream().flatMap(List::stream).toList();
    }

    private record Account(String id, Cookie cookie) {
    }

    private Account account(String storeId, String rankKey) throws Exception {
        String username = "chat" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, ?, ?, (select id from roles where system_key = 'ACCOUNT')) returning id""", String.class,
                username, "Osoba " + username, passwordEncoder.encode("haslo-pracownika"));
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", userId, storeId);
        TestRanks.assign(jdbc, userId, storeId, TestRanks.defaultRank(jdbc, storeId, rankKey));
        return new Account(userId, login(username, "haslo-pracownika"));
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String store() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }
}
