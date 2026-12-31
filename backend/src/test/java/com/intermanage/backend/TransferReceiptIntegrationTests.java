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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
import com.intermanage.backend.notice.service.NoticeService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.transfernote.service.TransferReminderService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * MM między sklepami: magazynier liczy towar, osoba z edycją MM przyjmuje go na minus, a sklep
 * wydający wprowadza same różnice.
 */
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

    @Autowired
    TransferReminderService reminders;

    @Autowired
    NoticeService notices;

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
    /** Nie ma jej na żadnej MM. */
    private Item herbata;
    private Item herbataTo;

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
        herbata = product(from, ean(), "HERBATA CZARNA 100T");
        herbataTo = product(to, herbata.ean(), "Herbata czarna 100");
        jdbc.update("update products set brand = 'KRUSZWICA' where store_id = ?::uuid and itm8 = ?", from, olej.itm8());
        // Kontrola ilości działa od 10 dni, a starsze MM są zaległe.
        jdbc.update("update transfer_control_start set started_on = ?", today.minusDays(10));
        when(model.configured()).thenReturn(true);
    }

    @Test
    void countedGoodsAreAcceptedByAnotherPersonAndIssuerEntersOnlyDifferences() throws Exception {
        String issue = issue("10", "4", "3");
        // Od razu po utworzeniu, zanim makro skończy.
        board(to).andExpect(jsonPath("$.incoming", hasSize(1)))
                .andExpect(jsonPath("$.incoming[0].noteId").value(issue))
                .andExpect(jsonPath("$.incoming[0].status").value("WAITING"))
                .andExpect(jsonPath("$.incoming[0].lines", hasSize(3)))
                .andExpect(jsonPath("$.incoming[0].lines[0].issued").value(10))
                .andExpect(jsonPath("$.incoming[0].dismissal").isEmpty());
        board(from).andExpect(jsonPath("$.outgoing[0].lines[0].issued").value(10))
                .andExpect(jsonPath("$.outgoing[0].issue.status").value("WAITING"));
        read(to, "/board/counts").andExpect(jsonPath("$.toCount").value(1));
        read(from, "/board/counts").andExpect(jsonPath("$.toCount").value(0));
        // Starsza aplikacja: nagłówki bez towaru, a „Przyjmij MM” bez liczenia już nie działa.
        read(to, "/incoming").andExpect(jsonPath("$.waiting[0].noteId").value(issue))
                .andExpect(jsonPath("$.waiting[0].lines", hasSize(0)));
        send(owner, post(url(to, "/receipts")), "{\"noteId\":\"" + issue + "\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("Zaktualizuj")));

        Cookie counter = worker("{\"TRANSFERS\":\"VIEW\"}");
        Cookie office = worker("{\"TRANSFERS\":\"EDIT\"}");
        as(counter, get(url(to, "/counts"))).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].lineCount").value(3)).andExpect(jsonPath("$[0].recount").value(false));
        String sheet = body(as(counter, get(url(to, "/counts/sheet") + "?noteId=" + issue)));
        assertThat(JsonPath.<String>read(sheet, "$.items[0].name")).isEqualTo("OLEJ RZEPAKOWY 1L");
        assertThat(JsonPath.<String>read(sheet, "$.items[0].brand")).isEqualTo("KRUSZWICA");
        assertThat(JsonPath.<String>read(sheet, "$.items[0].ean")).isEqualTo(olej.ean());
        assertThat(JsonPath.<Number>read(sheet, "$.items[0].issued").intValue()).isEqualTo(10);

        // Ser nie przyszedł (puste = 0), kawy o jedną mniej, a spoza listy jest herbata.
        String counted = count(issue, "[" + typed(olej, "10") + "," + typed(kawa, "3") + "," + typed(ser, null) + "]",
                "[{\"code\":\"" + herbataTo.ean() + "\",\"quantity\":2,\"note\":\"w kartonie z kawą\"}]");
        String receipt = JsonPath.read(body(send(counter, post(url(to, "/counts")), counted)), "$.receiptId");
        // Słaby zasięg: to samo drugi raz nie robi drugiego przyjęcia, a inne ilości są odrzucane.
        assertThat(JsonPath.<String>read(body(send(counter, post(url(to, "/counts")), counted)), "$.receiptId"))
                .isEqualTo(receipt);
        send(counter, post(url(to, "/counts")), count(issue, "[" + typed(olej, "9") + "]", "[]"))
                .andExpect(status().isConflict());
        board(to).andExpect(jsonPath("$.incoming[0].status").value("COUNTED"))
                .andExpect(jsonPath("$.incoming[0].count.receiptId").value(receipt))
                .andExpect(jsonPath("$.incoming[0].lines[1].issued").value(4))
                .andExpect(jsonPath("$.incoming[0].lines[1].counted").value(3));
        // Telefon sprzed kontroli ilości nie zna stanu „przeliczona” i zamykał się na nim, więc dostaje „w toku”.
        report(to).andExpect(jsonPath("$[0].status").value("UNDERWAY"));
        read(to, "/report?from=" + today + "&to=" + today + "&allStatuses=true")
                .andExpect(jsonPath("$[0].status").value("COUNTED"));
        read(to, "/board/counts").andExpect(jsonPath("$.toCount").value(0)).andExpect(jsonPath("$.toEnter").value(1));
        // Przeliczonej MM nie da się już wycofać, a poprawki czekają na wejście przyjęcia do Mercalys.
        act(from, issue, "cancel", "{}").andExpect(status().isConflict());
        differences(issue).andExpect(status().isConflict());

        send(counter, post(url(to, "/" + receipt + "/approve")), "{\"copies\":0}").andExpect(status().isForbidden());
        // Brakującej pozycji nie trzeba wskazywać w kartotece (sera ten sklep nie zna): ma ilość 0.
        send(office, post(url(to, "/" + receipt + "/approve")), "{\"copies\":1}").andExpect(status().isOk())
                .andExpect(jsonPath("$.countedByName").value("Pracownik"));
        assertThat(export(to, receipt, "proto")).isEqualTo(olej.ean() + "-00010000\r\n" + kawa.ean()
                + "-00003000\r\n" + herbataTo.ean() + "-00002000\r\n");
        assertThat(export(to, receipt, "xlsx")).startsWith("PK");
        board(from).andExpect(jsonPath("$.outgoing[0].status").value("UNDERWAY"));
        differences(issue).andExpect(status().isConflict());

        macroDone(to, receipt);
        waitUntil("select count(*) from transfer_notes where id = ?::uuid and difference_notified_at is not null",
                receipt);
        report(from).andExpect(jsonPath("$[0].status").value("DIFFERENCE"))
                .andExpect(jsonPath("$[0].lines[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$[0].lines[1].status").value("PARTIAL"))
                .andExpect(jsonPath("$[0].lines[1].difference").value(-1))
                .andExpect(jsonPath("$[0].lines[2].status").value("MISSING"))
                .andExpect(jsonPath("$[0].lines[3].status").value("UNISSUED"));
        read(from, "/board/counts").andExpect(jsonPath("$.differences").value(1));
        read(to, "/board/counts").andExpect(jsonPath("$.differences").value(0));

        // Sam szkic różnic: brak na minus, nadwyżka na plus. Drugie kliknięcie otwiera ten sam.
        String fix = body(differences(issue).andExpect(status().isOk()).andExpect(jsonPath("$.lines", hasSize(3)))
                .andExpect(jsonPath("$.lines[0].quantity").value(-1))
                .andExpect(jsonPath("$.lines[1].quantity").value(-3))
                .andExpect(jsonPath("$.lines[2].itm8").value(herbata.itm8()))
                .andExpect(jsonPath("$.lines[2].quantity").value(2)));
        String fixId = JsonPath.read(fix, "$.id");
        differences(issue).andExpect(jsonPath("$.id").value(fixId))
                .andExpect(jsonPath("$.withdrawal").value(false));
        send(owner, post(url(to, "/differences")), "{\"noteId\":\"" + issue + "\"}").andExpect(status().isConflict());
        act(from, fixId, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(from, fixId, "proto")).isEqualTo(kawa.ean() + "-00001000\r\n" + ser.ean()
                + "-00003000\r\n" + herbata.ean() + "000002000\r\n");
        differences(issue).andExpect(status().isConflict());
        macroDone(from, fixId);
        report(to).andExpect(jsonPath("$[0].status").value("RECEIVED")).andExpect(jsonPath("$[0].lines", hasSize(3)));
        // W szczegółach MM zostaje ślad: kto i o ile poprawił wydanie.
        read(to, "/movement?noteId=" + issue).andExpect(jsonPath("$.corrections", hasSize(1)))
                .andExpect(jsonPath("$.corrections[0].entered").value(true))
                .andExpect(jsonPath("$.corrections[0].by").isNotEmpty())
                .andExpect(jsonPath("$.corrections[0].lines", hasSize(3)))
                .andExpect(jsonPath("$.corrections[0].lines[1].quantity").value(-3));
        read(from, "/board/counts").andExpect(jsonPath("$.differences").value(0));
        assertThat(pdf(from, "/movement/pdf?noteId=" + issue)).contains("Wydano", "KAWA MIELONA 500G");
        assertThat(pdf(to, "/report/pdf?from=" + today + "&to=" + today)).contains(fromNumber);
    }

    @Test
    void officeCorrectsAndAcceptsOwnCount() throws Exception {
        String issue = issue("10", "4", null);
        Cookie office = worker("{\"TRANSFERS\":\"EDIT\"}");
        String receipt = countAll(office, issue, "10", "2");
        String opened = body(read(to, "/" + receipt).andExpect(jsonPath("$.lines[1].countedQuantity").value(2))
                .andExpect(jsonPath("$.lines[1].orderedQuantity").value(4))
                .andExpect(jsonPath("$.lines[1].changedByName").isEmpty()));
        // Ołówek: ilość magazyniera zostaje obok zmienionej.
        line(to, receipt, opened, 1, "{\"quantity\":4}");
        read(to, "/" + receipt).andExpect(jsonPath("$.lines[1].quantity").value(4))
                .andExpect(jsonPath("$.lines[1].countedQuantity").value(2))
                .andExpect(jsonPath("$.lines[1].changedByName").isNotEmpty());
        // Osoba, która przeliczyła towar, przyjmuje go bez przelogowania.
        send(office, post(url(to, "/" + receipt + "/approve")), "{\"copies\":0}").andExpect(status().isOk());
        macroDone(to, receipt);
        report(from).andExpect(jsonPath("$[0].status").value("RECEIVED"));
        differences(issue).andExpect(status().isConflict());
    }

    @Test
    void personWhoIssuedGoodsCannotCountThem() throws Exception {
        String issue = issue("10", null, null);
        Cookie both = worker("{\"TRANSFERS\":\"EDIT\"}");
        jdbc.update("update transfer_notes set approved_by = (select id from users order by created_at desc limit 1) "
                + "where id = ?::uuid", issue);
        send(both, post(url(to, "/counts")), count(issue, "[" + typed(olej, "10") + "]", "[]"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value(containsString("ta sama osoba")));
    }

    @Test
    void disputeSendsGoodsToRecountWhichConfirmsOrCorrects() throws Exception {
        String issue = issue("10", "4", null);
        Cookie counter = worker("{\"TRANSFERS\":\"VIEW\"}");
        String receipt = countAll(counter, issue, "8", "4");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        // Przed końcem makra nie ma jeszcze czego kwestionować.
        dispute(issue, "Było 10").andExpect(status().isConflict());
        macroDone(to, receipt);
        dispute(issue, " ").andExpect(status().isBadRequest());
        dispute(issue, "Pakowaliśmy 10 butelek").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECOUNT"));
        differences(issue).andExpect(status().isConflict());
        as(counter, get(url(to, "/board"))).andExpect(jsonPath("$.incoming[0].status").value("RECOUNT"))
                .andExpect(jsonPath("$.incoming[0].lines[0].received").value(8));
        board(to).andExpect(jsonPath("$.incoming[0].lines[0].received").value(8));
        as(counter, get(url(to, "/counts"))).andExpect(jsonPath("$[0].recount").value(true))
                .andExpect(jsonPath("$[0].reason").value("Pakowaliśmy 10 butelek"));

        // Znalazły się dwie: do Mercalys idzie sama zmiana.
        String recount = countAll(counter, issue, "10", "4");
        read(to, "/" + recount).andExpect(jsonPath("$.recount").value(true))
                .andExpect(jsonPath("$.lines[0].countedQuantity").value(10))
                .andExpect(jsonPath("$.lines[0].quantity").value(2));
        // Odrzucone na komputerze wraca do liczenia, a przywrócone czeka dalej.
        act(to, recount, "cancel", "{}").andExpect(status().isOk());
        board(from).andExpect(jsonPath("$.outgoing[0].status").value("RECOUNT"));
        act(to, recount, "restore", "{}").andExpect(status().isOk());
        act(to, recount, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(to, recount, "proto")).isEqualTo(olej.ean() + "-00002000\r\n");
        macroDone(to, recount);
        report(from).andExpect(jsonPath("$[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$[0].dispute.outcome").value("CORRECTED"));

        // Druga MM: ponowne liczenie daje to samo, więc zostają poprawki u wydającego.
        String second = issue("5", null, null);
        String short_ = JsonPath.read(body(send(counter, post(url(to, "/counts")),
                count(second, "[" + typed(olej, "4") + "]", "[]"))), "$.receiptId");
        act(to, short_, "approve", "{\"copies\":0}").andExpect(status().isOk());
        macroDone(to, short_);
        dispute(second, "Było 5").andExpect(status().isOk());
        send(counter, post(url(to, "/counts")), count(second, "[" + typed(olej, "4") + "]", "[]"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmed").value(true))
                .andExpect(jsonPath("$.receiptId").isEmpty());
        dispute(second, "Nadal 5").andExpect(status().isConflict());
        differences(second).andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].quantity").value(-1));
    }

    @Test
    void nothingArrivedEndsWithoutFileAndIssuerTakesGoodsBack() throws Exception {
        String issue = issue("10", null, null);
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/counts")), count(issue, "[]", "[]"))),
                "$.receiptId");
        act(to, receipt, "approve", "{\"copies\":1}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"));
        mvc.perform(get(url(to, "/" + receipt + "/export/proto")).cookie(owner)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid", Integer.class,
                to)).isZero();
        differences(issue).andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].quantity").value(-10));
    }

    @Test
    void issuerWithdrawsOnlyWholeNoteBeforeCount() throws Exception {
        String issue = issue("10", "4", null);
        macroDone(from, issue);
        correct(issue, "{\"itm8\":\"" + kawa.itm8() + "\",\"quantity\":3}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("można ją tylko")));
        String all = JsonPath.read(body(correct(issue, "{\"itm8\":\"" + olej.itm8()
                + "\",\"quantity\":0},{\"itm8\":\"" + kawa.itm8() + "\",\"quantity\":0}")), "$.id");
        read(from, "/" + all).andExpect(jsonPath("$.withdrawal").value(true));
        // Drugie „Wycofaj” otwiera ten sam szkic.
        correct(issue, "{\"itm8\":\"" + olej.itm8() + "\",\"quantity\":0},{\"itm8\":\"" + kawa.itm8()
                + "\",\"quantity\":0}").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(all));
        // Szkic wycofania niczego jeszcze nie zmienia; zatwierdzony zabiera MM z listy do przeliczenia.
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));
        act(from, all, "approve", "{\"copies\":0}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        board(to).andExpect(jsonPath("$.incoming[0].status").value("WITHDRAWN"));
        report(to).andExpect(jsonPath("$", hasSize(0)));
        read(to, "/report?from=" + today + "&to=" + today + "&allStatuses=true")
                .andExpect(jsonPath("$[0].status").value("WITHDRAWN"));
        send(owner, post(url(to, "/counts")), count(issue, "[]", "[]")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("wycofał")));

        // MM, której makro jeszcze nie ruszyło, można po prostu anulować; po przeliczeniu już nie.
        String waiting = issue("1", null, null);
        act(from, waiting, "cancel", "{}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        act(from, waiting, "restore", "{}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));
        // Odrzucone przeliczenie wraca do magazyniera.
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/counts")),
                count(waiting, "[" + typed(olej, "1") + "]", "[]"))), "$.receiptId");
        act(to, receipt, "cancel", "{}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void documentsFromReportsConfirmBothSidesWithoutSecondEntry() throws Exception {
        String issue = issue("10", "4", null);
        macroDone(from, issue);
        String receipt = countAll(owner, issue, "10", "4");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        macroDone(to, receipt);
        report(from).andExpect(jsonPath("$[0].status").value("RECEIVED"));

        // Raport wydającego: dokument wskazany dla drugiego sklepu nie wraca tam jako druga czekająca MM.
        document(from, "MM0000120261227", "-50", olej, "10", kawa, "4");
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(from)));
        board(to).andExpect(jsonPath("$.incoming", hasSize(1)))
                .andExpect(jsonPath("$.incoming[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$.incoming[0].number").value("MM0000120261227"));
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

        // „Wyjaśnione” zamyka różnicę bez poprawki, więc tylko Aderon i właściciel.
        send(worker("{\"TRANSFERS\":\"EDIT\"}"), post(url(to, "/explanations")), "{\"noteId\":\"" + issue
                + "\",\"description\":\"Nieważne\"}").andExpect(status().isForbidden());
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
    void transferPointedInDocumentsIsCountedTheSameWay() throws Exception {
        String document = document(from, "MM0000120261227", "-50", olej, "10", kawa, "4");
        send(owner, put("/api/stores/" + from + "/documents/mm/" + document + "/transfer-target"),
                "{\"storeId\":\"" + to + "\"}").andExpect(status().isOk());
        board(to).andExpect(jsonPath("$.incoming", hasSize(1)))
                .andExpect(jsonPath("$.incoming[0].documentId").value(document))
                .andExpect(jsonPath("$.incoming[0].transferId").isNotEmpty())
                .andExpect(jsonPath("$.incoming[0].lines[0].issued").isNotEmpty());
        read(to, "/counts").andExpect(jsonPath("$[0].documentId").value(document));
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/counts")), count(null, "["
                + typed(olej, "10") + "," + typed(kawa, "5") + "]", "[]").replace("\"documentId\":null",
                        "\"documentId\":\"" + document + "\""))), "$.receiptId");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(to, receipt, "proto")).contains(olej.ean() + "-00010000");
        macroDone(to, receipt);
        report(to).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].status").value("DIFFERENCE"));
        waitUntil("select count(*) from document_transfer_targets where target_store_id = ?::uuid and entered_at is "
                + "not null", to);
        send(owner, post(url(from, "/differences")), "{\"documentId\":\"" + document + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines", hasSize(1)))
                .andExpect(jsonPath("$.lines[0].quantity").value(1));
    }

    @Test
    void readyNoteIsMadeAtOnceOnlyForStoreOfSameCompany() throws Exception {
        // Ten sam towar po EAN-ie i ITM8 sumuje się.
        String lines = "\"copies\":0,\"lines\":[{\"code\":\"" + olej.ean() + "\",\"quantity\":2},{\"code\":\""
                + olej.itm8() + "\",\"quantity\":1}]}";
        send(owner, post(url(from, "/issue")), "{" + lines).andExpect(status().isBadRequest());
        String note = JsonPath.read(body(send(owner, post(url(from, "/issue")), "{\"storeId\":\"" + to + "\","
                + lines).andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.fileName").value(containsString("PROTO6_")))), "$.id");
        assertThat(export(from, note, "proto")).isEqualTo(olej.ean() + "000003000\r\n");
        for (String format : new String[] {"pdf", "xlsx", "xml"}) {
            assertThat(export(from, note, format)).isNotBlank();
        }
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));

        // Nieznany kod albo inny NIP: nie powstaje nic, także szkic.
        send(owner, post(url(from, "/issue")), "{\"storeId\":\"" + to + "\",\"copies\":0,\"lines\":[{\"code\":\"123\""
                + ",\"quantity\":2}]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("123")));
        jdbc.update("update stores set nip = '0000000001' where id = ?::uuid", to);
        send(owner, post(url(from, "/issue")), "{\"storeId\":\"" + to + "\"," + lines)
                .andExpect(status().isBadRequest());
        board(from).andExpect(jsonPath("$.drafts", hasSize(0))).andExpect(jsonPath("$.outgoing", hasSize(1)));
        read(from, "/targets").andExpect(jsonPath("$.stores", hasSize(0)));
        // MM, która już czeka, da się przyjąć mimo zmiany NIP-u.
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/counts")),
                count(note, "[" + typed(olej, "3") + "]", "[]"))), "$.receiptId");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
    }

    @Test
    void viewPermissionCountsButDoesNotIssueOrCorrect() throws Exception {
        String issue = issue("10", null, null);
        Cookie counter = worker("{\"TRANSFERS\":\"VIEW\"}");
        send(counter, post(url(to, "/issue")), "{\"storeId\":\"" + from + "\",\"copies\":0,\"lines\":[{\"code\":\""
                + olejTo.itm8() + "\",\"quantity\":1}]}").andExpect(status().isForbidden());
        send(counter, post(url(to, "/disputes")), "{\"noteId\":\"" + issue + "\",\"description\":\"x\"}")
                .andExpect(status().isForbidden());
        for (String category : new String[] {"DOCUMENTS", "DATA_ENTRY", "DELIVERY_INTAKE"}) {
            as(worker("{\"" + category + "\":\"EDIT\"}"), get(url(to, "/board"))).andExpect(status().isForbidden());
        }
        // Cudzy sklep nie widzi MM.
        send(owner, post(url(store(), "/counts")), count(issue, "[]", "[]")).andExpect(status().isNotFound());
        send(owner, post(url(from, "/counts")), count(issue, "[]", "[]")).andExpect(status().isConflict());
    }

    @Test
    void assistantDoesNotReceiveGoods() throws Exception {
        issue("10", null, null);
        ask("{\"note\":\"\",\"direction\":\"receive\",\"store\":\"" + fromNumber + "\",\"items\":[{\"code\":\""
                + olej.ean() + "\",\"quantity\":2}]}").andExpect(jsonPath("$.answer.transferNotes").isEmpty());
        assertThat(jdbc.queryForObject("select count(*) from transfer_notes where store_id = ?::uuid", Integer.class,
                to)).isZero();
    }

    /** Każda nowa MM jest sprawą na czacie sklepu, który ma ją przeliczyć; następny etap to następna sprawa. */
    @Test
    void newNoteIsChatMatterUntilCounted() throws Exception {
        Instant noon = LocalDate.now(StoreTime.ZONE).plusDays(1).atTime(12, 0).atZone(StoreTime.ZONE).toInstant();
        String issue = issue("10", null, null);
        notices.run(UUID.fromString(to), noon);
        notices.run(UUID.fromString(to), noon.plus(Duration.ofMinutes(2)));
        notices.run(UUID.fromString(from), noon);
        assertThat(jdbc.queryForList("select kind || ' ' || url from chat_notices where subject_id = ? "
                + "and sent_at is not null", String.class, issue))
                .containsExactly("TRANSFER_COUNT /zakupy/mm/mm/" + issue);
        assertThat(jdbc.queryForObject("select label from chat_notices where subject_id = ?", String.class, issue))
                .contains(" od ").contains(fromNumber);

        countAll(owner, issue, "10", null);
        // Przeliczenie zgłasza zmianę, więc sklep sprawdza się od razu, bez czekania na następną turę.
        notices.run(UUID.fromString(to), noon.plus(Duration.ofMinutes(3)));
        assertThat(jdbc.queryForList("select kind from chat_notices where subject_id = ? and resolved_at is null",
                String.class, issue)).containsExactly("TRANSFER_ENTER");
        assertThat(jdbc.queryForObject("select u.username from chat_notices n join users u on u.id = n.resolved_by "
                + "where n.subject_id = ? and n.kind = 'TRANSFER_COUNT'", String.class, issue))
                .isEqualTo("wlasciciel");
    }

    @Test
    void remindersGoOnceAfterDayAndThenToManagers() throws Exception {
        String issue = issue("10", null, null);
        jdbc.update("update transfer_notes set approved_at = now() - interval '25 hours' where id = ?::uuid", issue);
        reminders.remind(Instant.now());
        reminders.remind(Instant.now());
        assertThat(reminded(issue)).containsExactly("COUNT 24");
        reminders.remind(Instant.now().plus(Duration.ofHours(24)));
        assertThat(reminded(issue)).containsExactly("COUNT 24", "COUNT 48");

        // Następny etap liczy się od przeliczenia.
        String receipt = countAll(owner, issue, "9", null);
        reminders.remind(Instant.now());
        assertThat(reminded(issue)).hasSize(2);
        reminders.remind(Instant.now().plus(Duration.ofHours(25)));
        assertThat(reminded(issue)).containsExactly("COUNT 24", "COUNT 48", "ENTER 24");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        macroDone(to, receipt);
        waitUntil("select count(*) from transfer_notes where id = ?::uuid and difference_notified_at is not null",
                receipt);
        reminders.remind(Instant.now().plus(Duration.ofHours(25)));
        assertThat(reminded(issue)).contains("DIFFERENCE 24");
    }

    /** „Wprowadzone ręcznie”: przeliczone przyjęcie i MM z makrem, które nie ruszyło. */
    @Test
    void managerMarksNoteEnteredByHandInsteadOfMacro() throws Exception {
        String issue = issue("10", "4", null);
        Cookie office = worker("{\"TRANSFERS\":\"EDIT\"}");
        act(from, issue, "entered", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.enteredAt").isNotEmpty());
        // Czekające makro jest anulowane, więc towar nie wejdzie drugi raz; pliki zostają.
        assertThat(jobs(from, "CANCELLED")).isEqualTo(1);
        assertThat(jobs(from, "QUEUED") + jobs(from, "OFFERED")).isZero();
        assertThat(waitingFiles(from)).isZero();
        board(from).andExpect(jsonPath("$.outgoing[0].issue.manual").value(true));
        act(from, issue, "entered", "{}").andExpect(status().isConflict());
        send(owner, delete(url(from, "/" + issue + "/entered")), "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));
        assertThat(waitingFiles(from)).isEqualTo(1);
        act(from, issue, "retry", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"));

        // Bez przeliczenia i bez dokumentu przyjęcia nic się nie da potwierdzić.
        send(owner, post(url(to, "/confirmations")), "{\"noteId\":\"" + issue + "\",\"description\":\"Było\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value(containsString("przeliczyć")));
        String receipt = countAll(owner, issue, "10", "3");
        send(office, post(url(to, "/" + receipt + "/entered")), "{}").andExpect(status().isForbidden());
        act(to, receipt, "entered", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"));
        assertThat(jobs(to, "QUEUED") + jobs(to, "OFFERED")).isZero();
        report(from).andExpect(jsonPath("$[0].status").value("DIFFERENCE"))
                .andExpect(jsonPath("$[0].receipts[0].manual").value(true));
        mvc.perform(get(url(to, "/" + receipt + "/export/proto")).cookie(owner)).andExpect(status().isConflict());
        assertThat(export(to, receipt, "xlsx")).startsWith("PK");
        // Cofnięte wraca do „Przyjmij MM” z tymi samymi ilościami.
        send(owner, delete(url(to, "/" + receipt + "/entered")), "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.lines[1].quantity").value(3));
        board(to).andExpect(jsonPath("$.incoming[0].status").value("COUNTED"));
        act(to, receipt, "entered", "{}").andExpect(status().isOk());

        // Raport dopina swój dokument, a wtedy cofnąć już nie można.
        String document = document(to, "MM0000920261229", "45", olejTo, "-10", kawaTo, "-3");
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(to)));
        read(to, "/" + receipt).andExpect(jsonPath("$.documentId").value(document));
        send(owner, delete(url(to, "/" + receipt + "/entered")), "{}").andExpect(status().isConflict());
    }

    @Test
    void undoIsRefusedAfterIssuerCorrectedDifference() throws Exception {
        String issue = issue("10", null, null);
        String receipt = countAll(owner, issue, "8", null);
        act(to, receipt, "entered", "{}").andExpect(status().isOk());
        String fix = JsonPath.read(body(differences(issue)), "$.id");
        send(owner, delete(url(to, "/" + receipt + "/entered")), "{}").andExpect(status().isConflict());
        act(from, fix, "approve", "{\"copies\":0}").andExpect(status().isOk());
        act(from, fix, "entered", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"));
        report(from).andExpect(jsonPath("$[0].status").value("RECEIVED"));
        send(owner, delete(url(to, "/" + receipt + "/entered")), "{}").andExpect(status().isConflict());
    }

    /** MM przyjęta w Mercalys, zanim ktoś ją wystawił w aplikacji. */
    @Test
    void waitingNoteIsClosedWithReceiptDocumentWithoutCount() throws Exception {
        String issue = issue("10", "4", "3");
        String other = document(to, "MM0000120261220", "5", herbataTo, "-1");
        String receipt = document(to, "MM0000220261220", "45", olejTo, "-10", kawaTo, "-3", herbataTo, "-2");
        String found = body(read(to, "/confirmations/documents?noteId=" + issue).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(receipt)).andExpect(jsonPath("$[0].common").value(2))
                .andExpect(jsonPath("$[0].same").value(false)));
        assertThat(found).contains(other);
        String request = "{\"noteId\":\"" + issue + "\",\"receiptDocumentId\":\"" + receipt + "\"}";
        send(worker("{\"TRANSFERS\":\"EDIT\"}"), post(url(to, "/confirmations")), request)
                .andExpect(status().isForbidden());
        String movement = body(send(owner, post(url(to, "/confirmations")), request).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DIFFERENCE"))
                .andExpect(jsonPath("$.receipts[0].number").value("MM0000220261220"))
                .andExpect(jsonPath("$.receipts[0].manual").value(true))
                .andExpect(jsonPath("$.receipts[0].countedBy").isEmpty())
                .andExpect(jsonPath("$.lines[0].received").value(10))
                .andExpect(jsonPath("$.lines[1].received").value(3))
                .andExpect(jsonPath("$.lines[2].received").value(0))
                .andExpect(jsonPath("$.lines[3].received").value(2)));
        assertThat(jobs(to, "QUEUED") + jobs(to, "OFFERED")).isZero();
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        send(owner, post(url(to, "/confirmations")), request).andExpect(status().isConflict());

        // Cofnięcie oddaje MM do liczenia, a przywrócenie znów ją zamyka tym samym dokumentem.
        String confirmation = JsonPath.read(movement, "$.receipts[0].id");
        send(owner, delete(url(to, "/" + confirmation + "/entered")), "{}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));
        act(to, confirmation, "restore", "{}").andExpect(status().isOk());
        report(to).andExpect(jsonPath("$[0].status").value("DIFFERENCE"));
    }

    @Test
    void sameDocumentStopsSecondEntryUntilPersonDecides() throws Exception {
        String old = document(from, "MM0000120261201", "-50", olej, "10", kawa, "4");
        String request = "{\"storeId\":\"" + to + "\",\"copies\":0,\"lines\":[{\"code\":\"" + olej.ean()
                + "\",\"quantity\":10},{\"code\":\"" + kawa.ean() + "\",\"quantity\":4}]";
        send(owner, post(url(from, "/issue")), request + "}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.existing", hasSize(1))).andExpect(jsonPath("$.existing[0].id").value(old))
                .andExpect(jsonPath("$.existing[0].number").value("MM0000120261201"));
        board(from).andExpect(jsonPath("$.outgoing", hasSize(0)));

        // „To ta sama”: bez pliku i makra, a drugi sklep ma ją do przeliczenia.
        String note = JsonPath.read(body(send(owner, post(url(from, "/issue")), request + ",\"documentId\":\"" + old
                + "\"}").andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.documentNumber").value("MM0000120261201"))
                .andExpect(jsonPath("$.documentChosen").value(true))), "$.id");
        assertThat(jobs(from, "QUEUED") + jobs(from, "OFFERED")).isZero();
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].noteId").value(note));
        // Dokument ma już swoją MM, więc następna taka sama jest nowa.
        String second = JsonPath.read(body(send(owner, post(url(from, "/issue")), request + "}")
                .andExpect(jsonPath("$.status").value("WAITING"))), "$.id");
        act(from, second, "cancel", "{}").andExpect(status().isOk());

        send(owner, delete(url(from, "/" + note + "/entered")), "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        send(owner, post(url(from, "/issue")), request + ",\"separate\":true}")
                .andExpect(jsonPath("$.status").value("WAITING"));
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void noteIssuedInMercalysWaitsForStoreFromPerson() throws Exception {
        String document = document(from, "MM0000520261229", "-50", olej, "10", kawa, "4");
        document(to, "MM0000620261229", "50", olejTo, "-10", kawaTo, "-4");
        read(from, "/board/counts").andExpect(jsonPath("$.unassigned").value(1));
        read(to, "/board/counts").andExpect(jsonPath("$.unassigned").value(0));
        read(from, "/unassigned").andExpect(jsonPath("$.documents", hasSize(1)))
                .andExpect(jsonPath("$.documents[0].lines", hasSize(2)))
                .andExpect(jsonPath("$.documents[0].suggestedStoreId").value(to))
                .andExpect(jsonPath("$.documents[0].suggestedNumber").value("MM0000620261229"));

        String path = "/unassigned/" + document;
        // Bez drugiego sklepu zostaje tylko ruch wewnątrz sklepu: z opisem i u kierownika.
        String reason = "{\"description\":\"Gratisy na regał\"}";
        send(owner, post(url(from, path + "/dismissal")), "{}").andExpect(status().isBadRequest());
        send(worker("{\"TRANSFERS\":\"EDIT\"}"), post(url(to, path + "/dismissal")), reason)
                .andExpect(status().isForbidden());
        send(owner, post(url(from, path + "/dismissal")), reason).andExpect(status().isOk());
        read(from, "/unassigned").andExpect(jsonPath("$.documents", hasSize(0)))
                .andExpect(jsonPath("$.dismissed[0].dismissedNote").value("Gratisy na regał"))
                .andExpect(jsonPath("$.dismissed[0].dismissedBy").isNotEmpty());
        send(owner, post(url(from, path + "/store")), "{\"storeId\":\"" + to + "\"}").andExpect(status().isConflict());
        send(owner, delete(url(from, path + "/dismissal")), "{}").andExpect(status().isOk());

        send(owner, post(url(from, path + "/store")), "{\"storeId\":\"" + store() + "\"}")
                .andExpect(status().isBadRequest());
        send(owner, post(url(from, path + "/store")), "{\"storeId\":\"" + to + "\"}").andExpect(status().isOk());
        read(from, "/unassigned").andExpect(jsonPath("$.documents", hasSize(0)));
        read(to, "/counts").andExpect(jsonPath("$[0].documentId").value(document));
        send(owner, delete(url(from, path + "/store")), "{}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        read(from, "/unassigned").andExpect(jsonPath("$.documents", hasSize(1)));
    }

    /** Przyjęcie zrobione w Mercalys przed wydaniem: sklep wskazuje osoba, a późniejsze wydanie dołącza „To ta MM”. */
    @Test
    void receiptMadeBeforeIssueIsLinkedWhenIssueAppears() throws Exception {
        String document = document(to, "MM0000620261229", "50", olejTo, "-10", kawaTo, "-4");
        String receipt = receiptFrom(document);
        read(to, "/unassigned").andExpect(jsonPath("$.receipts", hasSize(0)));
        for (String store : List.of(from, to)) {
            read(store, "/board/counts").andExpect(jsonPath("$.unpaired").value(1))
                    .andExpect(jsonPath("$.unassignedReceipts").value(0));
        }
        board(from).andExpect(jsonPath("$.outgoing[0].status").value("UNISSUED"));
        read(from, "/pairs?receiptId=" + receipt).andExpect(jsonPath("$", hasSize(0)));
        // Wyjaśnienie nie zastąpi właściciela towaru.
        send(owner, post(url(from, "/explanations")), "{\"receiptId\":\"" + receipt + "\",\"description\":\"Było\"}")
                .andExpect(status().isConflict());

        String issued = document(from, "MM0000520261229", "-45", olej, "10", kawa, "3");
        read(to, "/pairs?receiptId=" + receipt).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].documentId").value(issued)).andExpect(jsonPath("$[0].common").value(2))
                .andExpect(jsonPath("$[0].same").value(false));
        String link = "{\"receiptId\":\"" + receipt + "\",\"documentId\":\"" + issued + "\"}";
        send(worker("{\"TRANSFERS\":\"VIEW\"}"), post(url(to, "/pairs")), link).andExpect(status().isForbidden());
        send(owner, post(url(to, "/pairs")), link).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DIFFERENCE"))
                .andExpect(jsonPath("$.lines", hasSize(2)))
                .andExpect(jsonPath("$.lines[1].difference").value(1))
                .andExpect(jsonPath("$.receipts[0].linkedAt").isNotEmpty());
        send(owner, post(url(to, "/pairs")), link).andExpect(status().isNotFound());
        assertThat(jobs(to, "QUEUED") + jobs(to, "OFFERED") + jobs(from, "QUEUED") + jobs(from, "OFFERED")).isZero();
        read(from, "/unassigned").andExpect(jsonPath("$.documents", hasSize(0)));
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        read(to, "/board/counts").andExpect(jsonPath("$.unpaired").value(0));
        send(owner, delete(url(to, "/unassigned/" + document + "/sender")), "{}").andExpect(status().isConflict());

        // Cofnięcie rozdziela obie strony i zdejmuje sklep wskazany razem z połączeniem.
        send(owner, delete(url(from, "/pairs/" + receipt)), "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNISSUED"));
        read(from, "/unassigned").andExpect(jsonPath("$.documents", hasSize(1)));
        send(owner, delete(url(to, "/unassigned/" + document + "/sender")), "{}").andExpect(status().isOk());
        read(to, "/unassigned").andExpect(jsonPath("$.receipts", hasSize(1)));
        read(from, "/board/counts").andExpect(jsonPath("$.unpaired").value(0));
    }

    @Test
    void receiptWithoutIssueIsCorrectedOnlyWhole() throws Exception {
        String receipt = receiptFrom(document(to, "MM0000620261229", "50", olejTo, "-10", kawaTo, "-4"));
        send(owner, post(url(from, "/pairs/" + receipt + "/correction")), "{}").andExpect(status().isConflict());
        String draft = body(send(owner, post(url(to, "/pairs/" + receipt + "/correction")), "{}")
                .andExpect(jsonPath("$.receiptCorrection").value(true)).andExpect(jsonPath("$.lines", hasSize(2)))
                .andExpect(jsonPath("$.lines[0].quantity").value(10)));
        String correction = JsonPath.read(draft, "$.id");
        send(owner, post(url(to, "/pairs/" + receipt + "/correction")), "{}")
                .andExpect(jsonPath("$.id").value(correction));
        line(to, correction, draft, 0, "{\"quantity\":7}");
        act(to, correction, "approve", "{\"copies\":0}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("w całości")));
        line(to, correction, draft, 0, "{\"quantity\":10}");
        act(to, correction, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(to, correction, "proto")).contains(olej.ean() + "000010000", kawa.ean() + "000004000");
        read(to, "/movement?receiptId=" + receipt).andExpect(jsonPath("$.status").value("UNISSUED"))
                .andExpect(jsonPath("$.correctionId").value(correction));
        read(from, "/board/counts").andExpect(jsonPath("$.unpaired").value(0));
        send(owner, post(url(from, "/pairs/" + receipt + "/issue")), "{}").andExpect(status().isConflict());
        macroDone(to, correction);
        read(from, "/movement?receiptId=" + receipt).andExpect(jsonPath("$.status").value("WITHDRAWN"))
                .andExpect(jsonPath("$.corrections", hasSize(1)));

        // Dokument korekty z raportu to nie jest nowe wydanie do wskazania.
        document(to, "MM0000720261229", "-50", olejTo, "10", kawaTo, "4");
        read(to, "/unassigned").andExpect(jsonPath("$.documents", hasSize(0)));
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(to)));
        read(to, "/unassigned").andExpect(jsonPath("$.documents", hasSize(0)));
        assertThat(pdf(to, "/movement/pdf?receiptId=" + receipt)).contains("skorygowane");
    }

    /** Sklep, który wydał towar bez MM, dorabia ją do przyjęcia; nikt nie liczy towaru drugi raz. */
    @Test
    void missingIssueIsMadeFromReceipt() throws Exception {
        String receipt = receiptFrom(document(to, "MM0000620261229", "50", olejTo, "-10", kawaTo, "-4"));
        send(owner, post(url(to, "/pairs/" + receipt + "/issue")), "{}").andExpect(status().isConflict());
        String issue = JsonPath.read(body(send(owner, post(url(from, "/pairs/" + receipt + "/issue")), "{}")
                .andExpect(jsonPath("$.targetStoreId").value(to))
                .andExpect(jsonPath("$.lines[0].itm8").value(olej.itm8()))
                .andExpect(jsonPath("$.lines[1].itm8").value(kawa.itm8()))), "$.id");
        send(owner, put(url(from, "/" + issue + "/target")), "{\"storeId\":\"" + store() + "\"}")
                .andExpect(status().isConflict());
        act(from, issue, "approve", "{\"copies\":0}").andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        board(from).andExpect(jsonPath("$.outgoing", hasSize(1)))
                .andExpect(jsonPath("$.outgoing[0].noteId").value(issue))
                .andExpect(jsonPath("$.outgoing[0].status").value("RECEIVED"));
        // Połączonej MM nie anuluje się bez rozdzielenia.
        act(from, issue, "cancel", "{}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("cofnij połączenie")));
        send(owner, delete(url(from, "/pairs/" + receipt)), "{}").andExpect(status().isOk());
        act(from, issue, "cancel", "{}").andExpect(status().isOk());
        read(from, "/board/counts").andExpect(jsonPath("$.unpaired").value(1));
    }

    /** Magazynier przeliczył MM, którą sklep przyjął już wcześniej prosto w Mercalys. */
    @Test
    void acceptingGoodsAlreadyReceivedAsksInsteadOfEnteringTwice() throws Exception {
        String receipt = receiptFrom(document(to, "MM0000620261229", "50", olejTo, "-10", kawaTo, "-4"));
        String issue = issue("10", "4", null);
        read(to, "/pairs?noteId=" + issue).andExpect(jsonPath("$[0].receiptId").value(receipt))
                .andExpect(jsonPath("$[0].same").value(true));
        String counted = countAll(owner, issue, "10", "4");
        act(to, counted, "approve", "{\"copies\":0}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.existing[0].id").value(receipt));
        act(to, counted, "approve", "{\"copies\":0,\"documentId\":\"" + receipt + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(receipt));
        assertThat(jobs(to, "QUEUED") + jobs(to, "OFFERED")).isZero();
        report(to).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].status").value("RECEIVED"));
        read(to, "/board/counts").andExpect(jsonPath("$.unpaired").value(0)).andExpect(jsonPath("$.toEnter").value(0));
    }

    @Test
    void notesWithoutPairAreRemindedEveryWeek() throws Exception {
        String document = document(to, "MM0000620261229", "50", olejTo, "-10");
        reminders.remind(Instant.now().plus(Duration.ofHours(25)));
        reminders.remind(Instant.now().plus(Duration.ofHours(49)));
        assertThat(reminded(document)).containsExactly("STORE 24", "STORE 48");
        String receipt = receiptFrom(document);
        for (int hours : new int[] {25, 49, 50, 49 + 7 * 24, 49 + 21 * 24}) {
            reminders.remind(Instant.now().plus(Duration.ofHours(hours)));
        }
        assertThat(reminded(receipt)).containsExactly("PAIR 24", "PAIR 48", "PAIR 216", "PAIR 552");
        assertThat(reminded(document)).hasSize(2);
    }

    /** Przyjęcie z Mercalys, przy którym osoba wskazała sklep {@code from}; zwraca przyjęcie z aplikacji. */
    private String receiptFrom(String document) throws Exception {
        read(to, "/unassigned").andExpect(jsonPath("$.receipts[0].id").value(document))
                .andExpect(jsonPath("$.receipts[0].lines[0].quantity").value(10));
        read(to, "/board/counts").andExpect(jsonPath("$.unassignedReceipts").value(1));
        return JsonPath.read(body(send(owner, post(url(to, "/unassigned/" + document + "/sender")), "{\"storeId\":\""
                + from + "\"}").andExpect(jsonPath("$.status").value("UNISSUED"))), "$.receiptId");
    }

    /** Kod wagi jest w każdym sklepie innym towarem: podobna nazwa nie wystarcza, decyduje osoba. */
    @Test
    void storeCodeOfOtherArticleIsNeverTakenWithoutSameName() throws Exception {
        String code = storeEan();
        ser = product(from, code, "SZYNKA WIEJSKA KG");
        Item babuni = product(to, code, "SZYNKA BABUNI KG");
        String issue = issue("10", null, "3");
        String receipt = JsonPath.read(body(send(worker("{\"TRANSFERS\":\"VIEW\"}"), post(url(to, "/counts")),
                count(issue, "[" + typed(olej, "10") + "," + typed(ser, "3") + "]", "[]"))), "$.receiptId");
        String draft = body(read(to, "/" + receipt).andExpect(jsonPath("$.lines[0].itm8").value(olejTo.itm8()))
                .andExpect(jsonPath("$.lines[1].itm8").isEmpty())
                .andExpect(jsonPath("$.lines[1].readName").value("SZYNKA WIEJSKA KG"))
                .andExpect(jsonPath("$.lines[1].candidates[0].itm8").value(babuni.itm8())));
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isConflict());

        Item wiejska = product(to, storeEan(), "Wiejska szynka kg");
        line(to, receipt, draft, 1, "{\"code\":\"" + wiejska.itm8() + "\"}");
        act(to, receipt, "approve", "{\"copies\":0}").andExpect(status().isOk());
        assertThat(export(to, receipt, "proto")).contains(wiejska.ean()).doesNotContain(code);

        // Ten sam towar pod innym kodem wagi: te same słowa w nazwie wystarczą.
        String next = issue("1", null, "2");
        String second = JsonPath.read(body(send(owner, post(url(to, "/counts")),
                count(next, "[" + typed(olej, "1") + "," + typed(ser, "2") + "]", "[]"))), "$.receiptId");
        read(to, "/" + second).andExpect(jsonPath("$.lines[1].itm8").value(wiejska.itm8()));
    }

    /** Warzywa mają krótkie kody: ten sam kod i nazwa wystarczą, sam kod nie. */
    @Test
    void shortCodeWithSameNameIsRecognized() throws Exception {
        String code = "%06d".formatted(ThreadLocalRandom.current().nextInt(210_000, 999_999));
        ser = product(from, "0000000" + code, "PIECZARKI LUZ");
        Item pieczarki = product(to, "0000000" + code, "PIECZARKI LUZ");
        // Podobnych nazw jest w kartotece więcej, niż mieści wyszukiwanie.
        for (int i = 0; i < 25; i++) {
            product(to, ean(), "PIECZARKA MARYNOWANA " + i + "G");
        }
        String issue = issue("10", null, "45");
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/counts")),
                count(issue, "[" + typed(olej, "10") + "," + typed(ser, "45") + "]", "[]"))), "$.receiptId");
        read(to, "/" + receipt).andExpect(jsonPath("$.lines[1].itm8").value(pieczarki.itm8()));

        jdbc.update("update products set name = 'KAPUSTA PEKINSKA' where store_id = ?::uuid and itm8 = ?", to,
                pieczarki.itm8());
        String next = issue("1", null, "2");
        String second = JsonPath.read(body(send(owner, post(url(to, "/counts")),
                count(next, "[" + typed(olej, "1") + "," + typed(ser, "2") + "]", "[]"))), "$.receiptId");
        read(to, "/" + second).andExpect(jsonPath("$.lines[1].itm8").isEmpty());
    }

    /** Mercalys zapisuje ilość z dwoma miejscami: różnica w gramach nie jest różnicą, a większa zostaje. */
    @Test
    void roundingInMercalysIsNotDifference() throws Exception {
        String issue = issue("2.837", "1.462", null);
        String document = document(to, "MM0000820261229", "20", olejTo, "-2.84", kawaTo, "-1.46");
        read(to, "/confirmations/documents?noteId=" + issue).andExpect(jsonPath("$[0].same").value(true));
        send(owner, post(url(to, "/confirmations")), "{\"noteId\":\"" + issue + "\",\"receiptDocumentId\":\""
                + document + "\"}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.lines[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$.lines[0].difference").value(0));
        differences(issue).andExpect(status().isConflict());

        String next = issue("2.837", "1.462", null);
        String other = document(to, "MM0000920261229", "20", olejTo, "-2.84", kawaTo, "-1.4");
        send(owner, post(url(to, "/confirmations")), "{\"noteId\":\"" + next + "\",\"receiptDocumentId\":\""
                + other + "\"}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DIFFERENCE"));
        String fix = JsonPath.read(body(differences(next).andExpect(jsonPath("$.lines", hasSize(1)))
                .andExpect(jsonPath("$.lines[0].quantity").value(-0.06))), "$.id");
        act(from, fix, "approve", "{\"copies\":0}").andExpect(status().isOk());
        macroDone(from, fix);
        read(from, "/movement?noteId=" + next).andExpect(jsonPath("$.status").value("RECEIVED"));
    }

    /** MM z wagą do grama, wystawiona już w Mercalys, nie wchodzi drugi raz. */
    @Test
    void roundedDocumentIsTheSameNote() throws Exception {
        document(from, "MM0000920261228", "-20", olej, "2.84", kawa, "1.46");
        String user = jdbc.queryForObject("select id::text from users where username = 'wlasciciel'", String.class);
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into transfer_notes (id, store_id, kind, created_by, created_at) values (?::uuid, ?::uuid, "
                + "'ISSUE', ?::uuid, now())", id, from, user);
        send(owner, post(url(from, "/" + id + "/lines")), "{\"items\":[{\"code\":\"" + olej.ean()
                + "\",\"quantity\":2.837},{\"code\":\"" + kawa.ean() + "\",\"quantity\":1.462}]}")
                .andExpect(status().isOk());
        send(owner, put(url(from, "/" + id + "/target")), "{\"storeId\":\"" + to + "\"}").andExpect(status().isOk());
        act(from, id, "approve", "{\"copies\":0}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.existing[0].number").value("MM0000920261228"));
    }

    /** Wskazany dokument ma pod tym samym kodem wagi inny towar, a zaległa MM nie bierze ITM8 drugiego sklepu. */
    @Test
    void confirmationWithoutCountDoesNotMixStoreCodes() throws Exception {
        String code = storeEan();
        ser = product(from, code, "SZYNKA WIEJSKA KG");
        Item babuni = product(to, code, "SZYNKA BABUNI KG");
        String issue = issue("10", null, "3");
        String document = document(to, "MM0000720261229", "50", olejTo, "-10", babuni, "-3");
        String request = "{\"noteId\":\"" + issue + "\",\"receiptDocumentId\":\"" + document + "\"}";
        send(owner, post(url(to, "/confirmations")), request).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DIFFERENCE"))
                .andExpect(jsonPath("$.lines[0].received").value(10))
                .andExpect(jsonPath("$.lines[1].received").value(0))
                .andExpect(jsonPath("$.lines[2].itm8").value(babuni.itm8()))
                .andExpect(jsonPath("$.lines[2].received").value(3));

        String overdue = issue("1", null, "2");
        jdbc.update("update transfer_notes set approved_at = now() - interval '20 days' where id = ?::uuid", overdue);
        String receipt = JsonPath.read(body(send(owner, post(url(to, "/confirmations")), "{\"noteId\":\"" + overdue
                + "\",\"description\":\"Przyjęta w listopadzie\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.lines[1].received").value(2))), "$.receipts[0].id");
        read(to, "/" + receipt).andExpect(jsonPath("$.lines[1].itm8").isEmpty())
                .andExpect(jsonPath("$.lines[1].readName").value("SZYNKA WIEJSKA KG"));
        assertThat(pdf(to, "/" + receipt + "/export/pdf")).contains("SZYNKA WIEJSKA KG", "Nie ma w kartotece");
        assertThat(export(to, receipt, "xlsx")).startsWith("PK");
    }

    /** „Usuń z listy”: nikt nie liczy ani nie dostaje przypomnień, a przywrócona czeka jak wcześniej. */
    @Test
    void managerRemovesWaitingNoteFromListAndRestoresIt() throws Exception {
        String issue = issue("10", "4", null);
        String request = "{\"noteId\":\"" + issue + "\"}";
        send(worker("{\"TRANSFERS\":\"EDIT\"}"), post(url(to, "/dismissals")), request)
                .andExpect(status().isForbidden());
        send(owner, post(url(from, "/dismissals")), request).andExpect(status().isConflict());
        send(owner, post(url(to, "/dismissals")), request).andExpect(status().isOk())
                .andExpect(jsonPath("$.dismissal.by").isNotEmpty());
        send(owner, post(url(to, "/dismissals")), request).andExpect(status().isOk());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        read(to, "/board/counts").andExpect(jsonPath("$.toCount").value(0));
        board(to).andExpect(jsonPath("$.incoming[0].dismissal").isNotEmpty());
        board(from).andExpect(jsonPath("$.outgoing[0].dismissal").isNotEmpty());
        reminders.remind(Instant.now().plus(Duration.ofHours(49)));
        assertThat(reminded(issue)).isEmpty();
        send(owner, post(url(to, "/counts")), count(issue, "[" + typed(olej, "10") + "]", "[]"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value(containsString("przywróć")));

        send(owner, delete(url(to, "/dismissals") + "?noteId=" + issue), "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.dismissal").isEmpty());
        read(to, "/counts").andExpect(jsonPath("$", hasSize(1)));
        countAll(owner, issue, "10", "4");
        send(owner, post(url(to, "/dismissals")), request).andExpect(status().isConflict());
    }

    /** MM sprzed kontroli ilości: bez liczenia i przypomnień, zamyka ją kierownik. */
    @Test
    void overdueNoteNeedsNoCount() throws Exception {
        String issue = issue("10", "4", null);
        jdbc.update("update transfer_notes set approved_at = now() - interval '20 days' where id = ?::uuid", issue);
        read(to, "/counts").andExpect(jsonPath("$", hasSize(0)));
        read(to, "/board/counts").andExpect(jsonPath("$.toCount").value(0));
        board(to).andExpect(jsonPath("$.incoming[0].legacy").value(true))
                .andExpect(jsonPath("$.incoming[0].lines[0].issued").value(10));
        reminders.remind(Instant.now());
        assertThat(reminded(issue)).isEmpty();

        String request = "{\"noteId\":\"" + issue + "\",\"description\":";
        send(owner, post(url(to, "/confirmations")), request + "\" \"}").andExpect(status().isBadRequest());
        String movement = body(send(owner, post(url(to, "/confirmations")), request + "\"Przyjęta w listopadzie\"}")
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.receipts[0].note").value("Przyjęta w listopadzie")));
        send(owner, delete(url(to, "/" + JsonPath.read(movement, "$.receipts[0].id") + "/entered")), "{}")
                .andExpect(status().isOk());
        board(to).andExpect(jsonPath("$.incoming[0].status").value("WAITING"))
                .andExpect(jsonPath("$.incoming[0].legacy").value(true));
    }

    private int waitingFiles(String store) {
        return jdbc.queryForObject("select count(*) from store_file_queue where store_id = ?::uuid and saved_at is null "
                + "and removed_at is null", Integer.class, store);
    }

    private int jobs(String store, String status) {
        return jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid and status = ?",
                Integer.class, store, status);
    }

    private List<String> reminded(String note) {
        return jdbc.queryForList("select stage || ' ' || hours from transfer_reminders where subject_id = ?::uuid "
                + "order by sent_at", String.class, note);
    }

    /** Zatwierdzone liczenie oleju i kawy (puste = nie ma na MM); zwraca przyjęcie czekające na komputer. */
    private String countAll(Cookie who, String issue, String oil, String coffee) throws Exception {
        return JsonPath.read(body(send(who, post(url(to, "/counts")), count(issue, "[" + typed(olej, oil)
                + (coffee == null ? "" : "," + typed(kawa, coffee)) + "]", "[]"))), "$.receiptId");
    }

    private static String count(String note, String lines, String extras) {
        return "{\"noteId\":" + (note == null ? null : "\"" + note + "\"") + ",\"documentId\":null,\"lines\":" + lines
                + ",\"extras\":" + extras + "}";
    }

    private static String typed(Item item, String quantity) {
        return "{\"key\":\"" + item.itm8() + "\",\"quantity\":" + quantity + "}";
    }

    private ResultActions differences(String issue) throws Exception {
        return send(owner, post(url(from, "/differences")), "{\"noteId\":\"" + issue + "\"}");
    }

    private ResultActions dispute(String issue, String description) throws Exception {
        return send(owner, post(url(from, "/disputes")), "{\"noteId\":\"" + issue + "\",\"description\":\""
                + description + "\"}");
    }

    private ResultActions correct(String issue, String lines) throws Exception {
        return send(owner, post(url(from, "/corrections")), "{\"noteId\":\"" + issue + "\",\"lines\":[" + lines
                + "]}");
    }

    private ResultActions board(String store) throws Exception {
        return read(store, "/board");
    }

    private ResultActions as(Cookie who, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.cookie(who));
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
        return ean("590");
    }

    /** Kod wagi albo sklepu. */
    private static String storeEan() {
        return ean("240");
    }

    private static String ean(String prefix) {
        String digits = prefix + "%09d".formatted(ThreadLocalRandom.current().nextLong(1_000_000_000L));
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
