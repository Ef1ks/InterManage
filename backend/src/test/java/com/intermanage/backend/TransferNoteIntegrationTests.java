package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.transfernote.component.OrderFormReader;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * MM z asystenta: skan formularza trafia do właściwego zamówienia, towar dopisany długopisem czeka na wybór, MM
 * realizuje zamówienie, a po raporcie dokumentów podpina się do niego; wycofanie nigdy nie zdejmuje więcej, niż było.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class TransferNoteIntegrationTests {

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

    @MockitoBean
    AssistantModel model;

    @MockitoBean
    OrderFormReader reader;

    private Cookie owner;
    private String supplier;
    private String shop;
    private String shopNumber;
    private Item kabanosy;
    private Item pasztet;
    private Item salatka;
    private String orderId;
    private final String today = LocalDate.now(ZoneId.of("Europe/Warsaw")).toString();

    private record Item(String id, String itm8, String ean) {
    }

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        supplier = store();
        shop = store();
        shopNumber = jdbc.queryForObject("select number from stores where id = ?::uuid", String.class, shop);
        jdbc.update("""
                insert into store_partners (store_id, partner_store_id, invited_at, accepted_at)
                values (?::uuid, ?::uuid, now(), now())""", supplier, shop);
        sameNip(supplier, shop);
        kabanosy = product("KABANOSY 1KG", "kg", "20.00");
        pasztet = product("PASZTET 200G", "szt.", "4.50");
        salatka = product("SAŁATKA JARZYNOWA", "kg", "9.00");
        product("SALATKA GRECKA", "kg", "11.00");
        orderId = order();
        when(model.configured()).thenReturn(true);
    }

    @Test
    void scannedFormBecomesNoteOfItsOrderAndCanBeWithdrawn() throws Exception {
        // Model pomylił znak w numerze, kabanosy skorygowano długopisem, pasztetu nie wpisano, sałatkę dopisano.
        String misread = orderId.substring(0, 35) + (orderId.endsWith("0") ? "1" : "0");
        scan(new OrderFormReader.Form(misread, shopNumber + " Sklep", null, List.of(
                line("KABANOSY 1KG", kabanosy.ean(), "1.25", "1.4", false),
                line("PASZTET 200G", pasztet.ean(), "2", null, false),
                line("sałatka jarz.", null, null, "0.8", true))));
        String reply = ask("read_order_forms", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.question.documents", hasSize(1)))
                .andExpect(jsonPath("$.question.photos", hasSize(0)))
                .andExpect(jsonPath("$.answer.transferNotes.notes", hasSize(1)))
                .andExpect(jsonPath("$.answer.transferNotes.list").value(false))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].order.id").value(orderId))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].targetStoreId").value(shop))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].warnings", hasSize(0)))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[0].quantity").value(1.4))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[1].quantity").isEmpty())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[2].source").value("HANDWRITTEN"))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[2].itm8").isEmpty())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[2].candidates[0].itm8")
                        .value(salatka.itm8()))
                .andReturn().getResponse().getContentAsString();
        String note = JsonPath.read(reply, "$.answer.transferNotes.notes[0].id");
        String handwritten = JsonPath.read(reply, "$.answer.transferNotes.notes[0].lines[2].id");

        // Bez wybranego artykułu MM nie powstanie.
        act(note, "approve", "{\"copies\":1}").andExpect(status().isConflict());
        send(owner, put(url("/" + note + "/lines/" + handwritten)), "{\"code\":\"" + salatka.ean() + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines[2].name").value("SAŁATKA JARZYNOWA"));
        mvc.perform(get(url("/" + note + "/export/xml")).cookie(owner)).andExpect(status().isConflict());

        act(note, "approve", "{\"copies\":2}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING")).andExpect(jsonPath("$.failure").isEmpty())
                .andExpect(jsonPath("$.orderMessage").isEmpty())
                .andExpect(jsonPath("$.order.fulfilled").value(true));
        act(note, "approve", "{\"copies\":2}").andExpect(status().isConflict());
        assertThat(export(note, "proto")).isEqualTo(kabanosy.ean() + "000001400\r\n" + salatka.ean()
                + "000000800\r\n");
        assertThat(export(note, "xml")).contains(kabanosy.ean(), salatka.ean(), "KABANOSY 1KG", shopNumber);
        assertThat(export(note, "xlsx")).startsWith("PK");
        assertThat(jdbc.queryForObject("""
                select string_agg(i.quantity::text, ',' order by p.name) from deli_order_items i
                join products p on p.id = i.product_id where i.order_id = ?::uuid""", String.class, orderId))
                .isEqualTo("1.400,0.000,0.800");
        assertThat(jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid", Integer.class,
                supplier)).isEqualTo(1);

        // Drugi raz ten sam skan: MM już jest, a zamówienie zostaje takie, jakie było.
        String again = JsonPath.read(ask("read_order_forms", "{}")
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].warnings[0]").value(containsString("już MM")))
                .andReturn().getResponse().getContentAsString(), "$.answer.transferNotes.notes[0].id");
        act(again, "cancel", "{}").andExpect(jsonPath("$.status").value("CANCELLED"));
        act(again, "restore", "{}").andExpect(jsonPath("$.status").value("DRAFT"));

        // Raport dokumentów: wydanie ma ilości na plus, a zakup na minus; dokument podpina się do MM, zamówienia i sklepu.
        String document = document(new String[] {kabanosy.itm8(), kabanosy.ean(), "1.4"},
                new String[] {salatka.itm8(), salatka.ean(), "0.8"});
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(supplier)));
        read(note).andExpect(jsonPath("$.status").value("DONE")).andExpect(jsonPath("$.documentId").value(document));
        assertThat(jdbc.queryForObject("""
                select count(*) from deli_order_documents where order_id = ?::uuid and document_id = ?::uuid""",
                Integer.class, orderId, document)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select target_store_id::text from document_transfer_targets where document_id = ?::uuid""",
                String.class, document)).isEqualTo(shop);

        // Wycofanie części: na liście jedna MM (nie druga raz jako dokument), zostaje 0,4 kg kabanosów.
        mvc.perform(get(url("/sources")).cookie(owner)).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].noteId").value(note));
        details(note).andExpect(jsonPath("$.lines", hasSize(2))).andExpect(jsonPath("$.lines[0].quantity").value(1.4));
        correct(note, kabanosy, "1.4").andExpect(status().isBadRequest());
        // Dopóki drugi sklep nie przyjął towaru, pojedynczej ilości nie da się zmienić.
        correct(note, kabanosy, "0.4").andExpect(status().isConflict());
        String shopNotes = "/api/stores/" + shop + "/transfer-notes";
        String receipt = JsonPath.read(body(send(owner, post(shopNotes + "/counts"), "{\"noteId\":\"" + note
                + "\",\"lines\":[]}")), "$.receiptId");
        send(owner, post(shopNotes + "/" + receipt + "/approve"), "{\"copies\":0}").andExpect(status().isOk());
        String reversal = JsonPath.read(correct(note, kabanosy, "0.4").andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("REVERSAL"))
                .andExpect(jsonPath("$.lines[0].quantity").value(-1.0))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String second = JsonPath.read(correct(note, kabanosy, "0").andReturn().getResponse().getContentAsString(),
                "$.id");
        act(reversal, "approve", "{\"copies\":0}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(export(reversal, "proto")).isEqualTo(kabanosy.ean() + "-00001000\r\n");
        // Drugi szkic liczył od 1,4 kg: zdjąłby więcej, niż na MM zostało.
        act(second, "approve", "{\"copies\":0}").andExpect(status().isConflict());
        details(note).andExpect(jsonPath("$.lines[?(@.itm8=='" + kabanosy.itm8() + "')].quantity").value(0.4));
    }

    @Test
    void zeroInOrderClosesItWithoutLineOnNote() throws Exception {
        List<String> items = jdbc.queryForList("""
                select i.id::text from deli_order_items i join products p on p.id = i.product_id
                where i.order_id = ?::uuid order by p.name""", String.class, orderId);
        String request = "{\"orderId\":\"" + orderId + "\",\"copies\":0,\"lines\":[{\"code\":\"" + kabanosy.ean()
                + "\",\"quantity\":1}],\"orderItems\":[{\"id\":\"" + items.get(0) + "\",\"quantity\":1},{\"id\":\""
                + items.get(1) + "\",\"quantity\":%s}]}";
        send(owner, post(url("/issue")), request.formatted("-1")).andExpect(status().isBadRequest());
        String note = JsonPath.read(body(send(owner, post(url("/issue")), request.formatted("0"))
                .andExpect(jsonPath("$.orderMessage").isEmpty())
                .andExpect(jsonPath("$.order.fulfilled").value(true))), "$.id");
        assertThat(export(note, "proto")).isEqualTo(kabanosy.ean() + "000001000\r\n");
        assertThat(jdbc.queryForObject("""
                select string_agg(i.ordered_quantity || '/' || i.quantity, ',' order by p.name) from deli_order_items i
                join products p on p.id = i.product_id where i.order_id = ?::uuid""", String.class, orderId))
                .isEqualTo("1.250/1.000,2.000/0.000");
    }

    @Test
    void codesFromPersonMakeNoteWithoutForm() throws Exception {
        String reply = ask("update_transfer_note", "{\"note\":\"\",\"direction\":\"issue\",\"store\":\"" + shopNumber + "\",\"items\":[{\"code\":\""
                + kabanosy.ean() + "\",\"quantity\":2.5},{\"code\":\"1234\",\"quantity\":1},{\"code\":\""
                + pasztet.ean() + "\"}]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].targetStoreId").value(shop))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        String note = JsonPath.read(reply, "$.answer.transferNotes.notes[0].id");
        // Ten sam artykuł drugi raz: nowa ilość, nie suma.
        send(owner, post(url("/" + note + "/lines")), "{\"items\":[{\"code\":\"" + kabanosy.ean()
                + "\",\"quantity\":3},{\"code\":\"" + pasztet.itm8() + "\",\"quantity\":4}]}")
                .andExpect(jsonPath("$.lines", hasSize(2))).andExpect(jsonPath("$.lines[0].quantity").value(3));
        // Wybrane zamówienie łączy pozycje; częściowa MM go nie zamyka tylko, gdy czegoś w niej nie ma.
        send(owner, put(url("/" + note + "/target")), "{\"orderId\":\"" + orderId + "\"}")
                .andExpect(jsonPath("$.lines[0].orderedQuantity").value(1.25))
                .andExpect(jsonPath("$.warnings", hasSize(0)));
        String line = JsonPath.read(read(note).andReturn().getResponse().getContentAsString(), "$.lines[1].id");
        send(owner, put(url("/" + note + "/lines/" + line)), "{\"removed\":true}")
                .andExpect(jsonPath("$.lines[1].removed").value(true));
        act(note, "approve", "{\"copies\":0}").andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(export(note, "proto")).isEqualTo(kabanosy.ean() + "000003000\r\n");
        String print = pdfText(note);
        assertThat(print).contains("KABANOSY 1KG", "60,00", shopNumber).doesNotContain("ANULOWANA");
        // Cyfry pod kreskami EAN-13 stoją osobno, więc w tekście z PDF są między nimi odstępy.
        assertThat(print.replaceAll("\\s", "")).contains(kabanosy.ean()).doesNotContain(pasztet.ean());
        act(note, "cancel", "{}").andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(pdfText(note)).contains("ANULOWANA");
        act(note, "restore", "{}").andExpect(jsonPath("$.status").value("FAILED"));
        act(note, "retry", "{}").andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(jdbc.queryForObject("select count(*) from agent_macro_jobs where store_id = ?::uuid", Integer.class,
                supplier)).isEqualTo(1);

        ask("show_transfer_notes", "{}").andExpect(jsonPath("$.answer.transferNotes.list").value(true));
    }

    @Test
    void unitComesFromProductCodesNotFromArticleCard() throws Exception {
        // Karta: kg. Kod, który idzie na MM, jest na sztuki, a inny kod artykułu na kg.
        code(kabanosy, kabanosy.ean(), false, "szt.");
        code(kabanosy, "5900000000017", true, "kg");
        // Karta: szt. Kodu z karty nie ma w multikodach, więc liczy się priorytetowy.
        code(pasztet, "5900000000024", true, "kg");
        code(pasztet, "5900000000031", false, "szt.");
        ask("update_transfer_note", "{\"note\":\"\",\"direction\":\"issue\",\"items\":[{\"code\":\"" + kabanosy.ean()
                + "\",\"quantity\":2},{\"code\":\"" + pasztet.itm8() + "\",\"quantity\":1.5},{\"product\":"
                + "\"sałatka jarzynowa\",\"quantity\":1}]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[0].unit").value("szt."))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[1].unit").value("kg"))
                // Bez multikodów zostaje jednostka z karty.
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[2].unit").value("kg"));
    }

    @Test
    void namedGoodsMakeNoteForStoreOfSameCompany() throws Exception {
        String sister = store();
        product("SALATKA WIEJSKA", "kg", "10.00");
        String nip = "%010d".formatted(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        String name = "Zielona Góra " + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        jdbc.update("update stores set nip = ? where id = ?::uuid", nip, supplier);
        jdbc.update("update stores set nip = ?, name = ? where id = ?::uuid", nip, name, sister);
        // Zaprzyjaźniony sklep innej firmy: bez zamówienia MM nie dostanie.
        jdbc.update("update stores set nip = '0000000000' where id = ?::uuid", shop);
        mvc.perform(get(url("/targets")).cookie(owner)).andExpect(jsonPath("$.stores", hasSize(1)))
                .andExpect(jsonPath("$.stores[0].id").value(sister));

        // Pewna nazwa od razu jest artykułem, a „sałatka” pasuje do dwóch. Sklepu innej firmy nie ustawia.
        String items = "\"items\":[{\"product\":\"kabanosy 1kg\",\"quantity\":2.5},"
                + "{\"product\":\"sałatka\",\"quantity\":3},{\"code\":\"" + pasztet.ean() + "\",\"quantity\":4}]}";
        String reply = ask("update_transfer_note", "{\"note\":\"\",\"direction\":\"issue\",\"store\":\"" + shopNumber + "\"," + items)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].targetName").isEmpty())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines", hasSize(3)))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[0].itm8").value(kabanosy.itm8()))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[1].itm8").isEmpty())
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines[1].candidates", hasSize(2)))
                .andReturn().getResponse().getContentAsString();
        String note = JsonPath.read(reply, "$.answer.transferNotes.notes[0].id");
        String salad = JsonPath.read(reply, "$.answer.transferNotes.notes[0].lines[1].id");
        send(owner, put(url("/" + note + "/lines/" + salad)), "{\"code\":\"" + salatka.itm8() + "\"}")
                .andExpect(status().isOk());
        act(note, "approve", "{\"copies\":1}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("sklep")));
        send(owner, put(url("/" + note + "/target")), "{\"storeId\":\"" + shop + "\"}")
                .andExpect(status().isBadRequest());

        // Sklep po odmienionej nazwie; te same towary drugi raz nie podwajają pozycji.
        String declined = name.replace("Zielona Góra", "Zieloną Górę");
        ask("update_transfer_note", "{\"note\":\"" + note + "\",\"store\":\"" + declined + "\"," + items)
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].targetStoreId").value(sister))
                .andExpect(jsonPath("$.answer.transferNotes.notes[0].lines", hasSize(3)));
        act(note, "approve", "{\"copies\":1}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
        assertThat(export(note, "proto")).isEqualTo(kabanosy.ean() + "000002500\r\n" + salatka.ean()
                + "000003000\r\n" + pasztet.ean() + "000004000\r\n");
        assertThat(export(note, "xml")).contains(nip, kabanosy.ean());
        assertThat(export(note, "xlsx")).startsWith("PK");

        // Dokument z raportu trafia do drugiego sklepu, choć sklepy nie są zaprzyjaźnione.
        String document = document(new String[] {kabanosy.itm8(), kabanosy.ean(), "2.5"},
                new String[] {salatka.itm8(), salatka.ean(), "3"}, new String[] {pasztet.itm8(), pasztet.ean(), "4"});
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(supplier)));
        assertThat(jdbc.queryForObject("""
                select target_store_id::text from document_transfer_targets where document_id = ?::uuid""",
                String.class, document)).isEqualTo(sister);
    }

    @Test
    void viewerSeesNoteButCannotChangeIt() throws Exception {
        String note = JsonPath.read(ask("update_transfer_note", "{\"direction\":\"issue\",\"items\":[{\"code\":\"" + kabanosy.ean()
                + "\",\"quantity\":1}]}").andReturn().getResponse().getContentAsString(),
                "$.answer.transferNotes.notes[0].id");
        Cookie viewer = worker("{\"ASSISTANT\":\"VIEW\",\"TRANSFERS\":\"VIEW\"}");
        mvc.perform(get(url("/" + note)).cookie(viewer)).andExpect(status().isOk());
        send(viewer, post(url("/" + note + "/approve")), "{\"copies\":0}").andExpect(status().isForbidden());
        // Bez podglądu zamówień i dokumentów nie widać ich w wyborze.
        mvc.perform(get(url("/targets")).cookie(viewer)).andExpect(jsonPath("$.orders", hasSize(0)))
                .andExpect(jsonPath("$.stores", hasSize(1)));
        mvc.perform(get(url("/" + note)).cookie(worker("{\"ASSISTANT\":\"VIEW\"}"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/stores/" + shop + "/transfer-notes/" + note).cookie(owner))
                .andExpect(status().isNotFound());
    }

    private void sameNip(String... stores) {
        String nip = "%010d".formatted(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        for (String one : stores) {
            jdbc.update("update stores set nip = ? where id = ?::uuid", nip, one);
        }
    }

    private static OrderFormReader.Line line(String name, String ean, String ordered, String delivered,
            boolean handwritten) {
        return new OrderFormReader.Line(name, ean, ordered == null ? null : new BigDecimal(ordered),
                delivered == null ? null : new BigDecimal(delivered), handwritten, false, null);
    }

    private void scan(OrderFormReader.Form form) {
        when(reader.read(any())).thenReturn(List.of(form));
    }

    private ResultActions ask(String tool, String args) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"%s","args":%s}}]}""".formatted(tool, args)),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Czy MM ma zawierać coś jeszcze?\"}]}"));
        return mvc.perform(multipart("/api/stores/" + supplier + "/assistant/ask")
                .file(new MockMultipartFile("files", "skan.pdf", "application/pdf", "%PDF-1.4 skan".getBytes()))
                .param("question", "Zrób MM").cookie(owner).with(csrf()));
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private ResultActions act(String note, String action, String body) throws Exception {
        return send(owner, post(url("/" + note + "/" + action)), body);
    }

    private ResultActions read(String note) throws Exception {
        return mvc.perform(get(url("/" + note)).cookie(owner)).andExpect(status().isOk());
    }

    private ResultActions details(String note) throws Exception {
        return mvc.perform(get(url("/sources/details")).param("noteId", note).cookie(owner))
                .andExpect(status().isOk());
    }

    private ResultActions correct(String note, Item item, String quantity) throws Exception {
        return send(owner, post(url("/corrections")), "{\"noteId\":\"" + note + "\",\"lines\":[{\"itm8\":\""
                + item.itm8() + "\",\"quantity\":" + quantity + "}]}");
    }

    private String export(String note, String format) throws Exception {
        return mvc.perform(get(url("/" + note + "/export/" + format)).cookie(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private String pdfText(String note) throws Exception {
        byte[] pdf = mvc.perform(get(url("/" + note + "/export/pdf")).cookie(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var reader = new com.lowagie.text.pdf.PdfReader(pdf)) {
            return new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
        }
    }

    private String url(String path) {
        return "/api/stores/" + supplier + "/transfer-notes" + path;
    }

    private ResultActions send(Cookie who, MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.cookie(who).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** Zamówienie sklepu: kabanosy 1,25 kg i pasztet 2 szt. */
    private String order() throws Exception {
        String deli = "/api/stores/" + supplier + "/deli-order";
        String section = JsonPath.read(body(send(owner, post(deli + "/sections"), "{\"name\":\"Garmaż\"}")),
                "$.sections[0].id");
        String category = JsonPath.read(body(send(owner, post(deli + "/sections/" + section + "/categories"),
                "{\"name\":\"Wędliny\"}")), "$.sections[0].categories[0].id");
        send(owner, post(deli + "/categories/" + category + "/products"), "{\"productId\":\"" + kabanosy.id() + "\"}");
        String form = body(send(owner, post(deli + "/categories/" + category + "/products"),
                "{\"productId\":\"" + pasztet.id() + "\"}"));
        String invitation = JsonPath.read(body(send(owner, post(deli + "/invitations"),
                "{\"storeIds\":[\"" + shop + "\"]}")), "$[0].id");
        String shopUrl = "/api/stores/" + shop + "/deli-order";
        send(owner, post(shopUrl + "/received-invitations/" + invitation + "/accept"), "{}");
        String products = "$.sections[0].categories[0].products";
        return JsonPath.read(body(send(owner, post(shopUrl + "/suppliers/" + supplier + "/orders"),
                "{\"deliveryDate\":\"" + today + "\",\"items\":[{\"itemId\":\"" + JsonPath.read(form,
                        products + "[0].id") + "\",\"quantity\":1.25},{\"itemId\":\"" + JsonPath.read(form,
                                products + "[1].id") + "\",\"quantity\":2}]}")), "$.id");
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
    }

    private String store() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        return JsonPath.read(body(send(owner, post("/api/settings/stores"),
                "{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}")), "$.id");
    }

    private void code(Item item, String ean, boolean prio, String unit) {
        String imported = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows)
                values (?::uuid, 'kody.xlsx', 1) returning id::text""", String.class, supplier);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, sale_unit, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?, ?, ?::uuid, ?::uuid)""", supplier, item.itm8(), ean, prio, unit, imported,
                imported);
    }

    /** EAN-13 z dobrą cyfrą kontrolną: inny kod drukuje się jako Code 128 i wydruk wygląda inaczej. */
    private static String ean() {
        String digits = "590" + "%09d".formatted(ThreadLocalRandom.current().nextLong(1_000_000_000L));
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (digits.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return digits + (10 - sum % 10) % 10;
    }

    private Item product(String name, String unit, String purchasePrice) {
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, supplier);
        String itm8 = "%013d".formatted(ThreadLocalRandom.current().nextLong(10_000_000, 99_999_999));
        String ean = ean();
        String id = jdbc.queryForObject("""
                insert into products (store_id, itm8, ean, name, unit, vat_code, purchase_price, sale_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, 1, ?::numeric, 99.99, true, ?::uuid, ?::uuid) returning id::text""",
                String.class, supplier, itm8, ean, name, unit, purchasePrice, imported, imported);
        return new Item(id, itm8, ean);
    }

    private String document(String[]... lines) {
        String imported = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, supplier);
        String id = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'MM', 'MM0000120261222', ?, ?, -35.2, 0, ?::uuid, ?::uuid) returning id::text""",
                String.class, supplier, LocalDateTime.now(ZoneId.of("Europe/Warsaw")), lines.length, imported,
                imported);
        for (int i = 0; i < lines.length; i++) {
            jdbc.update("""
                    insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value)
                    values (gen_random_uuid(), ?::uuid, ?, ?, ?, 'TOWAR', ?::numeric, -10)""", id, i + 1, lines[i][0],
                    lines[i][1], lines[i][2]);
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
        TestRanks.join(jdbc, userId, supplier);
        return login(username, "haslo-pracownika");
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
