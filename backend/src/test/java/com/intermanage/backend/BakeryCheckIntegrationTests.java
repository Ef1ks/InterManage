package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.bakery.component.BakeryScanReader;
import com.intermanage.backend.bakery.component.DeliveryNotes;
import com.intermanage.backend.mail.component.MailboxSender;
import com.intermanage.backend.mail.service.InboundMailService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Weryfikacja piekarni: bon, faktura z numerami WZ, ilości z WZ i porównanie z fakturą z korektami i bonem. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class BakeryCheckIntegrationTests {

    private static final String SELLER_NIP = "9261674156";
    private static final String BREAD_EAN = "5901549170344";
    private static final String ROLL_EAN = "5901549170351";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    BakeryScanReader scanReader;

    @MockitoBean
    MailboxSender mailboxSender;

    @Autowired
    InboundMailService inboundMails;

    private Cookie owner;
    private String storeId;
    private String supplierId;
    private String nip;
    private String breadId;
    private String rollId;
    private String importId;
    private LocalDate day;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String store = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        storeId = JsonPath.read(store, "$.id");
        nip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("""
                insert into ksef_connections (store_id, nip, certificate_pem, private_key_pem, password_encrypted,
                    certificate_subject, certificate_valid_to, updated_at)
                values (?::uuid, ?, 'x', 'x', 'x', 'TEST', now() + interval '1 year', now())""", storeId, nip);
        supplierId = jdbc.queryForObject("""
                insert into suppliers (store_id, code, keyword, name, nip)
                values (?::uuid, '50', 'SIKORA', 'ZAKŁAD PRODUKCYJNY PIEKARNIA SIKORA SPOLKA CYWILNA', ?)
                returning id::text""", String.class, storeId, SELLER_NIP);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 3, 3, 0, 0, 0) returning id""", String.class, storeId);
        // Kartoteka trzyma nazwę dostawcy uciętą do 30 znaków i bez polskich liter.
        breadId = product(productImport, "0000000001112", BREAD_EAN, "CHLEB KROJONY 350G", "ZAKLAD PRODUKCYJNY PIEKARNIA");
        rollId = product(productImport, "0000000001113", ROLL_EAN, "BULKA KAJZERKA", "ZAKLAD PRODUKCYJNY PIEKARNIA");
        product(productImport, "0000000001114", "5900000000012", "MLEKO", "INNY DOSTAWCA");
        importId = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 3, 3, 3, 0, 0) returning id""", String.class, storeId);
        day = LocalDate.now().minusDays(5);
    }

    @Test
    void bonCreatesWzTilesAndSummaryFindsWzMistake() throws Exception {
        String invoiceId = invoice("2039/10/2026/FA", "Vat", invoiceXml());
        String correctionId = invoice("209/10/2026/KS", "Kor", correctionXml());
        jdbc.update("""
                insert into ksef_invoice_corrected (invoice_id, invoice_number, ksef_number, issue_date)
                values (?::uuid, '2039/10/2026/FA', null, null)""", UUID.fromString(correctionId));
        jdbc.update("update ksef_invoices set corrected_read_at = now() where id = ?::uuid", correctionId);
        String bonId = bon("999300", "2039/10/2026/FA", new String[][] {
                {"1", "0000000001112", BREAD_EAN, "CHLEB KROJONY 350G", "10", "20.00"},
                {"2", "0000000001113", ROLL_EAN, "BULKA KAJZERKA", "5", "5.00"}});
        // Korekta PK/WZ przypięta do bonu nie jest odliczana: bon liczy się tak, jak go wprowadzono.
        String correctionDocument = document("WZ", "WZ0001", null, 5, "-4.00");
        line(correctionDocument, new String[] {"1", "0000000001112", BREAD_EAN, "CHLEB KROJONY 350G", "-2", "-4.00"});
        jdbc.update("""
                insert into delivery_corrections (id, delivery_id, correction_id, linked_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", UUID.fromString(bonId),
                UUID.fromString(correctionDocument));

        mvc.perform(get(url("/deliveries")).param("supplierId", supplierId).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bonNumber").value("9993"))
                .andExpect(jsonPath("$[0].invoices[0]").value("2039/10/2026/FA"))
                .andExpect(jsonPath("$[0].correctionCount").value(1))
                .andExpect(jsonPath("$[0].correctedValue").value(21.0));

        String created = create(bonId);
        String id = JsonPath.read(created, "$.id");
        assertThat(JsonPath.<List<String>>read(created, "$.wz[*].number"))
                .containsExactly("14803/10/2026/DD", "14858/10/2026/DD");
        assertThat(JsonPath.<String>read(created, "$.wz[0].deliveryDate")).isEqualTo("2026-10-21");
        assertThat(JsonPath.<Boolean>read(created, "$.wz[0].dateEstimated")).isFalse();
        assertThat(JsonPath.<String>read(created, "$.wz[0].sourceInvoice")).isEqualTo("2039/10/2026/FA");
        assertThat(JsonPath.<List<String>>read(created, "$.articles[*].name"))
                .containsExactly("BULKA KAJZERKA", "CHLEB KROJONY 350G");
        assertThat(JsonPath.<List<String>>read(created, "$.invoices[*].invoiceNumber"))
                .containsExactly("2039/10/2026/FA", "209/10/2026/KS");
        assertThat(JsonPath.<Boolean>read(created, "$.invoices[1].pinned")).isFalse();
        assertThat(invoiceId).isNotBlank();

        // Ten sam bon drugi raz otwiera tę samą weryfikację.
        assertThat(JsonPath.<String>read(create(bonId), "$.id")).isEqualTo(id);

        // Chleb: 6 + 3 z WZ przy 10 na bonie (WZ ma o jeden mniej), zwrot 1 + 1 pokrywa korekta -2.
        // Bułki: 5 zgodnie z bonem, ale zwrot 1 bez korekty.
        String first = JsonPath.read(created, "$.wz[0].id");
        String second = JsonPath.read(created, "$.wz[1].id");
        saveWz(id, first, "14803/10/2026/DD", "2026-10-21",
                "[%s,%s]".formatted(line(breadId, "6", "1"), line(rollId, "5", "1")));
        saveWz(id, second, "14858/10/2026/DD", "2026-10-22", "[%s]".formatted(line(breadId, "3", "1")));

        mvc.perform(get(url("/" + id + "/comparison")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasBon").value(true))
                .andExpect(jsonPath("$.rows", hasSize(2)))
                .andExpect(jsonPath("$.rows[0].name").value("CHLEB KROJONY 350G"))
                .andExpect(jsonPath("$.rows[0].status").value("WZ"))
                .andExpect(jsonPath("$.rows[0].wzQuantity").value(9.0))
                .andExpect(jsonPath("$.rows[0].returnQuantity").value(2.0))
                .andExpect(jsonPath("$.rows[0].bonQuantity").value(10.0))
                .andExpect(jsonPath("$.rows[0].invoiceQuantity").value(10.0))
                .andExpect(jsonPath("$.rows[0].correctionQuantity").value(-2.0))
                .andExpect(jsonPath("$.rows[0].difference").value(-1.0))
                .andExpect(jsonPath("$.rows[0].differenceValue").value(-2.0))
                .andExpect(jsonPath("$.rows[0].returnDifference").value(0.0))
                .andExpect(jsonPath("$.rows[1].name").value("BULKA KAJZERKA"))
                .andExpect(jsonPath("$.rows[1].status").value("RETURN"))
                .andExpect(jsonPath("$.rows[1].difference").value(0.0))
                .andExpect(jsonPath("$.rows[1].returnDifference").value(1.0))
                .andExpect(jsonPath("$.rows[1].returnDifferenceValue").value(1.0))
                .andExpect(jsonPath("$.totals.wzValue").value(23.0))
                .andExpect(jsonPath("$.totals.returnValue").value(5.0))
                .andExpect(jsonPath("$.totals.bonValue").value(25.0))
                .andExpect(jsonPath("$.totals.invoiceValue").value(25.0))
                .andExpect(jsonPath("$.totals.correctionValue").value(-4.0))
                .andExpect(jsonPath("$.totals.differenceValue").value(-2.0))
                .andExpect(jsonPath("$.totals.returnDifferenceValue").value(1.0))
                .andExpect(jsonPath("$.totals.differences").value(2));

        // Start pokazuje dostawcę z ostatnich weryfikacji.
        mvc.perform(get(url("/recent-suppliers")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(supplierId))
                .andExpect(jsonPath("$[0].checkCount").value(1));

        // Lista dostawcy pokazuje weryfikację, a bon wie, w której jest.
        mvc.perform(get(url("")).param("supplierId", supplierId).cookie(owner))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].wzCount").value(2))
                .andExpect(jsonPath("$[0].filledWz").value(2))
                .andExpect(jsonPath("$[0].bons[0]").value("9993"));
        mvc.perform(get(url("/deliveries")).param("supplierId", supplierId).cookie(owner))
                .andExpect(jsonPath("$[0].checkId").value(id));

        // Błędy do piekarni: e-mail trafia do kontaktów dostawcy, mail opisuje zwrot bez korekty i różnicę z WZ.
        mvc.perform(put(url("/suppliers/" + supplierId + "/email")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"Reklamacje@Sikora.pl\"}"))
                .andExpect(status().isNoContent());
        String draft = mvc.perform(get(url("/" + id + "/invoices/" + invoiceId + "/mail-draft")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.to").value("Reklamacje@Sikora.pl"))
                .andExpect(jsonPath("$.errors").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(draft, "$.body"))
                .contains("BULKA KAJZERKA: zwrot na WZ 1, w korekcie 0, brakuje 1")
                .contains("CHLEB KROJONY 350G: na WZ 9, na fakturze 10, różnica 1")
                .contains("14803/10/2026/DD, 14858/10/2026/DD");
        when(mailboxSender.configured()).thenReturn(true);
        when(mailboxSender.address()).thenReturn("oferty@sklep.pl");
        when(mailboxSender.send(any(), any(), any(), any(), any(), any()))
                .thenReturn(new MailboxSender.Sent("<wyslany-1@sklep.pl>", "oferty@sklep.pl"));
        mvc.perform(post(url("/" + id + "/mails")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"reklamacje@sikora.pl\",\"subject\":\"Korekta\",\"body\":\"Prosimy\","
                                + "\"invoiceId\":\"" + invoiceId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.outgoing").value(true))
                .andExpect(jsonPath("$.invoiceNumber").value("2039/10/2026/FA"));
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.supplierEmail").value("Reklamacje@Sikora.pl"))
                .andExpect(jsonPath("$.invoices[0].correctionStatus").value("AWAITING"));
        mvc.perform(get(url("")).param("supplierId", supplierId).cookie(owner))
                .andExpect(jsonPath("$[0].awaitingCorrections").value(1));

        // Odpowiedź z domeny piekarni jest w korespondencji, obcy mail nie.
        String reply = "From: Biuro <biuro@sikora.pl>\r\nTo: oferty@sklep.pl\r\nSubject: Re: Korekta\r\n"
                + "Message-ID: <odp-" + id + "@sikora.pl>\r\nContent-Type: text/html; charset=UTF-8\r\n\r\n"
                + "<p>Korekta b&#281;dzie jutro</p>";
        inboundMails.receive("oferty@sklep.pl", "<odp-" + id + "@sikora.pl>", reply.getBytes(StandardCharsets.UTF_8));
        inboundMails.receive("oferty@sklep.pl", "<obcy-" + id + "@gmail.com>", ("From: x@gmail.com\r\nSubject: Inne\r\n"
                + "Message-ID: <obcy-" + id + "@gmail.com>\r\n\r\nTresc").getBytes(StandardCharsets.UTF_8));
        String mails = mvc.perform(get(url("/" + id + "/mails")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mails", hasSize(2)))
                .andReturn().getResponse().getContentAsString();
        String received = JsonPath.<List<String>>read(mails, "$.mails[?(@.outgoing == false)].id").getFirst();
        mvc.perform(get(url("/" + id + "/mails/" + received)).param("outgoing", "false").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("Korekta będzie jutro"));

        mvc.perform(post(url("/" + id + "/invoices/" + invoiceId + "/correction/closed")).cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.invoices[0].correctionStatus").value("CLOSED"));
    }

    @Test
    void returnsAreSettledPerWeekdayAndCarriedToNextInvoice() throws Exception {
        String rule = url("/suppliers/" + supplierId + "/return-rule");
        mvc.perform(get(rule).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[6]").value("CORRECTION"));
        // Jak u Sofiana: faktura odlicza zwroty bez korekty, zwroty z czwartku (22.10) odlicza następna faktura.
        mvc.perform(put(rule).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"days\":[\"CURRENT\",\"CURRENT\",\"CURRENT\",\"NEXT\",\"CURRENT\","
                                + "\"CURRENT\",\"CORRECTION\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[3]").value("NEXT"));
        mvc.perform(put(rule).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"days\":[\"CURRENT\"]}"))
                .andExpect(status().isBadRequest());

        // Poprzednia faktura: WZ z 19.10 ze zwrotem 1 chleba przeniesionym ręcznie na następną fakturę.
        String previous = JsonPath.read(mvc.perform(post(url("")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplierId + "\",\"documentId\":null}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String previousWz = JsonPath.read(mvc.perform(post(url("/" + previous + "/wz")).cookie(owner).with(csrf()))
                .andReturn().getResponse().getContentAsString(), "$.id");
        saveWz(previous, previousWz, "100", "2026-10-19", "[%s]".formatted(line(breadId, "5", "1")));
        mvc.perform(put(url("/" + previous + "/wz/" + previousWz + "/return")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"settlement\":\"NEXT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.returnSettlement").value("NEXT"));

        invoice("2039/10/2026/FA", "Vat", invoiceXml());
        String bonId = bon("999300", "2039/10/2026/FA", new String[][] {
                {"1", "0000000001112", BREAD_EAN, "CHLEB KROJONY 350G", "10", "20.00"},
                {"2", "0000000001113", ROLL_EAN, "BULKA KAJZERKA", "5", "5.00"}});
        String created = create(bonId);
        String id = JsonPath.read(created, "$.id");
        assertThat(JsonPath.<String>read(created, "$.returnRule.days[3]")).isEqualTo("NEXT");
        String first = JsonPath.read(created, "$.wz[0].id");
        String second = JsonPath.read(created, "$.wz[1].id");
        // Chleb: 8 + 4 z WZ, minus zwrot 1 ze środy i 1 z poprzedniej faktury = 10 jak na bonie; zwrot 2 z czwartku
        // czeka na następną fakturę.
        saveWz(id, first, "14803/10/2026/DD", "2026-10-21",
                "[%s,%s]".formatted(line(breadId, "8", "1"), line(rollId, "5", "null")));
        saveWz(id, second, "14858/10/2026/DD", "2026-10-22", "[%s]".formatted(line(breadId, "4", "2")));

        mvc.perform(get(url("/" + id + "/comparison")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settledReturns").value(true))
                .andExpect(jsonPath("$.correctionReturns").value(false))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].status").value(contains("OK")))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].wzQuantity").value(contains(12.0)))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].settledReturn").value(contains(2.0)))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].previousReturn").value(contains(1.0)))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].nextReturn").value(contains(2.0)))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].wzPurchase").value(contains(10.0)))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].returnDifference")
                        .value(contains((Object) null)))
                .andExpect(jsonPath("$.totals.wzValue").value(25.0))
                .andExpect(jsonPath("$.totals.returnValue").value(0.0))
                .andExpect(jsonPath("$.totals.settledReturnValue").value(4.0))
                .andExpect(jsonPath("$.totals.previousReturnValue").value(2.0))
                .andExpect(jsonPath("$.totals.nextReturnValue").value(4.0))
                .andExpect(jsonPath("$.totals.differences").value(0));

        // Wyjątek przy tej fakturze (np. święto): czwartkowy zwrot rozliczono od razu, więc WZ ma o 2 chleby za mało.
        mvc.perform(put(url("/" + id + "/wz/" + second + "/return")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"settlement\":\"CURRENT\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(url("/" + id + "/comparison")).cookie(owner))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].status").value(contains("WZ")))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].difference").value(contains(-2.0)))
                .andExpect(jsonPath("$.totals.nextReturnValue").value(0.0));

        // Ten WZ rozliczony korektą: zwrot 2 nie jest odliczany, tylko czeka na korektę (której nie ma).
        mvc.perform(put(url("/" + id + "/wz/" + second + "/return")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"settlement\":\"CORRECTION\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(url("/" + id + "/comparison")).cookie(owner))
                .andExpect(jsonPath("$.correctionReturns").value(true))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].status").value(contains("RETURN")))
                .andExpect(jsonPath("$.rows[?(@.name == 'CHLEB KROJONY 350G')].returnDifference").value(contains(2.0)))
                .andExpect(jsonPath("$.totals.returnValue").value(4.0));
    }

    @Test
    void invoiceLineWithoutArticleUsesDataEntryLink() throws Exception {
        invoice("2039/10/2026/FA", "Vat", invoiceXml().replace(ROLL_EAN, "").replace("<GTIN></GTIN>",
                "<Indeks>BUL-1</Indeks>"));
        String bonId = bon("999300", "2039/10/2026/FA", new String[][] {
                {"1", "0000000001112", BREAD_EAN, "CHLEB KROJONY 350G", "10", "20.00"}});
        String id = JsonPath.read(create(bonId), "$.id");

        mvc.perform(get(url("/" + id + "/comparison")).cookie(owner))
                .andExpect(jsonPath("$.rows[?(@.status == 'NO_ARTICLE')].linkCode").value(contains("BUL-1")));

        // To samo przypięcie co we wprowadzaniu danych: po nim pozycja łączy się z artykułem.
        mvc.perform(post("/api/stores/" + storeId + "/data-entry/links").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sellerNip\":\"" + SELLER_NIP + "\",\"code\":\"BUL-1\",\"itm8\":\"0000000001113\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(url("/" + id + "/comparison")).cookie(owner))
                .andExpect(jsonPath("$.rows[?(@.status == 'NO_ARTICLE')]", hasSize(0)))
                .andExpect(jsonPath("$.rows[?(@.itm8 == '0000000001113')].invoiceQuantity").value(contains(5)));
    }

    @Test
    void manualCheckScanAndDeletedWz() throws Exception {
        String created = mvc.perform(post(url("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplierId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.wz", hasSize(0)))
                .andExpect(jsonPath("$.scanReading").value(false))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");
        String wz = mvc.perform(post(url("/" + id + "/wz")).cookie(owner).with(csrf()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String wzId = JsonPath.read(wz, "$.id");

        // Artykuł spoza listy dostawcy zostaje jako dopisany ręcznie także bez ilości, reszta bez ilości znika.
        String manual = "{\"productId\":\"%s\",\"quantity\":null,\"scannedQuantity\":null,\"manual\":true}".formatted(breadId);
        saveWz(id, wzId, "W1", "2026-10-21", "[%s,%s]".formatted(manual, line(rollId, "0", null)));
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.wz[0].lines", hasSize(1)))
                .andExpect(jsonPath("$.wz[0].lines[0].manual").value(true));

        // Odczyt skanu: pozycje zostają przy skanie, ilości są tylko propozycją do tabeli.
        mvc.perform(multipart(url("/" + id + "/wz/" + wzId + "/scan")).file(new MockMultipartFile("file", "wz.png",
                                "image/png", new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1}))
                        .with(request -> {
                            request.setMethod("PUT");
                            return request;
                        }).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scanContentType").value("image/png"));
        when(scanReader.read(any(), any(), any())).thenReturn(new BakeryScanReader.Reading("W1", day, List.of(
                new BakeryScanReader.Line("KAJZERKA", new BigDecimal("12"), new BigDecimal("2"), null, 1),
                new BakeryScanReader.Line("NIEZNANY", new BigDecimal("3"), null, null, 0))));
        String read = mvc.perform(post(url("/" + id + "/wz/" + wzId + "/scan/read")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].article.productId").value(rollId))
                .andExpect(jsonPath("$.lines[0].source").value("AI"))
                .andExpect(jsonPath("$.lines[0].returnQuantity").value(2))
                .andExpect(jsonPath("$.lines[1].article").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.wz[0].lines", hasSize(1)))
                .andExpect(jsonPath("$.wz[0].scanLines", hasSize(2)));

        // Pozycja bez artykułu i błędne dopasowanie modelu: pracownik przypina je sam, a kolejny odczyt WZ tego
        // dostawcy bierze zapamiętaną nazwę przed modelem (także „bez artykułu”).
        String unknownLine = JsonPath.read(read, "$.lines[1].id");
        String rollLine = JsonPath.read(read, "$.lines[0].id");
        mvc.perform(put(url("/" + id + "/wz/" + wzId + "/scan/lines/" + unknownLine)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":\"" + breadId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scanLines[1].article.productId").value(breadId))
                .andExpect(jsonPath("$.scanLines[1].source").value("MANUAL"));
        mvc.perform(put(url("/" + id + "/wz/" + wzId + "/scan/lines/" + rollLine)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scanLines[0].article").doesNotExist());
        when(scanReader.read(any(), any(), any())).thenReturn(new BakeryScanReader.Reading("W1", day, List.of(
                new BakeryScanReader.Line("Kajzerka", new BigDecimal("10"), null, null, 1),
                new BakeryScanReader.Line("NIEZNANY.", new BigDecimal("4"), null, null, 1))));
        // Z telefonu (apply) ilości trafiają od razu do WZ.
        mvc.perform(post(url("/" + id + "/wz/" + wzId + "/scan/read?apply=true")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].article").doesNotExist())
                .andExpect(jsonPath("$.lines[0].source").value("REMEMBERED"))
                .andExpect(jsonPath("$.lines[1].article.productId").value(breadId))
                .andExpect(jsonPath("$.lines[1].source").value("REMEMBERED"));
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.wz[0].scanLines", hasSize(2)))
                .andExpect(jsonPath("$.wz[0].scanLines[1].quantity").value(4))
                .andExpect(jsonPath("$.wz[0].lines", hasSize(1)))
                .andExpect(jsonPath("$.wz[0].lines[0].article.productId").value(breadId))
                .andExpect(jsonPath("$.wz[0].lines[0].quantity").value(4))
                .andExpect(jsonPath("$.wz[0].lines[0].scannedQuantity").value(4));
        mvc.perform(put(url("/" + id + "/wz/" + wzId + "/scan/lines/" + unknownLine)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":null}"))
                .andExpect(status().isNotFound());

        // Usunięty WZ znika, „Przywróć” oddaje go z ilościami.
        mvc.perform(delete(url("/" + id + "/wz/" + wzId)).cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/" + id)).cookie(owner)).andExpect(jsonPath("$.wz", hasSize(0)));
        mvc.perform(post(url("/" + id + "/wz/" + wzId + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines", hasSize(1)));

        mvc.perform(delete(url("/" + id)).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(url("/" + id)).cookie(owner)).andExpect(status().isNotFound());
        mvc.perform(post(url("/" + id + "/restore")).cookie(owner).with(csrf())).andExpect(status().isOk());
    }

    @Test
    void multiPageScanSplitsIntoWzAndAssignmentReachesOtherWz() throws Exception {
        String created = mvc.perform(post(url("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplierId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");
        String wzId = JsonPath.read(mvc.perform(post(url("/" + id + "/wz")).cookie(owner).with(csrf()))
                .andReturn().getResponse().getContentAsString(), "$.id");
        saveWz(id, wzId, "14803/10/2026/DD", "2026-10-21", "[]");

        // Strona 1 to WZ, który już jest (numer zapisany inaczej), strona 2 to nowy WZ.
        when(scanReader.readMany(any(), any(), any())).thenReturn(List.of(
                new BakeryScanReader.Document(List.of(1), new BakeryScanReader.Reading("DD 14803/10/2026/DD", day,
                        List.of(new BakeryScanReader.Line("KAJZERKA", new BigDecimal("12"), null, null, 1),
                                new BakeryScanReader.Line("DROZDZOWKA MIX", new BigDecimal("3"), null, null, 0)))),
                new BakeryScanReader.Document(List.of(2), new BakeryScanReader.Reading("14804/10/2026/DD", day,
                        List.of(new BakeryScanReader.Line("Drozdzowka mix", new BigDecimal("5"), null, null, 0))))));
        String result = mvc.perform(multipart(url("/" + id + "/scans"))
                        .file(new MockMultipartFile("file", "tydzien.pdf", "application/pdf", pdf(2)))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parts", hasSize(2)))
                .andExpect(jsonPath("$.parts[0].wzId").value(wzId))
                .andExpect(jsonPath("$.parts[0].created").value(false))
                .andExpect(jsonPath("$.parts[0].unmatched").value(1))
                .andExpect(jsonPath("$.parts[1].created").value(true))
                .andExpect(jsonPath("$.skippedPages", hasSize(0)))
                .andExpect(jsonPath("$.check.wz", hasSize(2)))
                .andExpect(jsonPath("$.check.wz[0].scanContentType").value("application/pdf"))
                .andExpect(jsonPath("$.check.wz[0].scanLines", hasSize(2)))
                .andExpect(jsonPath("$.check.wz[0].lines[0].article.productId").value(rollId))
                .andExpect(jsonPath("$.check.wz[0].lines[0].quantity").value(12))
                .andExpect(jsonPath("$.check.wz[1].number").value("14804/10/2026/DD"))
                .andReturn().getResponse().getContentAsString();
        String line = JsonPath.read(result, "$.check.wz[0].scanLines[1].id");
        String otherWz = JsonPath.read(result, "$.check.wz[1].id");

        // Przypięcie nazwy na jednym WZ trafia od razu na tę samą nazwę w drugim, z ilością w jego tabeli.
        mvc.perform(put(url("/" + id + "/wz/" + wzId + "/scan/lines/" + line)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":\"" + breadId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scanLines[1].article.productId").value(breadId));
        mvc.perform(get(url("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.wz[1].id").value(otherWz))
                .andExpect(jsonPath("$.wz[1].scanLines[0].article.productId").value(breadId))
                .andExpect(jsonPath("$.wz[1].scanLines[0].source").value("REMEMBERED"))
                .andExpect(jsonPath("$.wz[1].lines", hasSize(1)))
                .andExpect(jsonPath("$.wz[1].lines[0].quantity").value(5))
                // Bieżący WZ bez apply: ilość przenosi kafelek w przeglądarce.
                .andExpect(jsonPath("$.wz[0].lines", hasSize(1)));
    }

    private static byte[] pdf(int pages) throws Exception {
        try (org.apache.pdfbox.pdmodel.PDDocument document = new org.apache.pdfbox.pdmodel.PDDocument()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void uncheckedArticlesStayOffWzListsOfThatSupplierOnly() throws Exception {
        String articles = url("/suppliers/" + supplierId + "/articles");
        mvc.perform(get(articles).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articles[*].name", contains("BULKA KAJZERKA", "CHLEB KROJONY 350G")))
                .andExpect(jsonPath("$.hiddenProductIds", hasSize(0)));
        hide(articles, "\"" + rollId + "\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articles", hasSize(2)))
                .andExpect(jsonPath("$.hiddenProductIds", contains(rollId)));

        // Nowa weryfikacja nie ma odznaczonego artykułu, a przyjęcie, na którym przyjechał, oddaje go na listę.
        String created = mvc.perform(post(url("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplierId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.articles[*].name", contains("CHLEB KROJONY 350G")))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");
        String bonId = bon("999400", "BEZ-FAKTURY", new String[][] {
                {"1", "0000000001113", ROLL_EAN, "BULKA KAJZERKA", "5", "5.00"}});
        mvc.perform(post(url("/" + id + "/documents")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + bonId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.articles[*].name", contains("BULKA KAJZERKA", "CHLEB KROJONY 350G")));

        // Lista jest osobna dla każdego dostawcy.
        String other = jdbc.queryForObject("""
                insert into suppliers (store_id, code, keyword, name) values (?::uuid, '51', 'INNY', 'INNY DOSTAWCA')
                returning id::text""", String.class, storeId);
        mvc.perform(get(url("/suppliers/" + other + "/articles")).cookie(owner))
                .andExpect(jsonPath("$.articles[*].name", contains("MLEKO")))
                .andExpect(jsonPath("$.hiddenProductIds", hasSize(0)));

        // Ponowne zaznaczenie zostawia znacznik, a kolejne odznaczenie działa mimo starego wpisu.
        hide(articles, "").andExpect(jsonPath("$.hiddenProductIds", hasSize(0)));
        hide(articles, "\"" + rollId + "\"").andExpect(jsonPath("$.hiddenProductIds", contains(rollId)));
        assertThat(jdbc.queryForObject("select count(*) from bakery_hidden_articles where supplier_id = ?::uuid",
                Long.class, UUID.fromString(supplierId))).isEqualTo(2);

        hide(articles, "\"" + UUID.randomUUID() + "\"").andExpect(status().isBadRequest());
    }

    @Test
    void deliveryNotesFromInvoiceFields() {
        // Sikora: numer i data w polu WZ.
        assertThat(DeliveryNotes.parse(List.of("DD nr 14858/10/2026/DD (2026-10-22)",
                "DD nr 14803/10/2026/DD (2026-10-21)"), null, null))
                .containsExactly(new DeliveryNotes.Note("14803/10/2026/DD", LocalDate.of(2026, 10, 21), false),
                        new DeliveryNotes.Note("14858/10/2026/DD", LocalDate.of(2026, 10, 22), false));
        // Sofian: same numery i okres faktury z jedną WZ dziennie; 999 jest przed 1000.
        LocalDate from = LocalDate.of(2026, 10, 26);
        assertThat(DeliveryNotes.parse(List.of("1000", "999"), from, from.plusDays(1)))
                .containsExactly(new DeliveryNotes.Note("999", from, true),
                        new DeliveryNotes.Note("1000", from.plusDays(1), true));
        // Inna liczba WZ niż dni okresu albo brak okresu: daty do wpisania.
        assertThat(DeliveryNotes.parse(List.of("1", "2", "1"), from, from.plusDays(5)))
                .containsExactly(new DeliveryNotes.Note("1", null, false), new DeliveryNotes.Note("2", null, false));
    }

    private String create(String bonId) throws Exception {
        return mvc.perform(post(url("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplierId + "\",\"documentId\":\"" + bonId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private ResultActions hide(String articles, String ids) throws Exception {
        return mvc.perform(put(articles).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hiddenProductIds\":[" + ids + "]}"));
    }

    private void saveWz(String id, String wzId, String number, String date, String lines) throws Exception {
        mvc.perform(put(url("/" + id + "/wz/" + wzId)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"%s\",\"deliveryDate\":\"%s\",\"lines\":%s}".formatted(number, date, lines)))
                .andExpect(status().isOk());
    }

    private static String line(String productId, String quantity, String returnQuantity) {
        return ("{\"productId\":\"%s\",\"quantity\":%s,\"scannedQuantity\":null,\"returnQuantity\":%s,"
                + "\"scannedReturnQuantity\":null,\"manual\":false}").formatted(productId, quantity, returnQuantity);
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/bakery-checks" + path;
    }

    private String product(String productImport, String itm8, String ean, String name, String supplier) {
        return jdbc.queryForObject("""
                insert into products (store_id, itm8, ean, name, supplier, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, true, ?::uuid, ?::uuid) returning id::text""",
                String.class, storeId, itm8, ean, name, supplier, productImport, productImport);
    }

    private String bon(String number, String invoiceNumber, String[][] lines) {
        BigDecimal value = java.util.Arrays.stream(lines).map(line -> new BigDecimal(line[5]))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        String id = document("PZ", number, invoiceNumber, 10, value.toPlainString());
        for (String[] line : lines) {
            line(id, line);
        }
        return id;
    }

    private String document(String type, String number, String invoiceNumber, int lines, String value) {
        return jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, supplier_code, supplier_document_number, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, ?, ?::numeric, 0, '50', ?, ?::uuid, ?::uuid) returning id::text""",
                String.class, storeId, type, number, day.toString(), lines, value, invoiceNumber, importId, importId);
    }

    private void line(String documentId, String[] line) {
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, name, quantity, purchase_value,
                    supplier_code)
                values (?::uuid, ?::int, ?, ?, ?, ?::numeric, ?::numeric, '50')""", UUID.fromString(documentId),
                line[0], line[1], line[2], line[3], line[4], line[5]);
    }

    private String invoice(String number, String type, String xml) {
        String id = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, ?, ?::date, now(), now(), ?, 'PIEKARNIA SIKORA', 100, 105, 5, 'PLN', ?,
                    false, now(), now(), ?) returning id::text""", String.class,
                SELLER_NIP + "-" + UUID.randomUUID().toString().substring(0, 20).toUpperCase(), number, day.toString(),
                SELLER_NIP, type, nip);
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(id), xml.getBytes(StandardCharsets.UTF_8));
        return id;
    }

    private static String invoiceXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)" wersjaSchemy="1-0E">FA</KodFormularza></Naglowek>
                  <Podmiot1><DaneIdentyfikacyjne><NIP>9261674156</NIP><Nazwa>PIEKARNIA SIKORA</Nazwa>
                    </DaneIdentyfikacyjne></Podmiot1>
                  <Podmiot2><DaneIdentyfikacyjne><NIP>5265877635</NIP><Nazwa>TRYTOMA</Nazwa></DaneIdentyfikacyjne>
                    </Podmiot2>
                  <Fa>
                    <KodWaluty>PLN</KodWaluty><P_1>2026-10-31</P_1><P_2>2039/10/2026/FA</P_2>
                    <WZ>DD nr 14803/10/2026/DD (2026-10-21)</WZ><WZ>DD nr 14858/10/2026/DD (2026-10-22)</WZ>
                    <P_15>26.25</P_15><RodzajFaktury>VAT</RodzajFaktury>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>CHLEB KR 350G</P_7><GTIN>%s</GTIN>
                      <P_8A>SZT</P_8A><P_8B>10</P_8B><P_9A>2.00</P_9A><P_11>20.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>BULKA</P_7><GTIN>%s</GTIN>
                      <P_8A>SZT</P_8A><P_8B>5</P_8B><P_9A>1.00</P_9A><P_11>5.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>3</NrWierszaFa><P_7>KAUCJA BUTELKA</P_7>
                      <P_8A>SZT</P_8A><P_8B>2</P_8B><P_9A>0.50</P_9A><P_11>1.00</P_11><P_12>23</P_12></FaWiersz>
                  </Fa>
                </Faktura>""".formatted(BREAD_EAN, ROLL_EAN);
    }

    private static String correctionXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)" wersjaSchemy="1-0E">FA</KodFormularza></Naglowek>
                  <Podmiot1><DaneIdentyfikacyjne><NIP>9261674156</NIP><Nazwa>PIEKARNIA SIKORA</Nazwa>
                    </DaneIdentyfikacyjne></Podmiot1>
                  <Podmiot2><DaneIdentyfikacyjne><NIP>5265877635</NIP><Nazwa>TRYTOMA</Nazwa></DaneIdentyfikacyjne>
                    </Podmiot2>
                  <Fa>
                    <KodWaluty>PLN</KodWaluty><P_1>2026-10-31</P_1><P_2>209/10/2026/KS</P_2>
                    <WZ>1582/08/2026/WZ</WZ>
                    <P_15>-4.20</P_15><RodzajFaktury>KOR</RodzajFaktury>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>CHLEB KR 350G</P_7><GTIN>%s</GTIN>
                      <P_8A>SZT</P_8A><P_8B>-2</P_8B><P_9A>2.00</P_9A><P_11>-4.00</P_11><P_12>5</P_12></FaWiersz>
                  </Fa>
                </Faktura>""".formatted(BREAD_EAN);
    }
}
