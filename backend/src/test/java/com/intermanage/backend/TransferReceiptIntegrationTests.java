package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.document.service.DocumentService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** MM między sklepami: wydanie widać od razu w drugim sklepie, przyjęcie idzie na minus, raport pokazuje różnice. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class TransferReceiptIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    JsonMapper json;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    AssistantModel model;

    private final LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
    private Cookie owner;
    private String from;
    private String to;
    private String fromNumber;
    /** Ten sam towar w obu sklepach, z innym ITM8. */
    private Item olej;
    private Item olejTo;
    private Item kawa;
    private Item kawaTo;
    /** Tylko w sklepie wydającym. */
    private Item ser;

    private record Item(String itm8, String ean) {
    }

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        from = store();
        to = store();
        fromNumber = jdbc.queryForObject("select number from stores where id = ?::uuid", String.class, from);
        String nip = "%010d".formatted(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("update stores set nip = ? where id in (?::uuid, ?::uuid)", nip, from, to);
        olej = product(from, ean(), "OLEJ RZEPAKOWY 1L");
        olejTo = product(to, olej.ean(), "Olej rzep. 1l");
        kawa = product(from, ean(), "KAWA MIELONA 500G");
        kawaTo = product(to, kawa.ean(), "KAWA MIEL 500");
        ser = product(from, ean(), "SER GOUDA PLASTRY");
        when(model.configured()).thenReturn(true);
    }

    @Test
    void issuedNoteWaitsInOtherStoreAndReceiptGoesWithMinus() throws Exception {
        String issue = issue("10", "4", "3");
        // Dopóki makro nie skończy, drugi sklep jeszcze jej nie widzi.
        incoming().andExpect(jsonPath("$.waiting", hasSize(0)));
        macroDone(from, issue);
        incoming().andExpect(jsonPath("$.waiting", hasSize(1))).andExpect(jsonPath("$.waiting[0].noteId").value(issue))
                .andExpect(jsonPath("$.waiting[0].status").value("WAITING"))
                .andExpect(jsonPath("$.waiting[0].lines", hasSize(3)));
        read(to, "/incoming/count").andExpect(jsonPath("$").value(1));
        read(from, "/incoming/count").andExpect(jsonPath("$").value(0));

        String opened = send(owner, post(url(to, "/receipts")), "{\"noteId\":\"" + issue + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("RECEIPT"))
                .andExpect(jsonPath("$.targetStoreId").value(from))
                .andExpect(jsonPath("$.lines[0].itm8").value(olejTo.itm8()))
                .andExpect(jsonPath("$.lines[0].quantity").value(10))
                .andExpect(jsonPath("$.lines[2].itm8").isEmpty())
                .andExpect(jsonPath("$.lines[2].sourceEan").value(ser.ean()))
                .andReturn().getResponse().getContentAsString();
        String receipt = JsonPath.read(opened, "$.id");
        // Drugie kliknięcie otwiera ten sam szkic.
        send(owner, post(url(to, "/receipts")), "{\"noteId\":\"" + issue + "\"}")
                .andExpect(jsonPath("$.id").value(receipt));
        // Tylko sklep, dla którego jest MM.
        send(owner, post(url(from, "/receipts")), "{\"noteId\":\"" + issue + "\"}").andExpect(status().isConflict());
        send(owner, post(url(store(), "/receipts")), "{\"noteId\":\"" + issue + "\"}")
                .andExpect(status().isNotFound());

        // Nieznany towar blokuje, dopóki osoba go nie wskaże albo nie pominie.
        act(to, receipt, "approve", "{\"copies\":1}").andExpect(status().isConflict());
        line(to, receipt, opened, 2, "{\"removed\":true}");
        line(to, receipt, opened, 1, "{\"quantity\":3}");
        act(to, receipt, "approve", "{\"copies\":1}").andExpect(status().isOk());
        assertThat(export(to, receipt, "proto")).isEqualTo(olej.ean() + "-00010000\r\n" + kawa.ean()
                + "-00003000\r\n");
        incoming().andExpect(jsonPath("$.waiting", hasSize(0))).andExpect(jsonPath("$.underway", hasSize(1)));

        macroDone(to, receipt);
        incoming().andExpect(jsonPath("$.underway", hasSize(0))).andExpect(jsonPath("$.received", hasSize(1)));
        report(from).andExpect(jsonPath("$[0].status").value("DIFFERENCE"))
                .andExpect(jsonPath("$[0].lines[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$[0].lines[1].status").value("PARTIAL"))
                .andExpect(jsonPath("$[0].lines[1].difference").value(-1))
                .andExpect(jsonPath("$[0].lines[2].status").value("MISSING"));
        read(from, "/report/unresolved-count").andExpect(jsonPath("$").value(1));
        waitUntil("select count(*) from transfer_notes where id = ?::uuid and difference_notified_at is not null",
                receipt);

        // Reszta: zostało to, czego jeszcze nie przyjęto.
        String rest = send(owner, post(url(to, "/receipts")), "{\"noteId\":\"" + issue + "\"}")
                .andExpect(jsonPath("$.lines", hasSize(2))).andExpect(jsonPath("$.lines[0].quantity").value(1))
                .andReturn().getResponse().getContentAsString();
        // Wydający poprawia MM na to, co naprawdę przyjechało: różnica znika, a otwarty szkic jest nieaktualny.
        String fix = JsonPath.read(send(owner, post(url(from, "/corrections")), "{\"noteId\":\"" + issue
                + "\",\"lines\":[{\"itm8\":\"" + kawa.itm8() + "\",\"quantity\":3},{\"itm8\":\"" + ser.itm8()
                + "\",\"quantity\":0}]}").andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.id");
        act(from, fix, "approve", "{\"copies\":0}").andExpect(status().isOk());
        report(from).andExpect(jsonPath("$[0].status").value("DIFFERENCE"));
        macroDone(from, fix);
        report(to).andExpect(jsonPath("$[0].status").value("RECEIVED")).andExpect(jsonPath("$[0].lines", hasSize(2)));
        String stale = JsonPath.read(rest, "$.id");
        line(to, stale, rest, 1, "{\"removed\":true}");
        act(to, stale, "approve", "{\"copies\":0}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("zmieniła się")));
        send(owner, post(url(to, "/receipts")), "{\"noteId\":\"" + issue + "\"}").andExpect(status().isConflict());
        assertThat(pdf(from, "/movement/pdf?noteId=" + issue)).contains("Wydano", "KAWA MIELONA 500G");
        assertThat(pdf(to, "/report/pdf?from=" + today + "&to=" + today)).contains(fromNumber);
    }

    @Test
    void documentsFromReportsConfirmBothSidesWithoutSecondEntry() throws Exception {
        String issue = issue("10", "4", null);
        macroDone(from, issue);
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/receipts")), "{\"noteId\":\"" + issue
                + "\"}")), "$.id");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        macroDone(to, receipt);
        report(from).andExpect(jsonPath("$[0].status").value("RECEIVED"));

        // Raport wydającego: dokument wskazany dla drugiego sklepu nie wraca tam jako druga czekająca MM.
        document(from, "MM0000120261227", "-50", olej, "10", kawa, "4");
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(from)));
        incoming().andExpect(jsonPath("$.waiting", hasSize(0))).andExpect(jsonPath("$.received", hasSize(1)))
                .andExpect(jsonPath("$.received[0].number").value("MM0000120261227"));
        // W Mercalys przyjmującego weszło mniej kawy: liczy się dokument.
        document(to, "MM0000220261227", "45", olejTo, "-10", kawaTo, "-3");
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(to)));
        report(from).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].status").value("DIFFERENCE"))
                .andExpect(jsonPath("$[0].receipts[0].number").value("MM0000220261227"))
                .andExpect(jsonPath("$[0].lines[1].received").value(3));
        // Dokumenty: wpis zamknięty dokumentem przyjęcia.
        assertThat(jdbc.queryForObject("""
                select count(*) from document_transfer_receipts r join document_transfer_targets t on t.id = r.target_id
                where t.target_store_id = ?::uuid and r.unlinked_at is null""", Integer.class, to)).isEqualTo(1);

        send(owner, post(url(from, "/explanations")), "{\"noteId\":\"" + issue + "\",\"description\":\" \"}")
                .andExpect(status().isBadRequest());
        send(owner, post(url(from, "/explanations")), "{\"noteId\":\"" + issue
                + "\",\"description\":\"Rozbita paczka\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.explanation.description").value("Rozbita paczka"));
        read(from, "/report/unresolved-count").andExpect(jsonPath("$").value(0));
        send(owner, delete(url(from, "/explanations") + "?noteId=" + issue), "{}")
                .andExpect(jsonPath("$.explanation").isEmpty());
        read(from, "/report/unresolved-count").andExpect(jsonPath("$").value(1));
    }

    @Test
    void transferPointedInDocumentsIsReceivedTheSameWay() throws Exception {
        String document = document(from, "MM0000120261227", "-50", olej, "10", kawa, "4");
        send(owner, put("/api/stores/" + from + "/documents/mm/" + document + "/transfer-target"),
                "{\"storeId\":\"" + to + "\"}").andExpect(status().isOk());
        incoming().andExpect(jsonPath("$.waiting", hasSize(1)))
                .andExpect(jsonPath("$.waiting[0].documentId").value(document))
                .andExpect(jsonPath("$.waiting[0].transferId").isNotEmpty());
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/receipts")), "{\"documentId\":\"" + document
                + "\"}")), "$.id");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(to, receipt, "proto")).contains(olej.ean() + "-00010000");
        macroDone(to, receipt);
        report(to).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].status").value("RECEIVED"));
        waitUntil("select count(*) from document_transfer_targets where target_store_id = ?::uuid and entered_at is "
                + "not null", to);
    }

    @Test
    void assistantReceivesGoodsWithoutNoteAndLinksItAfterConfirmation() throws Exception {
        String issue = issue("10", "4", null);
        macroDone(from, issue);
        // Bez kierunku nie powstaje nic.
        ask("{\"note\":\"\",\"items\":[{\"code\":\"" + olej.ean() + "\",\"quantity\":2}]}")
                .andExpect(jsonPath("$.answer.transferNotes").isEmpty());
        String reply = body(ask("{\"note\":\"\",\"direction\":\"receive\",\"store\":\"" + fromNumber
                + "\",\"items\":[{\"code\":\"" + olej.ean() + "\",\"quantity\":2}]}"));
        assertThat(JsonPath.<String>read(reply, "$.answer.transferNotes.notes[0].kind")).isEqualTo("RECEIPT");
        String receipt = JsonPath.read(reply, "$.answer.transferNotes.notes[0].id");

        // Bez połączenia to „przyjęte bez wydania”.
        String unissued = JsonPath.read(body(ask("{\"note\":\"\",\"direction\":\"receive\",\"store\":\"" + fromNumber
                + "\",\"items\":[{\"code\":\"" + kawa.ean() + "\",\"quantity\":1}]}")),
                "$.answer.transferNotes.notes[0].id");
        act(to, unissued, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(to, unissued, "proto")).isEqualTo(kawa.ean() + "-00001000\r\n");
        macroDone(to, unissued);
        report(from).andExpect(jsonPath("$[?(@.receiptId == '" + unissued + "')].status").value("UNISSUED"));

        ask("{\"note\":\"" + receipt + "\",\"waiting\":\"note:" + issue + "\",\"items\":[]}")
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].sourceNoteId").value(issue))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[0].orderedQuantity").value(10))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[0].quantity").value(2));
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        macroDone(to, receipt);
        report(from).andExpect(jsonPath("$[?(@.noteId == '" + issue + "')].status").value("DIFFERENCE"));
    }

    @Test
    void documentsPersonReceivesButDoesNotIssue() throws Exception {
        String issue = issue("10", null, null);
        macroDone(from, issue);
        Cookie clerk = worker("{\"DOCUMENTS\":\"EDIT\"}");
        String receipt = JsonPath.read(body(send(clerk, post(url(to, "/receipts")), "{\"noteId\":\"" + issue
                + "\"}")), "$.id");
        send(clerk, post(url(to, "/" + receipt + "/approve")), "{\"copies\":0}").andExpect(status().isOk());
        send(clerk, post(url(to, "/corrections")), "{\"noteId\":\"" + issue + "\",\"lines\":[{\"itm8\":\"1\","
                + "\"quantity\":0}]}").andExpect(status().isForbidden());
        Cookie viewer = worker("{\"DOCUMENTS\":\"VIEW\"}");
        mvc.perform(get(url(to, "/incoming")).cookie(viewer)).andExpect(status().isOk());
        send(viewer, post(url(to, "/receipts")), "{\"noteId\":\"" + issue + "\"}").andExpect(status().isForbidden());
        mvc.perform(get(url(to, "/report")).param("from", today.toString()).param("to", today.toString())
                .cookie(worker("{\"DATA_ENTRY\":\"EDIT\"}"))).andExpect(status().isForbidden());

        // Inny NIP: MM nie da się wystawić.
        jdbc.update("update stores set nip = '0000000001' where id = ?::uuid", to);
        String other = JsonPath.read(body(send(owner, post(url(from, "/corrections")), "{\"noteId\":\"" + issue
                + "\",\"lines\":[{\"itm8\":\"" + olej.itm8() + "\",\"quantity\":1}]}")), "$.id");
        assertThat(other).isNotBlank();
        read(from, "/targets").andExpect(jsonPath("$.stores", hasSize(0)));
    }

    /** Wydana MM z podanymi ilościami (puste = bez tego towaru), zatwierdzona, jeszcze bez makra. */
    private String issue(String oil, String coffee, String cheese) throws Exception {
        String id = UUID.randomUUID().toString();
        String user = jdbc.queryForObject("select id::text from users where username = 'wlasciciel'", String.class);
        jdbc.update("insert into transfer_notes (id, store_id, kind, created_by, created_at) values (?::uuid, ?::uuid, "
                + "'ISSUE', ?::uuid, now())", id, from, user);
        StringBuilder items = new StringBuilder();
        for (Object[] one : new Object[][] {{olej, oil}, {kawa, coffee}, {ser, cheese}}) {
            if (one[1] != null) {
                items.append(items.isEmpty() ? "" : ",").append("{\"code\":\"").append(((Item) one[0]).ean())
                        .append("\",\"quantity\":").append(one[1]).append("}");
            }
        }
        send(owner, post(url(from, "/" + id + "/lines")), "{\"items\":[" + items + "]}").andExpect(status().isOk());
        send(owner, put(url(from, "/" + id + "/target")), "{\"storeId\":\"" + to + "\"}").andExpect(status().isOk());
        act(from, id, "approve", "{\"copies\":0}").andExpect(status().isOk());
        return id;
    }

    /** Komputer sklepu skończył makro. */
    private void macroDone(String store, String note) {
        String job = jdbc.queryForObject("select macro_job_id::text from transfer_notes where id = ?::uuid",
                String.class, note);
        transaction.executeWithoutResult(status -> {
            jdbc.update("update agent_macro_jobs set status = 'DONE', started_at = now(), finished_at = now() "
                    + "where id = ?::uuid", job);
            events.publishEvent(new AgentMacroService.MacroEnded(UUID.fromString(store), UUID.fromString(job),
                    AgentMacroKind.PROTOCOL, AgentMacroStatus.DONE));
        });
    }

    private void waitUntil(String query, String id) throws Exception {
        for (int i = 0; i < 50 && jdbc.queryForObject(query, Integer.class, id) == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(jdbc.queryForObject(query, Integer.class, id)).isPositive();
    }

    private ResultActions ask(String args) throws Exception {
        when(model.generate(any())).thenReturn(response("{\"role\":\"model\",\"parts\":[{\"functionCall\":{\"name\":"
                + "\"update_transfer_note\",\"args\":" + args + "}}]}"),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Gotowe\"}]}"));
        return send(owner, post("/api/stores/" + to + "/assistant/ask"), "{\"question\":\"Przyjęliśmy MM\"}")
                .andExpect(status().isOk());
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private void line(String store, String note, String response, int index, String body) throws Exception {
        String line = JsonPath.read(response, "$.lines[" + index + "].id");
        send(owner, put(url(store, "/" + note + "/lines/" + line)), body).andExpect(status().isOk());
    }

    private ResultActions act(String store, String note, String action, String body) throws Exception {
        return send(owner, post(url(store, "/" + note + "/" + action)), body);
    }

    private ResultActions incoming() throws Exception {
        return read(to, "/incoming");
    }

    private ResultActions report(String store) throws Exception {
        return read(store, "/report?from=" + today + "&to=" + today);
    }

    private ResultActions read(String store, String path) throws Exception {
        return mvc.perform(get(url(store, path)).cookie(owner)).andExpect(status().isOk());
    }

    private String export(String store, String note, String format) throws Exception {
        return body(read(store, "/" + note + "/export/" + format));
    }

    private String pdf(String store, String path) throws Exception {
        try (var reader = new com.lowagie.text.pdf.PdfReader(read(store, path).andReturn().getResponse()
                .getContentAsByteArray())) {
            return new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
        }
    }

    private static String url(String store, String path) {
        return "/api/stores/" + store + "/transfer-notes" + path;
    }

    private ResultActions send(Cookie who, MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.cookie(who).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().is2xxSuccessful()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private String store() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        return JsonPath.read(body(send(owner, post("/api/settings/stores"),
                "{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}")), "$.id");
    }

    /** Oficjalny EAN-13 z dobrą cyfrą kontrolną. */
    private static String ean() {
        String digits = "590" + "%09d".formatted(ThreadLocalRandom.current().nextLong(1_000_000_000L));
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (digits.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return digits + (10 - sum % 10) % 10;
    }

    private Item product(String store, String ean, String name) {
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0, clock_timestamp()) returning id::text""", String.class, store);
        String itm8 = "%013d".formatted(ThreadLocalRandom.current().nextLong(10_000_000, 99_999_999));
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, unit, vat_code, purchase_price, sale_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, 'szt.', 1, 5.00, 9.99, true, ?::uuid, ?::uuid)""", store, itm8, ean, name,
                imported, imported);
        // Kartoteka to jeden raport: starsze artykuły też są w najnowszym.
        jdbc.update("update products set last_seen_import_id = ?::uuid where store_id = ?::uuid", imported, store);
        return new Item(itm8, ean);
    }

    private String document(String store, String number, String purchase, Object... lines) {
        String imported = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, store);
        String id = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'MM', ?, ?, ?, ?::numeric, 0, ?::uuid, ?::uuid) returning id::text""",
                String.class, store, number, LocalDateTime.now(ZoneId.of("Europe/Warsaw")), lines.length / 2, purchase,
                imported, imported);
        for (int i = 0; i < lines.length; i += 2) {
            Item item = (Item) lines[i];
            jdbc.update("""
                    insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value)
                    values (gen_random_uuid(), ?::uuid, ?, ?, ?, 'TOWAR', ?::numeric, 0)""", id, i / 2 + 1,
                    item.itm8(), item.ean(), lines[i + 1]);
        }
        return id;
    }

    private Cookie worker(String permissions) throws Exception {
        String roleId = TestRanks.role(jdbc, permissions);
        String username = "mm" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class, username,
                passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, to);
        return login(username, "haslo-pracownika");
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
