package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.PriceControlMacroService;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.intake.component.DeliveryDocumentReader;
import com.intermanage.backend.intake.component.DeliveryEntryAssistant;
import com.intermanage.backend.intake.component.DeliveryInvoicePicker;
import com.intermanage.backend.dataentry.dto.ExportRequest;
import com.intermanage.backend.dataentry.dto.SuggestionRequest;
import com.intermanage.backend.dataentry.dto.SuggestionResponse;
import com.intermanage.backend.dataentry.entity.SuggestionStatus;
import com.intermanage.backend.dataentry.service.DataEntrySuggestionService;
import com.intermanage.backend.dataentry.service.DataEntryXmlService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.intake.service.DeliveryEntryService;
import com.intermanage.backend.intake.service.DeliveryFromInvoiceService;
import com.intermanage.backend.intake.service.DeliveryInvoiceAiService;
import com.intermanage.backend.intake.service.DeliveryInvoiceService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Przyjęcie dostaw, kroki 2-5: dopasowanie faktury KSeF po numerze, blokada faktury innej dostawy i już wprowadzonej,
 * podgląd (cena sugerowana tylko w górę, spadek ceny zakupu, kaucja poza pozycjami), akceptacja z plikiem XML i zmianą
 * cen w kolejce agenta oraz warzywa i mięso (ceny bez zmian, pozycje do ustawienia przez pracownika działu).
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.intake.automation.enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class DeliveryAutomationIntegrationTests {

    private static final byte[] PHOTO = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};
    private static final String SELLER_NIP = "9261674156";
    private static final String BREAD_EAN = "5900000000017";
    private static final String ROLL_EAN = "5900000000024";
    private static final String NUMBER = "2039/10/2026/FA";
    private static final String SOUP_EAN = "5900000000031";
    /** Pozycja bez EAN-u: w kartotece ten towar ma skróconą nazwę, której wyszukiwarka po nazwie nie widzi. */
    private static final String SOUP_LINE = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>ZUREK DOMOWY 500 ML</P_7>"
            + "<P_8A>SZT</P_8A><P_8B>6</P_8B><P_9A>3.00</P_9A><P_11>18.00</P_11><P_12>5</P_12></FaWiersz>";

    /** Kod wagi producenta z wagą paczki w środku; w kartotece jest inna ostatnia cyfra wzoru. */
    private static final String CURD_LINE = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>SER TW.POLT.KRAJ.PR</P_7>"
            + "<GTIN>2962528006361</GTIN><P_8A>KG</P_8A><P_8B>1.859</P_8B><P_9A>15.30</P_9A><P_11>28.44</P_11>"
            + "<P_12>5</P_12></FaWiersz>";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeliveryInvoiceService invoiceMatching;

    @Autowired
    DeliveryInvoiceAiService invoicesByAi;

    @Autowired
    DeliveryEntryService entries;

    @Autowired
    DeliveryFromInvoiceService fromInvoices;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    com.intermanage.backend.ksef.service.KsefInvoiceItemTextService itemTexts;

    @MockitoBean
    DeliveryDocumentReader reader;

    @MockitoBean
    DeliveryEntryAssistant assistant;

    @MockitoBean
    DeliveryInvoicePicker picker;

    @MockitoSpyBean
    LiveEvents liveEvents;

    @MockitoSpyBean
    DataEntrySuggestionService suggestionService;

    private Cookie owner;
    private String storeId;
    private String supplierId;
    private String nip;
    private final LocalDate day = LocalDate.now();

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep automatu\",\"active\":true,"
                                + "\"testMode\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        nip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("""
                insert into ksef_connections (store_id, nip, certificate_pem, private_key_pem, password_encrypted,
                    certificate_subject, certificate_valid_to, updated_at)
                values (?::uuid, ?, 'x', 'x', 'x', 'TEST', now() + interval '1 year', now())""", storeId, nip);
        supplierId = jdbc.queryForObject("""
                insert into suppliers (id, store_id, code, keyword, name, nip, created_at, updated_at)
                values (gen_random_uuid(), ?::uuid, '50', 'SIKORA', 'Piekarnia Sikora', ?, now(), now())
                returning id::text""", String.class, storeId, SELLER_NIP);
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        product(productImport, "11111111", BREAD_EAN, "CHLEB KRAKOWSKI 350G", "3.0000", "2.50");
        product(productImport, "22222222", ROLL_EAN, "BULKA KAJZERKA", "1.0000", "9.99");
        // Bułka w opakowaniu z kaucją 0,50 zł: 5 sztuk na fakturze = 2,50 zł kaucji.
        jdbc.update("update products set deposit_code = 80 where store_id = ?::uuid and itm8 = '22222222'", storeId);
        String kinds = jdbc.queryForObject("""
                insert into deposit_kind_imports (store_id, file_name, total_rows) values (?::uuid, 'kaucje.pdf', 3)
                returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into deposit_kinds (store_id, code, name, value, first_import_id, last_import_id) values
                    (?::uuid, 70, 'KAUCJA PUSZKA METALOWA', 0.50, ?::uuid, ?::uuid),
                    (?::uuid, 80, 'KAUCJA BUTELKA PET', 0.50, ?::uuid, ?::uuid),
                    (?::uuid, 92, 'KAUCJA BUTELKA SZKLANA', 1.00, ?::uuid, ?::uuid)""",
                storeId, kinds, kinds, storeId, kinds, kinds, storeId, kinds, kinds);
        mvc.perform(put("/api/stores/" + storeId + "/supplier-sale-prices/" + supplierId).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"salePrice\":3.49}"))
                .andExpect(status().isOk());
    }

    @Test
    void matchesInvoiceByNumberAndEntersDelivery() throws Exception {
        String invoiceId = invoice(NUMBER);
        String other = invoice("2040/10/2026/FA");
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);

        mvc.perform(get(path("/" + id + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(invoiceId))
                .andExpect(jsonPath("$[0].numberMatches").value(true));
        String second = confirmedDelivery(null);
        mvc.perform(put(path("/" + second + "/invoice")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"invoiceId\":\"" + invoiceId + "\"}"))
                .andExpect(status().isConflict());
        mvc.perform(put(path("/" + second + "/invoice")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"invoiceId\":\"" + other + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("READY"))
                .andExpect(jsonPath("$.progress.invoiceLinkedManually").value(true));

        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("PREVIEW"));
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skippedDeposits").value(1))
                .andExpect(jsonPath("$.flags.length()").value(0))
                .andExpect(jsonPath("$.invoiceDeposit").value(2.5))
                .andExpect(jsonPath("$.expectedDeposit").value(2.5))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].known").value(true))
                .andExpect(jsonPath("$.lines[0].suggestedPrice").value(3.49))
                .andExpect(jsonPath("$.lines[0].salePrice").value(3.49))
                .andExpect(jsonPath("$.lines[1].salePrice").value(9.99))
                .andReturn().getResponse().getContentAsString();
        List<String> breadFlags = JsonPath.read(proposal, "$.lines[0].flags");
        assertThat(breadFlags).anyMatch(flag -> flag.contains("niższa o 33.3%"));

        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isConflict());
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"no\":2,\"salePrice\":10.49}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("SAVING"))
                .andExpect(jsonPath("$.progress.entryEdits").value(1));
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue where store_id = ?::uuid and folder_key = 'data-entry-xml'""",
                Integer.class, storeId)).isEqualTo(1);
        // Faktura wprowadzona z dostawy ma status „wczytana” w oknie wczytywania faktur.
        assertThat(jdbc.queryForObject("""
                select count(*) from data_entry_invoice_marks where store_id = ?::uuid and invoice_id = ?::uuid
                and kind = 'LOADED' and deleted_at is null""", Integer.class, storeId, invoiceId)).isEqualTo(1);
        // Zmiana cen dopiero po zapisie pliku faktury (test pricesGoAfterInvoiceFile…).
        assertThat(jdbc.queryForObject("select count(*) from data_entry_price_control_files where store_id = ?::uuid",
                Integer.class, storeId)).isZero();
        // Reset całego wprowadzania przed zakończeniem: plik XML niezapisany przez agenta wypada z kolejki.
        mvc.perform(post(path("/" + id + "/entry/reset")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("READY"));
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue where store_id = ?::uuid and folder_key = 'data-entry-xml'
                and removed_at is null""", Integer.class, storeId)).isZero();
    }

    @Test
    void matchesWzWrittenBySupplierAndSkipsInvoiceOfOtherWz() throws Exception {
        String first = invoice("100/12/2026/FA");
        jdbc.update("insert into ksef_invoice_delivery_notes (invoice_id, number) values (?::uuid, ?)", first,
                "DD nr 14803/12/2026/DD (" + day + ")");
        String second = invoice("101/12/2026/FA");
        jdbc.update("insert into ksef_invoice_delivery_notes (invoice_id, number) values (?::uuid, ?)", second,
                "DD nr 14900/12/2026/DD (" + day + ")");

        String matched = confirmedDelivery("WZ 14803/12/2026");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", matched, first);
        // Faktura drugiej wolnej WZ nie pasuje do dostawy z innym numerem, choć jest jedyna wolna z tego dnia.
        String other = confirmedDelivery("15000/12/2026");
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select ksef_invoice_id from deliveries where id = ?::uuid", String.class,
                other)).isNull();
    }

    @Test
    void misreadSellerNipGetsSupplierFromListAndInvoice() throws Exception {
        String invoiceId = invoice("FS 25401/12/MAG/2026");
        String id = confirmedDelivery("FS 25401/12/MAG/2026");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        // Dostawa zgłoszona z NIP-em odczytanym ze zdjęcia z pomyłką w jednej cyfrze, bez dostawcy z listy.
        jdbc.update("""
                update deliveries set ksef_invoice_id = null, supplier_id = null, supplier_recognized = false,
                    supplier_name = 'Piekarnia Sikorra spółka', supplier_nip = '9231674156' where id = ?::uuid""", id);

        invoiceMatching.matchAll();

        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid"
                + " and supplier_id is not null and supplier_nip is null", id, invoiceId);
    }

    @Test
    void secondWzOfSameInvoiceIsSharedAndEnteredWithTheOther() throws Exception {
        String invoiceId = invoice("FV/26/12/M/3946");
        note(invoiceId, "WZ/26/12/8858");
        note(invoiceId, "WZ/26/12/8863");
        note(invoiceId, "WZ/26/12/8870");
        String first = confirmedDelivery("WZ/26/12/8863");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", first, invoiceId);
        String second = confirmedDelivery("WZ/26/12/8858");
        String withShortage = confirmedDelivery("WZ/26/12/8870");
        jdbc.update("""
                update deliveries set quantities_match = false, discrepancy_resolution = 'CORRECTION',
                    discrepancy_note = 'Brak kartonu' where id = ?::uuid""", withShortage);
        invoiceMatching.matchAll();
        mvc.perform(get(path("/" + second)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("SHARED_INVOICE"))
                .andExpect(jsonPath("$.progress.sharedInvoice.id").value(first))
                .andExpect(jsonPath("$.progress.sharedInvoice.invoiceNumber").value("FV/26/12/M/3946"));

        jdbc.update("update deliveries set entry_state = 'ENTERED', entered_at = now() where id = ?::uuid", first);
        invoiceMatching.matchAll();
        mvc.perform(get(path("/" + second)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("ENTERED"))
                .andExpect(jsonPath("$.progress.sharedInvoice.entered").value(true));
        // Z brakiem w towarze ktoś musi sprawdzić, czy korekta obejmuje tę WZ.
        mvc.perform(get(path("/" + withShortage)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("SHARED_INVOICE"));
    }

    /**
     * Ta sama faktura zgłoszona drugi raz innym zapisem numeru: bez „(S)” (Gniezno) i z numerem faktury, gdy pierwsze
     * zgłoszenie miało numer zamówienia (Adkonis). Obie czekałyby na fakturę, którą ma już pierwsza dostawa.
     */
    @Test
    void invoiceReportedAgainUnderOtherNumberIsDuplicate() throws Exception {
        String gniezno = invoice("(S)FS-330946/26/01SP");
        String first = confirmedDelivery("(S)FS-330946/26/01SP");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", first, gniezno);
        jdbc.update("update deliveries set entry_state = 'ENTERED', entered_at = now() where id = ?::uuid", first);
        String again = confirmedDelivery("FS-330946/26/01SP");

        String adkonis = invoice("FS 263/MAG/12/2026");
        String order = confirmedDelivery("Zk 420/12/2026");
        jdbc.update("update deliveries set ksef_invoice_id = ?::uuid where id = ?::uuid", adkonis, order);
        String byInvoice = confirmedDelivery("263/MAG/12/2026");
        // Wolna faktura z tego samego dnia nie może trafić do drugiego zgłoszenia.
        invoice("FS 999/MAG/12/2026");
        invoiceMatching.matchAll();

        mvc.perform(get(path("/" + again)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("DUPLICATE"))
                .andExpect(jsonPath("$.progress.duplicate.id").value(first))
                .andExpect(jsonPath("$.progress.duplicate.entered").value(true));
        mvc.perform(get(path("/" + byInvoice)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("DUPLICATE"))
                .andExpect(jsonPath("$.progress.duplicate.id").value(order))
                .andExpect(jsonPath("$.progress.duplicate.invoiceNumber").value("FS 263/MAG/12/2026"));
    }

    @Test
    void bareNumberMatchesInvoiceUnlessItIsWzOfAnother() throws Exception {
        String own = invoice("FS 190/12/2026");
        note(own, "WZ 189/12/2026");
        String matched = confirmedDelivery("190/12/2026");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", matched, own);

        // FS 266 za WZ 265 i FS 267 za WZ 266: „266/12/2026” może być jednym i drugim.
        String byNumber = invoice("FS 266/12/2026");
        note(byNumber, "WZ 265/12/2026");
        String byNote = invoice("FS 267/12/2026");
        note(byNote, "WZ 266/12/2026");
        String ambiguous = confirmedDelivery("266/12/2026");
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select ksef_invoice_id from deliveries where id = ?::uuid", String.class,
                ambiguous)).isNull();
        // Z „FS” albo „WZ” wiadomo, co to za numer.
        String invoiceNumber = confirmedDelivery("FS 266/12/2026");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", invoiceNumber,
                byNumber);
        String wz = confirmedDelivery("WZ 266/12/2026");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", wz, byNote);
    }

    @Test
    void deliveryWithNameOnlyGetsSellerFromListOrKsef() throws Exception {
        String invoiceId = invoice("IFSTH2600028026");
        note(invoiceId, "31042");
        String id = confirmedDelivery("99999");
        jdbc.update("""
                update deliveries set supplier_id = null, supplier_name = 'SIKORA Piekarnia', supplier_nip = null,
                    document_number = '31042' where id = ?::uuid""", id);
        invoiceMatching.matchAll();
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid"
                + " and supplier_id is not null", id, invoiceId);

        // Bez dostawcy na liście: NIP z faktur KSeF sprzedawcy o tej nazwie.
        String other = invoice("IFSTH2600028027");
        note(other, "31043");
        jdbc.update("update ksef_invoices set seller_nip = '7220002329', seller_name = 'MLEKO SM' where id = ?::uuid",
                other);
        String second = confirmedDelivery("99998");
        jdbc.update("""
                update deliveries set supplier_id = null, supplier_name = 'SM Mleko', supplier_nip = null,
                    document_number = '31043' where id = ?::uuid""", second);
        invoiceMatching.matchAll();
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid"
                + " and supplier_nip = '7220002329'", second, other);
    }

    @Test
    void supplierWithBaseCodeGetsRebilledInvoiceOfBase() throws Exception {
        // Baza SCA PR fakturuje towar dostawcy: jego kod u siebie i numer jego faktury ucięty do 10 znaków.
        String rebilled = invoice("FB/9001/12/2026");
        jdbc.update("""
                update ksef_invoices set seller_nip = '5260001111', seller_name = 'SCA PR POLSKA',
                    base_supplier_code = '09295', base_supplier_invoice = '1505/MAG/1' where id = ?::uuid""", rebilled);
        String id = confirmedDelivery("1505/MAG/12/2026");
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select ksef_invoice_id from deliveries where id = ?::uuid", String.class,
                id)).isNull();

        // Kod z bazy przypisany do dostawcy (po NIP-ie) w oknie „Kody z bazy” Wprowadzania danych.
        jdbc.update("""
                insert into ksef_base_supplier_codes (id, nip, code, name, supplier_nip, supplier_id, created_at)
                values (gen_random_uuid(), ?, '9295', 'Piekarnia Sikora', ?, ?::uuid, now())""",
                nip, SELLER_NIP, supplierId);
        invoiceMatching.matchAll();
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, rebilled);
        mvc.perform(get(path("/" + id + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(rebilled))
                .andExpect(jsonPath("$[0].numberMatches").value(true))
                .andExpect(jsonPath("$[0].baseSupplierInvoice").value("1505/MAG/1"));

        // Refaktura idzie do programu sklepu na dostawcę refaktur bazy 16538, nie na dostawcę dostawy
        // (2026-12-21, sklep 10023: Big Nature).
        jdbc.update("""
                insert into suppliers (id, store_id, code, keyword, name, nip, created_at, updated_at)
                values (gen_random_uuid(), ?::uuid, '16538', 'SCAPR', 'SCAPR DDD16538 BAZA REFAKTURA', '5260001111',
                    now(), now())""", storeId);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                select file_name from store_file_queue where store_id = ?::uuid and folder_key = 'data-entry-xml'""",
                String.class, storeId)).contains("_16538_").doesNotContain("Sikora");
    }

    @Test
    void rebilledInvoiceOfBaseIsNotTakenByDateAlone() throws Exception {
        // 2026-12-19, ARTEK: refaktura bazy za WZ z dnia wcześniej przypięła się do WZ 14755 jako jedyna w ±2 dni.
        jdbc.update("""
                insert into ksef_base_supplier_codes (id, nip, code, name, supplier_nip, supplier_id, created_at)
                values (gen_random_uuid(), ?, '9933', 'ARTEK', ?, ?::uuid, now())""", nip, SELLER_NIP, supplierId);
        String rebilled = invoice("0956382945");
        jdbc.update("""
                update ksef_invoices set seller_nip = '7821977018', seller_name = 'SCA PR POLSKA',
                    base_supplier_code = '09933', base_supplier_invoice = 'F53020/H/2' where id = ?::uuid""", rebilled);

        String id = confirmedDelivery("WZ 14755/01H/2026");
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select ksef_invoice_id from deliveries where id = ?::uuid", String.class,
                id)).isNull();
        mvc.perform(get(path("/" + id + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(rebilled));
    }

    /**
     * 2026-12-29, Waldi: refaktura bazy 0956386413 wystawiona 8 dni po dostawie obejmuje WZ 21565 i 21575 z tego samego
     * dnia, bez ich numerów.
     */
    @Test
    void lateRebilledInvoiceOfTwoWzIsPickedBySupplyDateAndSharedWithTheOther() throws Exception {
        jdbc.update("""
                insert into ksef_base_supplier_codes (id, nip, code, name, supplier_nip, supplier_id, created_at)
                values (gen_random_uuid(), ?, '10831', 'WALDI', ?, ?::uuid, now())""", nip, SELLER_NIP, supplierId);
        jdbc.update("update stores set address = 'ul. Szosa Kisielińska 22, 65-247 Zielona Góra' where id = ?::uuid",
                storeId);
        String rebilled = rebilled("0956386413", 8, day);
        // Towar z innego dnia, wystawiona tak samo późno.
        rebilled("0956386425", 8, day.plusDays(4));
        when(picker.available()).thenReturn(true);
        when(picker.pick(anyList(), anyList())).thenAnswer(call -> {
            List<DeliveryInvoicePicker.Candidate> candidates = call.getArgument(1);
            assertThat(candidates).singleElement().satisfies(candidate -> {
                assertThat(candidate.invoiceNumber()).isEqualTo("0956386413");
                assertThat(candidate.supplyDate()).isEqualTo(day);
            });
            return new DeliveryInvoicePicker.Pick(1, true, "Ilości zgodne");
        });

        String first = confirmedDelivery("21565/12/2026/WZ", "DOCUMENT");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", first, rebilled);
        String second = confirmedDelivery("21575/12/2026/WZ", "DOCUMENT");
        waitFor("select count(*) from deliveries where id = ?::uuid and shared_invoice_id = ?::uuid", second, rebilled);
        mvc.perform(get(path("/" + second)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("SHARED_INVOICE"))
                .andExpect(jsonPath("$.progress.sharedInvoice.id").value(first))
                .andExpect(jsonPath("$.progress.sharedInvoice.invoiceNumber").value("0956386413"));
        mvc.perform(get(path("/" + second + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(rebilled))
                .andExpect(jsonPath("$[0].supplyDate").value(day.toString()))
                .andExpect(jsonPath("$[0].buyerStore", org.hamcrest.Matchers.endsWith("Sklep automatu")))
                .andExpect(jsonPath("$[0].otherStore").value(false))
                .andExpect(jsonPath("$[0].summary.baseSupplierName").value("WALDI"))
                .andExpect(jsonPath("$[0].summary.entered").value(false));

        jdbc.update("update deliveries set entry_state = 'ENTERED', entered_at = now() where id = ?::uuid", first);
        invoiceMatching.matchAll();
        mvc.perform(get(path("/" + second)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("ENTERED"));
    }

    private String rebilled(String number, int issuedAfter, LocalDate supply) {
        String id = invoice(number);
        jdbc.update("""
                update ksef_invoices set seller_nip = '7821977018', seller_name = 'SCA PR POLSKA', issue_date = ?::date,
                    base_supplier_code = '10831', base_supplier_invoice = 'F17976/202',
                    delivery_address = ' ul szosa kisielinska 22 zielona gora ' where id = ?::uuid""",
                day.plusDays(issuedAfter).toString(), id);
        jdbc.update("""
                update ksef_invoice_xml set content = convert_to(replace(convert_from(content, 'UTF8'), '<P_15>',
                    '<OkresFa><P_6_Od>' || ? || '</P_6_Od></OkresFa><P_15>'), 'UTF8') where invoice_id = ?::uuid""",
                supply.toString(), id);
        return id;
    }

    @Test
    void invoiceRejectedByAiIsNotTakenByDateLater() throws Exception {
        // Druga otwarta dostawa blokuje dopasowanie po dacie, AI ze zdjęcia odrzuca jedyną fakturę.
        String other = confirmedDelivery(null);
        String id = confirmedDelivery("WZ 14756/01H/2026", "DOCUMENT");
        when(picker.available()).thenReturn(true);
        when(picker.pick(anyList(), anyList()))
                .thenReturn(new DeliveryInvoicePicker.Pick(0, false, "Brak faktury o kwocie 1416,64 zł"));
        invoice("107/12/2026/FA");
        invoiceMatching.matchAll();
        invoicesByAi.pickAll();
        assertThat(jdbc.queryForObject("select invoice_ai_key is not null and ksef_invoice_id is null from deliveries"
                + " where id = ?::uuid", Boolean.class, id)).isTrue();

        // Tamta znika z otwartych: sama data nie może już przeskoczyć odpowiedzi AI.
        jdbc.update("update deliveries set cancelled_at = now() where id = ?::uuid", other);
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select ksef_invoice_id from deliveries where id = ?::uuid", String.class,
                id)).isNull();
    }

    @Test
    void manualSearchIgnoresMisreadDocumentDate() throws Exception {
        String invoiceId = invoice("FS 1505/MAG/12/2026");
        String id = confirmedDelivery("WZ 1/2026");
        jdbc.update("update deliveries set document_date = '2020-12-14' where id = ?::uuid", id);
        mvc.perform(get(path("/" + id + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(invoiceId));
        jdbc.update("update ksef_invoices set issue_date = '2025-01-10' where id = ?::uuid", invoiceId);
        // Bez szukania lista też nie ma granicy dat, a faktura sprzed lat daje się przypiąć.
        String closer = invoice("FS 1600/MAG/12/2026");
        mvc.perform(get(path("/" + id + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(closer))
                .andExpect(jsonPath("$[1].id").value(invoiceId));
        String old = rebilled("0950000001", 0, day.minusYears(2));
        jdbc.update("update ksef_invoices set issue_date = '2024-12-20' where id = ?::uuid", old);
        jdbc.update("""
                insert into ksef_base_supplier_codes (id, nip, code, name, supplier_nip, created_at)
                values (gen_random_uuid(), ?, '10831', 'WALDI', ?, now())""", nip, SELLER_NIP);
        mvc.perform(get(path("/" + id + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[2].id").value(old));
        mvc.perform(get(path("/" + id + "/invoice-candidates")).param("q", "1505/MAG").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(invoiceId));
        mvc.perform(put(path("/" + id + "/invoice")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"invoiceId\":\"" + invoiceId + "\"}"))
                .andExpect(status().is2xxSuccessful());
        assertThat(jdbc.queryForObject("select ksef_invoice_id::text from deliveries where id = ?::uuid", String.class,
                id)).isEqualTo(invoiceId);
    }

    private void note(String invoiceId, String number) {
        jdbc.update("insert into ksef_invoice_delivery_notes (invoice_id, number) values (?::uuid, ?)", invoiceId,
                number);
    }

    @Test
    void deliveryChangeIsAnnouncedLiveToStore() throws Exception {
        confirmedDelivery("77/12/2026");
        verify(liveEvents, timeout(5_000).atLeastOnce()).publish(eq(UUID.fromString(storeId)), eq("deliveries"),
                anyMap());
    }

    @Test
    void collectiveInvoiceIssuedWeeksAfterWzMatchesByExactWzNumber() throws Exception {
        String later = invoice("69/03/2026/12");
        jdbc.update("update ksef_invoices set issue_date = ?::date where id = ?::uuid", day.plusDays(10).toString(),
                later);
        jdbc.update("insert into ksef_invoice_delivery_notes (invoice_id, number) values (?::uuid, ?)", later,
                "WZ 88/101/2026/12");

        String delivery = confirmedDelivery("88/101/2026/12");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", delivery, later);
    }

    @Test
    void invoiceForOtherStoreOfCompanyIsNotMatched() throws Exception {
        // Sklepy firmy mają jeden NIP; sprzedawca rozróżnia je IDWew. WZ z telefonu jest na fakturze innego sklepu.
        jdbc.update("""
                insert into ksef_internal_ids (id, store_id, internal_id, name, created_at)
                values (gen_random_uuid(), ?::uuid, ?, 'Ten sklep', now())""", storeId, nip + "-35240");
        String other = invoice("FS 91/12/2026");
        jdbc.update("insert into ksef_invoice_internal_ids (invoice_id, internal_id) values (?::uuid, ?)", other,
                nip + "-22400");
        jdbc.update("insert into ksef_invoice_delivery_notes (invoice_id, number) values (?::uuid, ?)", other,
                "WZ 90/12/2026");
        String own = invoice("FS 90/12/2026");
        jdbc.update("insert into ksef_invoice_internal_ids (invoice_id, internal_id) values (?::uuid, ?)", own,
                nip + "-35240");
        jdbc.update("insert into ksef_invoice_delivery_notes (invoice_id, number) values (?::uuid, ?)", own,
                "WZ 89/12/2026");

        String delivery = confirmedDelivery("90/12/2026");
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select ksef_invoice_id::text from deliveries where id = ?::uuid",
                String.class, delivery)).isNotEqualTo(other);
        mvc.perform(get(path("/" + delivery + "/invoice-candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(other))))
                .andExpect(jsonPath("$[*].id", org.hamcrest.Matchers.hasItem(own)));
    }

    @Test
    void twoOpenDeliveriesOfSellerDoNotTakeInvoiceByDate() throws Exception {
        String morning = confirmedDelivery(null);
        String afternoon = confirmedDelivery(null);
        invoice("102/12/2026/FA");
        invoiceMatching.matchAll();
        assertThat(jdbc.queryForObject("select count(*) from deliveries where id in (?::uuid, ?::uuid)"
                + " and ksef_invoice_id is not null", Integer.class, morning, afternoon)).isZero();
    }

    @Test
    void aiPicksInvoiceFromDocumentPhotoWhenSellerHasSeveral() throws Exception {
        invoice("103/12/2026/FA");
        String right = invoice("104/12/2026/FA");
        when(picker.available()).thenReturn(true);
        when(picker.pick(anyList(), anyList())).thenAnswer(call -> {
            List<DeliveryInvoicePicker.Candidate> candidates = call.getArgument(1);
            assertThat(candidates).hasSize(2).allSatisfy(candidate -> assertThat(candidate.lines()).hasSize(3));
            int no = candidates.stream().filter(c -> c.invoiceNumber().equals("104/12/2026/FA")).findFirst()
                    .orElseThrow().no();
            return new DeliveryInvoicePicker.Pick(no, true, "Ilości chleba i bułek zgodne");
        });

        String id = confirmedDelivery(null, "DOCUMENT");
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid"
                + " and invoice_picked_by_ai", id, right);
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.invoicePickedByAi").value(true))
                .andExpect(jsonPath("$.progress.invoiceLinkedManually").value(false))
                .andExpect(jsonPath("$.progress.invoiceAiReason").value("Ilości chleba i bułek zgodne"));
    }

    @Test
    void uncertainAiPickLeavesDeliveryWaitingAndIsNotAskedAgain() throws Exception {
        invoice("105/12/2026/FA");
        invoice("106/12/2026/FA");
        when(picker.available()).thenReturn(true);
        when(picker.pick(anyList(), anyList()))
                .thenReturn(new DeliveryInvoicePicker.Pick(1, false, "dwie faktury mają te same ilości"));

        String id = confirmedDelivery(null, "DOCUMENT");
        waitFor("select count(*) from deliveries where id = ?::uuid and invoice_ai_key is not null", id);
        invoicesByAi.pickAll();
        verify(picker, times(1)).pick(anyList(), anyList());
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.invoice").doesNotExist())
                .andExpect(jsonPath("$.progress.invoiceAiReason").value("Niepewne: dwie faktury mają te same ilości"));
    }

    @Test
    void deliveryInSavingBecomesEnteredWhenInvoiceClosedInStore() throws Exception {
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("SAVING"));
        assertThat(entries.syncEntered()).isZero();

        // Fakturę zamknięto w programie sklepu bez agenta: PZ z jej numerem przyszło w raporcie dokumentów.
        String importId = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'dokumenty.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, supplier_code, supplier_document_number, first_import_id, last_import_id)
                values (?::uuid, 'PZ', '325527', now(), 2, 10, 0, '50', ?, ?::uuid, ?::uuid)""",
                storeId, NUMBER.toLowerCase(), importId, importId);
        events.publishEvent(new DocumentService.DocumentsImported(UUID.fromString(storeId)));
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("ENTERED"));
        // Wprowadzonej dostawy nie da się zresetować ani anulować.
        mvc.perform(post(path("/" + id + "/entry/reset")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(post(path("/" + id + "/cancel")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        // Plik XML, którego agent nie zapisał, nie trafi już do folderu sklepu.
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue where store_id = ?::uuid and folder_key = 'data-entry-xml'
                and removed_at is null""", Integer.class, storeId)).isZero();
    }

    @Test
    void enteredDeliveryLeavesNothingToCloseInDataEntry() throws Exception {
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        UUID xmlItem = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), xmlItem, "data-entry-xml")));
        waitFor("select count(*) from deliveries where id = ?::uuid and close_queued_at is not null", id);
        // Ta sama faktura zapisana też we Wprowadzaniu danych z innym kodem dostawcy i inna faktura tego sprzedawcy.
        jdbc.update("""
                insert into data_entry_invoice_closings (store_id, export_id, supplier_code, document_number,
                    document_date, net_value)
                select store_id, export_id, '16538', document_number, document_date, net_value
                from data_entry_invoice_closings where store_id = ?::uuid and document_number = ?""", storeId, NUMBER);
        UUID otherExport = jdbc.queryForObject("""
                insert into data_entry_xml_exports (store_id, file_name, document_number, document_date, line_count,
                    net_value, content, kind, saved_at)
                values (?::uuid, 'inna.xml', 'INNA/1', current_date, 1, 1, ''::bytea, 'SAVED', now())
                returning id""", UUID.class, storeId);
        jdbc.update("""
                insert into data_entry_invoice_closings (store_id, export_id, supplier_code, document_number,
                    document_date, net_value)
                values (?::uuid, ?, '50', 'INNA/1', current_date, 1)""", storeId, otherExport);
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/invoice-closings").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentNumber").value("INNA/1"));

        // Makro skończyło się bez błędu, ale tej faktury nie zamknęło: dostawa ma błąd, a faktura wraca na listę.
        String stopped = closeJob("Kody utworzone teraz: 0\nBony z listy: 1\n\nBEZ WYNIKU, sprawdź ręcznie:\n"
                + NUMBER + " (dostawca 50)\n\nKoniec listy.");
        endClose(id, stopped);
        waitFor("select count(*) from deliveries where id = ?::uuid and entry_state = 'FAILED'", id);
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/invoice-closings").cookie(owner))
                .andExpect(jsonPath("$.length()").value(3));

        // Makro zamknęło fakturę: znika z listy pod każdym kodem dostawcy, też jako wygenerowana.
        jdbc.update("update data_entry_invoice_closings set generated_at = now() where store_id = ?::uuid"
                + " and document_number = ? and supplier_code <> '16538'", storeId, NUMBER);
        endClose(id, closeJob("Bony z listy: 1\n\nNr BL -> Nr Zamów:\n" + NUMBER + " -> 11798\n\nZamknięte: \n11798 "
                + NUMBER + "\nWszystkie dostawy z listy są zamknięte."));
        waitFor("select count(*) from deliveries where id = ?::uuid and entry_state = 'ENTERED'", id);
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/invoice-closings").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentNumber").value("INNA/1"));
    }

    private String closeJob(String message) {
        return jdbc.queryForObject("""
                insert into agent_macro_jobs (id, store_id, kind, title, macro, item_count, status, result_message,
                    created_at, finished_at)
                values (gen_random_uuid(), ?::uuid, 'INVOICE_CLOSE', 'Zamknij faktury (1)', '#', 1, 'DONE', ?, now(),
                    now()) returning id::text""", String.class, storeId, message);
    }

    private void endClose(String delivery, String job) {
        jdbc.update("update deliveries set entry_state = 'CLOSING', close_job_id = ?::uuid where id = ?::uuid", job,
                delivery);
        transactions.executeWithoutResult(status -> events.publishEvent(new AgentMacroService.MacroEnded(
                UUID.fromString(storeId), UUID.fromString(job), AgentMacroKind.INVOICE_CLOSE, AgentMacroStatus.DONE)));
    }

    @Test
    void invoiceEnteredInStoreBlocksSecondEntry() throws Exception {
        String invoiceId = invoice(NUMBER);
        jdbc.update("insert into ksef_invoice_entries (store_id, invoice_id, entered_at) values (?::uuid, ?::uuid, now())",
                storeId, invoiceId);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("ALREADY_ENTERED"));
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void vegetablesKeepTheirPriceForProducePurchases() throws Exception {
        jdbc.update("update products set nomenclature = '140101' where store_id = ?::uuid and ean = ?", storeId,
                BREAD_EAN);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Double> salePrice = JsonPath.read(proposal, "$.lines[?(@.ean == '" + BREAD_EAN + "')].salePrice");
        List<Object> suggested = JsonPath.read(proposal, "$.lines[?(@.ean == '" + BREAD_EAN + "')].suggestedPrice");
        List<List<String>> flags = JsonPath.read(proposal, "$.lines[?(@.ean == '" + BREAD_EAN + "')].flags");
        assertThat(salePrice).containsExactly(2.5);
        assertThat(suggested).containsExactly((Object) null);
        assertThat(flags.getFirst()).noneMatch(flag -> flag.startsWith("Cena sprzedaży poniżej"));
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());

        // Agent zapisał plik XML: warzywo czeka w Kontroli cen zakupów świeżych z ceną sugerowaną z marży.
        UUID xmlItem = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), xmlItem, "data-entry-xml")));
        waitFor("""
                select count(*) from produce_lines l join produce_batches b on b.id = l.batch_id
                where b.store_id = ?::uuid and b.source = 'INVOICE' and l.ean = ?""", storeId, BREAD_EAN);
        mvc.perform(get("/api/stores/" + storeId + "/produce").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batches.length()").value(1))
                .andExpect(jsonPath("$.batches[0].source").value("INVOICE"))
                .andExpect(jsonPath("$.batches[0].lines.length()").value(1))
                .andExpect(jsonPath("$.batches[0].lines[0].ean").value(BREAD_EAN))
                .andExpect(jsonPath("$.batches[0].lines[0].salePrice").value(2.5));
    }

    @Test
    void invoiceOfBakeryCreatesDeliveryToConfirmAndAllArticlesWaitForPriceCheck() throws Exception {
        // Piekarnia przywozi na WZ, a fakturę za całość wystawia do KSeF: bez zgłoszenia z telefonu.
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(put(path("/settings/suppliers/" + supplierId)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"invoiceDeliveries\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suppliers[0].invoiceDeliveries").value(true))
                .andExpect(jsonPath("$.suppliers[0].autoEntry").value(false));
        String invoiceId = invoice(NUMBER);
        fromInvoices.createAll();
        fromInvoices.createAll();
        assertThat(jdbc.queryForObject("select count(*) from deliveries where store_id = ?::uuid", Integer.class,
                storeId)).isEqualTo(1);
        String id = jdbc.queryForObject("""
                select id::text from deliveries where store_id = ?::uuid and kind = 'INVOICE' and status = 'NEW'
                and ksef_invoice_id = ?::uuid and document_number = ?""", String.class, storeId, invoiceId, NUMBER);

        mvc.perform(post(path("/" + id + "/confirm")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.progress.stage").value("READY"));
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        // Ceny wszystkich artykułów z kartoteki zostają, ustala je Kontrola cen zakupów świeżych.
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fresh").value(true))
                .andExpect(jsonPath("$.lines[0].salePrice").value(2.5))
                .andExpect(jsonPath("$.lines[0].suggestedPrice").value(nullValue()))
                .andExpect(jsonPath("$.lines[1].salePrice").value(9.99));
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        UUID xmlItem = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), xmlItem, "data-entry-xml")));
        waitFor("""
                select count(*) from produce_lines l join produce_batches b on b.id = l.batch_id
                where b.store_id = ?::uuid and b.all_articles and l.ean = ?""", storeId, ROLL_EAN);
        mvc.perform(get("/api/stores/" + storeId + "/produce").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batches.length()").value(1))
                .andExpect(jsonPath("$.batches[0].lines.length()").value(2));

        // Anulowana dostawa z faktury nie wraca jako nowa.
        String cancelled = invoice("2041/10/2026/FA");
        fromInvoices.createAll();
        String second = jdbc.queryForObject("select id::text from deliveries where ksef_invoice_id = ?::uuid",
                String.class, cancelled);
        mvc.perform(post(path("/" + second + "/cancel")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        fromInvoices.createAll();
        assertThat(jdbc.queryForObject("select count(*) from deliveries where ksef_invoice_id = ?::uuid",
                Integer.class, cancelled)).isEqualTo(1);
    }

    @Test
    void phoneCannotSendInvoiceDelivery() throws Exception {
        mvc.perform(post(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"" + UUID.randomUUID() + "\",\"kind\":\"INVOICE\",\"supplierId\":\""
                                + supplierId + "\",\"photoIds\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void newArticlesFromInvoiceWaitForPriceCheckWithoutItm8() throws Exception {
        // Nowy artykuł (nie ma go w kartotece, szkic czeka na import) z rejonu warzyw i z rejonu poza kontrolą cen.
        ExportRequest.Row vegetable = new ExportRequest.Row(null, "5901234123457", new java.math.BigDecimal("4"),
                new java.math.BigDecimal("3.10"), "KG", "POMIDOR MALINOWY", null, new java.math.BigDecimal("5"),
                new java.math.BigDecimal("6.99"), null, "140201", "KG", null, null, false);
        ExportRequest.Row other = new ExportRequest.Row(null, "5901234123464", java.math.BigDecimal.ONE,
                java.math.BigDecimal.TEN, "SZT", "PROSZEK", null, new java.math.BigDecimal("23"),
                new java.math.BigDecimal("19.99"), null, "510101", "SZT", null, null, false);
        ExportRequest request = new ExportRequest(null, "FV/NOWE/1", "Hurtownia", null, LocalDate.now(), null,
                List.of(vegetable, other));
        UUID exportId = jdbc.queryForObject("""
                insert into data_entry_xml_exports (store_id, file_name, document_number, document_date, line_count,
                    net_value, content, kind)
                values (?::uuid, 'nowe.xml', 'FV/NOWE/1', current_date, 2, 22.40, ''::bytea, 'SAVED') returning id""",
                UUID.class, storeId);
        transactions.executeWithoutResult(status -> events.publishEvent(new DataEntryXmlService.XmlSaved(
                UUID.fromString(storeId), exportId, "FV/NOWE/1", LocalDate.now(), "Hurtownia", request,
                null)));
        waitFor("""
                select count(*) from produce_lines l join produce_batches b on b.id = l.batch_id
                where b.store_id = ?::uuid and l.ean = '5901234123457' and l.itm8 is null""", storeId);
        mvc.perform(get("/api/stores/" + storeId + "/produce").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batches[0].lines.length()").value(1))
                .andExpect(jsonPath("$.batches[0].lines[0].name").value("POMIDOR MALINOWY"))
                .andExpect(jsonPath("$.batches[0].lines[0].newArticle").value(true))
                .andExpect(jsonPath("$.batches[0].lines[0].itm8").value(nullValue()))
                .andExpect(jsonPath("$.batches[0].lines[0].salePrice").value(6.99));
    }

    @Test
    void sameArticleFromTwoInvoicesShowsOnceInNewerDeliveryWithTheOtherBelow() throws Exception {
        // Ten sam nowy artykuł na dwóch fakturach: w tabeli raz, w nowszej, a pod nim ilość, zakup i dostawca starszej.
        savedInvoice("FV/A/1", "Hurtownia A", LocalDate.now().minusDays(1), "4", "3.10");
        savedInvoice("FV/B/2", "Hurtownia B", LocalDate.now(), "6", "2.90");
        mvc.perform(get("/api/stores/" + storeId + "/produce").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batches.length()").value(1))
                .andExpect(jsonPath("$.batches[0].documentNumber").value("FV/B/2"))
                .andExpect(jsonPath("$.batches[0].lines.length()").value(1))
                .andExpect(jsonPath("$.batches[0].lines[0].quantity").value(6))
                .andExpect(jsonPath("$.batches[0].lines[0].otherDeliveries.length()").value(1))
                .andExpect(jsonPath("$.batches[0].lines[0].otherDeliveries[0].documentNumber").value("FV/A/1"))
                .andExpect(jsonPath("$.batches[0].lines[0].otherDeliveries[0].supplierName").value("Hurtownia A"))
                .andExpect(jsonPath("$.batches[0].lines[0].otherDeliveries[0].quantity").value(4))
                .andExpect(jsonPath("$.batches[0].lines[0].otherDeliveries[0].purchaseNet").value(3.1));
    }

    @Test
    void articleOutsideFreshNomenclatureLeavesPriceCheck() throws Exception {
        jdbc.update("update products set nomenclature = '140101' where store_id = ?::uuid and ean = ?", storeId,
                BREAD_EAN);
        ExportRequest.Row row = new ExportRequest.Row(null, BREAD_EAN, BigDecimal.TEN, new BigDecimal("1.20"), "SZT",
                "CHLEB", null, new BigDecimal("5"), new BigDecimal("2.50"), null, "140101", "SZT", null, null, true);
        publishSaved("FV/C/3", "Piekarnia", LocalDate.now(), row);
        mvc.perform(get("/api/stores/" + storeId + "/produce").cookie(owner))
                .andExpect(jsonPath("$.batches.length()").value(1));
        // Kartoteka ma go teraz poza 14, 24 i 46: znika z kontroli, mimo że jest na fakturze.
        jdbc.update("update products set nomenclature = '510101' where store_id = ?::uuid and ean = ?", storeId,
                BREAD_EAN);
        mvc.perform(get("/api/stores/" + storeId + "/produce").cookie(owner))
                .andExpect(jsonPath("$.batches.length()").value(0));
    }

    private void savedInvoice(String number, String supplier, LocalDate date, String quantity, String purchase)
            throws InterruptedException {
        publishSaved(number, supplier, date, new ExportRequest.Row(null, "5901234123457", new BigDecimal(quantity),
                new BigDecimal(purchase), "KG", "POMIDOR MALINOWY", null, new BigDecimal("5"),
                new BigDecimal("6.99"), null, "140201", "KG", null, null, false));
    }

    private void publishSaved(String number, String supplier, LocalDate date, ExportRequest.Row row)
            throws InterruptedException {
        ExportRequest request = new ExportRequest(null, number, supplier, null, date, null, List.of(row));
        UUID exportId = jdbc.queryForObject("""
                insert into data_entry_xml_exports (store_id, file_name, document_number, document_date, line_count,
                    net_value, content, kind)
                values (?::uuid, 'f.xml', ?, ?, 1, 1, ''::bytea, 'SAVED') returning id""",
                UUID.class, storeId, number, date);
        transactions.executeWithoutResult(status -> events.publishEvent(new DataEntryXmlService.XmlSaved(
                UUID.fromString(storeId), exportId, number, date, supplier, request, null)));
        waitFor("""
                select count(*) from produce_batches b join data_entry_xml_exports x on x.id = b.xml_export_id
                where x.id = ?""", exportId);
    }

    @Test
    void deliveryWithUnconfirmedNewArticlesIsNotClosedWithoutConfirmation() throws Exception {
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        UUID xmlItem = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), xmlItem, "data-entry-xml")));
        waitFor("select count(*) from deliveries where id = ?::uuid and close_queued_at is not null", id);
        // Faktura z kolejki zamknięć ma nowe artykuły, których nikt nie potwierdził (plik CADBEZP niewczytany).
        String closing = jdbc.queryForObject("""
                select id::text from data_entry_invoice_closings where store_id = ?::uuid and document_number = ?
                and deleted_at is null""", String.class, storeId, NUMBER);
        String export = jdbc.queryForObject("""
                insert into product_file_exports (id, store_id, file_name, content_sha256, articles, created_at)
                values (gen_random_uuid(), ?::uuid, 'CADBEZP_test.xls', 'x', '{}', now()) returning id::text""",
                String.class, storeId);
        jdbc.update("update data_entry_invoice_closings set new_articles_export_id = ?::uuid where id = ?::uuid",
                export, closing);
        jdbc.update("update data_entry_price_control_files set loaded_at = now() where store_id = ?::uuid", storeId);

        // Godzinne makro zamknięć jej nie zamyka, a dostawa dostaje opis, co zrobić.
        entries.closeQueued();
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("FAILED"))
                .andExpect(jsonPath("$.progress.entryError").value(containsString("nie są potwierdzone")));
        // Ręczne zamknięcie i makro z okna „Zamknij faktury” bez potwierdzenia też nie.
        mvc.perform(post(path("/" + id + "/entry/close")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.newArticlesPending").value(true));
        mvc.perform(post("/api/stores/" + storeId + "/data-entry/invoice-closings/generated").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"" + closing + "\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.newArticlesPending").value(true));
        assertThat(jdbc.queryForObject("""
                select new_articles_confirmed_at is null and generated_at is null from data_entry_invoice_closings
                where id = ?::uuid""", Boolean.class, closing)).isTrue();

        // Pracownik potwierdził, że artykuły są w programie sklepu: zamknięcie rusza (tu bez komputera sklepu).
        mvc.perform(post(path("/" + id + "/entry/close")).param("articlesConfirmed", "true").cookie(owner)
                        .with(csrf()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                select new_articles_confirmed_at is not null from data_entry_invoice_closings where id = ?::uuid""",
                Boolean.class, closing)).isTrue();
    }

    @Test
    void closeTakesQueueEntryOfSameInvoiceWithOlderFile() throws Exception {
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        UUID xmlItem = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), xmlItem, "data-entry-xml")));
        waitFor("select count(*) from deliveries where id = ?::uuid and close_queued_at is not null", id);
        jdbc.update("update data_entry_price_control_files set loaded_at = now() where store_id = ?::uuid", storeId);
        // Kolejka jak po wcześniejszym zapisie tej faktury we Wprowadzaniu danych: inny plik, już zamykany i usunięty.
        String closing = jdbc.queryForObject("""
                select id::text from data_entry_invoice_closings where store_id = ?::uuid and document_number = ?""",
                String.class, storeId, NUMBER);
        String deliveryExport = jdbc.queryForObject(
                "select export_id::text from data_entry_invoice_closings where id = ?::uuid", String.class, closing);
        String olderExport = jdbc.queryForObject("""
                insert into data_entry_xml_exports (id, store_id, invoice_id, file_name, document_number,
                    document_date, supplier_name, supplier_nip, line_count, net_value, content, created_by,
                    created_at, kind, saved_at)
                select gen_random_uuid(), store_id, invoice_id, file_name, document_number, document_date,
                    supplier_name, supplier_nip, line_count, net_value, content, created_by, created_at - interval '1 day',
                    kind, saved_at - interval '1 day'
                from data_entry_xml_exports where id = ?::uuid returning id::text""", String.class, deliveryExport);
        jdbc.update("""
                update data_entry_invoice_closings set export_id = ?::uuid, generated_at = now(), deleted_at = now()
                where id = ?::uuid""", olderExport, closing);

        // Godzinne makro bierze ten wpis: wraca do kolejki z plikiem dostawy zamiast „Faktury nie ma w kolejce”.
        entries.closeQueued();
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.entryError").value(not(containsString("kolejce zamknięć"))));
        assertThat(jdbc.queryForObject("""
                select export_id::text from data_entry_invoice_closings where id = ?::uuid and deleted_at is null""",
                String.class, closing)).isEqualTo(deliveryExport);
    }

    @Test
    void pricesGoAfterInvoiceFileAndCloseWaitsForThemThenXmlCanBeRegenerated() throws Exception {
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        // Chleb zmienia cenę, ale zmiana cen czeka na zapis pliku faktury.
        assertThat(jdbc.queryForObject("select count(*) from data_entry_price_control_files where store_id = ?::uuid",
                Integer.class, storeId)).isZero();
        UUID xmlItem = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), xmlItem, "data-entry-xml")));
        waitFor("select count(*) from deliveries where id = ?::uuid and close_queued_at is not null", id);
        assertThat(jdbc.queryForList("""
                select f.content from deliveries d join data_entry_price_control_files f on f.id = d.price_file_id
                where d.id = ?::uuid""", byte[].class, id)).singleElement().satisfies(content -> assertThat(
                        new String(content, StandardCharsets.ISO_8859_1)).contains(BREAD_EAN));

        // Bez wczytanej zmiany cen nie ma zgody na zamknięcie: makro zostawia dostawę w kolejce.
        entries.closeQueued();
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("WAITING_PRICES"));
        mvc.perform(post(path("/" + id + "/entry/close")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        jdbc.update("update data_entry_price_control_files set loaded_at = now() where store_id = ?::uuid", storeId);
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("CLOSE_QUEUED"));

        // Zmiana cen nie weszła mimo makr: błąd z opisem zamiast czekania bez końca.
        UUID priceFile = jdbc.queryForObject("select price_file_id from deliveries where id = ?::uuid", UUID.class, id);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new PriceControlMacroService.NotLoaded(UUID.fromString(storeId), priceFile)));
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("FAILED"))
                .andExpect(jsonPath("$.progress.entryError").value(containsString("Zapisz ponownie")));

        // Błąd makra zamknięcia: nowy plik XML, a wpis w kolejce zamknięć wskazuje nowy plik.
        jdbc.update("update deliveries set entry_state = 'FAILED', close_queued_at = null where id = ?::uuid", id);
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.xmlRegenerable").value(true));
        mvc.perform(post(path("/" + id + "/entry/xml")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("SAVING"));
        UUID secondXml = jdbc.queryForObject("select xml_queue_item_id from deliveries where id = ?::uuid", UUID.class,
                id);
        assertThat(secondXml).isNotEqualTo(xmlItem);
        transactions.executeWithoutResult(status -> events.publishEvent(
                new StoreFileQueueService.FileSavedByAgent(UUID.fromString(storeId), secondXml, "data-entry-xml")));
        waitFor("select count(*) from deliveries where id = ?::uuid and close_queued_at is not null", id);
        assertThat(jdbc.queryForObject("select count(*) from data_entry_price_control_files where store_id = ?::uuid",
                Integer.class, storeId)).isEqualTo(1);
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("CLOSE_QUEUED"));
    }

    @Test
    void listShowsDeliveryQueuedForCloseWithoutPriceChanges() throws Exception {
        String invoiceId = invoice(NUMBER);
        String id = confirmedDelivery(NUMBER);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        // Faktura bez zmian cen: dostawa czeka na zamknięcie i nie ma pliku zmiany cen.
        jdbc.update("""
                update deliveries set entry_state = 'SAVING', close_queued_at = now(), price_file_id = null
                where id = ?::uuid""", id);
        mvc.perform(get(path("")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"stage\":\"CLOSE_QUEUED\"")));
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("CLOSE_QUEUED"));
    }

    @Test
    void invoiceFileWaitsForNewArticlesInStoreProgram() throws Exception {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 3, 3, 0, 0) returning id""", String.class, storeId);
        for (String[] item : new String[][] {{"30", "REGION", "30_NAPOJE"}, {"3001", "FAMILY", "PIWO"},
                {"300101", "SUBFAMILY", "PIWO JASNE"}}) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, name, last_import_id, parent_id)
                    values (?::uuid, ?, ?, ?, ?::uuid, (select n.id from nomenclatures n
                        where n.store_id = ?::uuid and n.code = left(?, length(?) - 2)))""",
                    storeId, item[0], item[1], item[2], nomenclatureImport, storeId, item[0], item[0]);
        }
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        String can = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>PIWO JASNE PUSZKA 0,5L</P_7><GTIN>5901234123457"
                + "</GTIN><P_8A>SZT</P_8A><P_8B>24</P_8B><P_9A>2.00</P_9A><P_11>48.00</P_11><P_12>23</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, can, "75.50");
        List<Integer> newLines = JsonPath.read(mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$.lines[?(@.known == false)].no");
        String accepted = mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"no\":" + newLines.getFirst()
                                + ",\"subfamilyCode\":\"300101\",\"salePrice\":3.99,\"name\":\"PIWO JASNE 500ML\"}]}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(accepted, "$.progress.stage")).as(accepted).isEqualTo("WAITING_ARTICLES");
        // Najpierw sam plik nowych artykułów: pliku faktury program sklepu nie może jeszcze dostać.
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue where store_id = ?::uuid and folder_key = 'data-entry-xml'""",
                Integer.class, storeId)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue f join deliveries d on d.product_file_item_id = f.id
                where d.id = ?::uuid""", Integer.class, id)).isEqualTo(1);

        mvc.perform(post(path("/" + id + "/entry/close")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.newArticlesPending").value(true));
        // Pracownik potwierdził artykuły (makro nie ruszyło): dopiero teraz plik faktury.
        mvc.perform(post(path("/" + id + "/entry/close")).param("articlesConfirmed", "true").cookie(owner)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("SAVING"));
        assertThat(jdbc.queryForObject("""
                select count(*) from store_file_queue f join deliveries d on d.xml_queue_item_id = f.id
                where d.id = ?::uuid and f.folder_key = 'data-entry-xml'""", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from product_drafts where store_id = ?::uuid and ean = '5901234123457'""",
                Integer.class, storeId)).isEqualTo(1);
    }

    @Test
    void bargainPurchaseOfNewArticleIsPricedLikeSimilarArticles() throws Exception {
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "44444441", "5900000000441", "PIWO JASNE A 0,5L", "5.0000", "8.99");
        product(productImport, "44444442", "5900000000442", "PIWO JASNE B 0,5L", "6.0000", "9.99");
        product(productImport, "44444443", "5900000000443", "PIWO JASNE C 0,5L", "6.5000", "10.99");
        jdbc.update("""
                update products set supplier = 'Piekarnia Sikora', nomenclature = '300101'
                where store_id = ?::uuid and itm8 like '4444444_'""", storeId);
        String beer = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>PIWO JASNE PUSZKA 0,5L</P_7><GTIN>5901234123457"
                + "</GTIN><P_8A>SZT</P_8A><P_8B>24</P_8B><P_9A>0.10</P_9A><P_11>2.40</P_11><P_12>23</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, beer, "29.90");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                // Stała cena dostawcy ma pierwszeństwo przed ceną podobnych artykułów.
                .andExpect(jsonPath("$.lines[2].salePrice").value(3.49))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.lines[2].flags");
        assertThat(flags).anyMatch(flag -> flag.startsWith("Cena zakupu 0,10 zł to mniej niż połowa"));
        int no = JsonPath.read(proposal, "$.lines[2].no");

        jdbc.update("update supplier_sale_prices set deleted_at = now() where store_id = ?::uuid", storeId);
        // Bez podrodziny (model nie odpowiedział) ceny nie ma, po jej wyborze jak u podobnych.
        mvc.perform(get(path("/" + id + "/entry/lines/" + no + "/price")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salePrice").value(nullValue()));
        mvc.perform(get(path("/" + id + "/entry/lines/" + no + "/price")).param("subfamily", "300101").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestedPrice").value(9.99))
                .andExpect(jsonPath("$.salePrice").value(9.99));
        // Normalna cena zakupu: zostaje cena z marży (tu podrodzina jej nie ma).
        mvc.perform(get(path("/" + id + "/entry/lines/" + no + "/price")).param("subfamily", "300101")
                        .param("unitNet", "5.50").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestedPrice").value(nullValue()));
    }

    private static final String KETCHUP_EAN = "5901234123457";
    private static final String OIL_EAN = "5900000000482";

    /** Kuchnia: dostawca ma w podrodzinie 366006 kupowany olej bez sprzedaży i nowy ketchup 5 kg na fakturze. */
    private String kitchenPreview(boolean oilSold) throws Exception {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 3, 3, 0, 0) returning id""", String.class, storeId);
        for (String[] item : new String[][] {{"36", "REGION", "GARMAZ"}, {"3660", "FAMILY", "DANIA GOTOWE TRAD"},
                {"366006", "SUBFAMILY", "INNE"}}) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, name, last_import_id, parent_id)
                    values (?::uuid, ?, ?, ?, ?::uuid, (select n.id from nomenclatures n
                        where n.store_id = ?::uuid and n.code = left(?, length(?) - 2)))""",
                    storeId, item[0], item[1], item[2], nomenclatureImport, storeId, item[0], item[0]);
        }
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "0000099025987", OIL_EAN, "OLEJ RZEPAKOWY 5L GARMAZ", "30.00", "85.99");
        jdbc.update("update products set nomenclature = '36 60 06' where store_id = ?::uuid and itm8 = '0000099025987'",
                storeId);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'dokumenty.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, storeId);
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, supplier_code, supplier_name, line_count,
                    purchase_value, sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', '77', ?::date - 20, '00050', 'PIEKARNIA SIKORA', 1, 300, 0, ?::uuid, ?::uuid)
                returning id::text""", String.class, storeId, day.toString(), documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, name, quantity, purchase_price,
                    purchase_value, supplier_code, supplier_name)
                values (?::uuid, 1, '0000099025987', ?, 'OLEJ RZEPAKOWY 5L GARMAZ', 10, 30, 300, '00050',
                    'PIEKARNIA SIKORA')""", document, OIL_EAN);
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, period_from, period_to, total_rows, created_count,
                    existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', ?::date - 5, ?::date - 1, 1, 1, 0, 0) returning id::text""", String.class, storeId, day.toString(),
                day.toString());
        // Bez raportu sprzedaży brak sprzedaży nic nie znaczy, więc sklep ma zawsze sprzedany chleb.
        for (String[] sold : oilSold ? new String[][] {{"11111111", BREAD_EAN}, {"0000099025987", OIL_EAN}}
                : new String[][] {{"11111111", BREAD_EAN}}) {
            jdbc.update("""
                    insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross,
                        vat_value, margin_value, margin_percent, import_id)
                    values (?::uuid, ?::date - 1, ?, ?, 2, 6, 10, 1, 3, 30, ?::uuid)""",
                    storeId, day.toString(), sold[0], sold[1], salesImport);
        }
        when(assistant.available()).thenReturn(true);
        when(assistant.kitchen(any(), any(), any())).thenAnswer(call -> {
            List<String> examples = call.getArgument(1);
            List<DeliveryEntryAssistant.KitchenQuestion> questions = call.getArgument(2);
            assertThat(examples).containsExactly("OLEJ RZEPAKOWY 5L GARMAZ");
            return Map.of(questions.getFirst().no(), "opakowanie gastronomiczne 5 kg");
        });
        return enteredPreview(NUMBER, kitchenLines(), "91.00");
    }

    private static String kitchenLines() {
        return "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>OLEJ RZEPAKOWY 5L</P_7><GTIN>" + OIL_EAN
                + "</GTIN><P_8A>SZT</P_8A><P_8B>1</P_8B><P_9A>30.00</P_9A><P_11>30.00</P_11><P_12>5</P_12></FaWiersz>"
                + "<FaWiersz><NrWierszaFa>5</NrWierszaFa><P_7>KETCHUP LAGODNY 5KG</P_7><GTIN>" + KETCHUP_EAN
                + "</GTIN><P_8A>SZT</P_8A><P_8B>1</P_8B><P_9A>33.50</P_9A><P_11>33.50</P_11><P_12>8</P_12></FaWiersz>";
    }

    @Test
    void articlesForKitchenAreMarkedPricedWithKitchenMarginAndRemembered() throws Exception {
        String id = kitchenPreview(false);
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].kitchen").value(nullValue()))
                .andExpect(jsonPath("$.lines[2].itm8").value("0000099025987"))
                .andExpect(jsonPath("$.lines[2].kitchen.marked").value(true))
                .andExpect(jsonPath("$.lines[2].flags").isEmpty())
                .andExpect(jsonPath("$.lines[3].known").value(false))
                .andExpect(jsonPath("$.lines[3].kitchen.marked").value(true))
                .andExpect(jsonPath("$.lines[3].kitchen.reason").value("AI: opakowanie gastronomiczne 5 kg"))
                .andExpect(jsonPath("$.lines[3].subfamilyCode").value("366006"))
                .andExpect(jsonPath("$.lines[3].priceSource").value("Marża produktów na kuchnię 60%"))
                .andReturn().getResponse().getContentAsString();
        // Marża 60% zamiast stałej ceny dostawcy (3,49 zł); AI jest do sprawdzenia, więc automat stoi.
        assertThat(((Number) JsonPath.read(proposal, "$.lines[3].margin")).doubleValue()).isBetween(60.0, 62.0);
        List<String> flags = JsonPath.read(proposal, "$.lines[3].flags");
        assertThat(flags).anyMatch(flag -> flag.contains("na kuchnię"));

        // Olej człowiek uznał za zwykły towar, ketchup zostaje na kuchnię.
        acceptEntry(id, "{\"lines\":[{\"no\":3,\"kitchen\":false}]}");
        assertThat(jdbc.queryForList("select ean || ' ' || kitchen from kitchen_article_choices where store_id = "
                + "?::uuid and replaced_at is null order by ean", String.class, storeId))
                .containsExactly(OIL_EAN + " false", KETCHUP_EAN + " true");

        // Następna faktura: wybory z pamięci, bez pytania AI i bez uwagi.
        org.mockito.Mockito.clearInvocations(assistant);
        String next = enteredPreview("2040/10/2026/FA", kitchenLines(), "91.00");
        proposal = mvc.perform(get(path("/" + next + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[2].kitchen").value(nullValue()))
                .andExpect(jsonPath("$.lines[3].kitchen.reason").value("Zapamiętane z wcześniejszej dostawy"))
                .andReturn().getResponse().getContentAsString();
        flags = JsonPath.read(proposal, "$.lines[3].flags");
        assertThat(flags).noneMatch(flag -> flag.contains("na kuchnię"));
        org.mockito.Mockito.verify(assistant, org.mockito.Mockito.never()).kitchen(any(), any(), any());
    }

    @Test
    void soldArticleOfKitchenSubfamilyIsNotForKitchen() throws Exception {
        String id = kitchenPreview(true);
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[2].kitchen").value(nullValue()))
                .andExpect(jsonPath("$.lines[3].kitchen").value(nullValue()));
        org.mockito.Mockito.verify(assistant, org.mockito.Mockito.never()).kitchen(any(), any(), any());
    }

    @Test
    void unmarkedKitchenArticleNeedsOtherSubfamily() throws Exception {
        String id = kitchenPreview(false);
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"no\":4,\"kitchen\":false}]}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from kitchen_article_choices where store_id = ?::uuid",
                Integer.class, storeId)).isZero();
    }

    @Test
    void uncertainSubfamilyGoesToSecondQuestionAndStaysToCheck() throws Exception {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 4, 4, 0, 0) returning id""", String.class, storeId);
        for (String[] item : new String[][] {{"30", "REGION", "30_NAPOJE"}, {"3001", "FAMILY", "PIWO"},
                {"300101", "SUBFAMILY", "PIWO JASNE"}, {"300102", "SUBFAMILY", "PIWO SMAKOWE"}}) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, name, last_import_id, parent_id)
                    values (?::uuid, ?, ?, ?, ?::uuid, (select n.id from nomenclatures n
                        where n.store_id = ?::uuid and n.code = left(?, length(?) - 2)))""",
                    storeId, item[0], item[1], item[2], nomenclatureImport, storeId, item[0], item[0]);
        }
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "44444451", "5900000000451", "PIWO JASNE PUSZKA A 0,5L", "2.00", "3.99");
        product(productImport, "44444452", "5900000000452", "PIWO JASNE PUSZKA B 0,5L", "2.10", "4.29");
        jdbc.update("update products set nomenclature = '30 01 01' where store_id = ?::uuid and itm8 = '44444451'",
                storeId);
        jdbc.update("update products set nomenclature = '30 01 02' where store_id = ?::uuid and itm8 = '44444452'",
                storeId);
        // Pierwsze zapytanie niepewne: dwie podrodziny bez wybranej.
        doAnswer(call -> {
            SuggestionRequest request = call.getArgument(1);
            return new SuggestionResponse(true, null, request.items().stream()
                    .map(item -> new SuggestionResponse.Suggestion(item.key(), null, "PIWO JASNE PUSZKA 500ML", null,
                            "L", new BigDecimal("0.500"), false, null, SuggestionStatus.TO_CHECK,
                            new BigDecimal("0.5"), List.of(
                                    new SuggestionResponse.Proposal("300101",
                                            List.of(SuggestionResponse.Source.MODEL)),
                                    new SuggestionResponse.Proposal("300102",
                                            List.of(SuggestionResponse.Source.NAMES))),
                            true))
                    .toList(), null);
        }).when(suggestionService).suggest(any(), any(), any());
        when(assistant.available()).thenReturn(true);
        List<DeliveryEntryAssistant.SubfamilyQuestion> asked = new java.util.ArrayList<>();
        when(assistant.subfamilies(any(), any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.SubfamilyQuestion> questions = call.getArgument(1);
            asked.addAll(questions);
            return Map.of(questions.getFirst().no(),
                    new DeliveryEntryAssistant.SubfamilyChoice("300102", "smak w nazwie"));
        });
        String beer = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>PIWO JASNE PUSZKA 0,5L</P_7><GTIN>5901234123457"
                + "</GTIN><P_8A>SZT</P_8A><P_8B>24</P_8B><P_9A>2.00</P_9A><P_11>48.00</P_11><P_12>23</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, beer, "75.50");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[2].known").value(false))
                .andExpect(jsonPath("$.lines[2].subfamilyCode").value("300102"))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.lines[2].flags");
        assertThat(flags).anyMatch(flag -> flag.startsWith("Nowy artykuł: podrodzinę 300102 wybrało AI z 2 propozycji"));
        assertThat(flags).noneMatch(flag -> flag.equals("Nowy artykuł: wybierz podrodzinę"));
        assertThat(asked).hasSize(1);
        assertThat(asked.getFirst().options()).extracting(DeliveryEntryAssistant.SubfamilyOption::path)
                .contains("30 30_NAPOJE > 3001 PIWO > 300102 PIWO SMAKOWE");
        assertThat(asked.getFirst().options()).allMatch(option -> !option.examples().isEmpty());
    }

    /**
     * „Załóż kartotekę” z asystenta liczy się jak nowy artykuł z dostawy: cena sztuki z kartonu, niepewna podrodzina
     * drugim zapytaniem, dostawca, VAT, cena i kaucja z faktury; z fakturą bez kodów po nazwie, też do sprawdzenia.
     */
    @Test
    void assistantArticleDraftIsFilledLikeDeliveryLine() throws Exception {
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 4, 4, 0, 0) returning id""", String.class, storeId);
        for (String[] item : new String[][] {{"30", "REGION", "30_NAPOJE"}, {"3001", "FAMILY", "PIWO"},
                {"300101", "SUBFAMILY", "PIWO JASNE"}, {"300102", "SUBFAMILY", "PIWO SMAKOWE"}}) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, name, last_import_id, parent_id)
                    values (?::uuid, ?, ?, ?, ?::uuid, (select n.id from nomenclatures n
                        where n.store_id = ?::uuid and n.code = left(?, length(?) - 2)))""",
                    storeId, item[0], item[1], item[2], nomenclatureImport, storeId, item[0], item[0]);
        }
        doAnswer(call -> {
            SuggestionRequest request = call.getArgument(1);
            return new SuggestionResponse(true, null, request.items().stream()
                    .map(item -> new SuggestionResponse.Suggestion(item.key(), null, "PIWO JASNE PUSZKA 500ML", "MARKA",
                            "L", new BigDecimal("0.500"), false, null, SuggestionStatus.TO_CHECK,
                            new BigDecimal("0.5"), List.of(
                                    new SuggestionResponse.Proposal("300101",
                                            List.of(SuggestionResponse.Source.MODEL)),
                                    new SuggestionResponse.Proposal("300102",
                                            List.of(SuggestionResponse.Source.NAMES))),
                            true))
                    .toList(), null);
        }).when(suggestionService).suggest(any(), any(), any());
        when(assistant.available()).thenReturn(true);
        when(assistant.subfamilies(any(), any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.SubfamilyQuestion> questions = call.getArgument(1);
            return Map.of(questions.getFirst().no(),
                    new DeliveryEntryAssistant.SubfamilyChoice("300102", "smak w nazwie"));
        });
        invoice("FV 1/2026", "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>PIWO JASNE PUSZKA 0,5L /24/</P_7>"
                + "<GTIN>5901234123457</GTIN><P_8A>KAR</P_8A><P_8B>2</P_8B><P_9A>48.00</P_9A><P_11>96.00</P_11>"
                + "<P_12>23</P_12></FaWiersz>", "123.50");
        invoice("FV 2/2026", "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>CYDR GRUSZK 0,5L</P_7>"
                + "<GTIN>5900000000489</GTIN>"
                + "<P_8A>SZT</P_8A><P_8B>10</P_8B><P_9A>2.50</P_9A><P_11>25.00</P_11><P_12>23</P_12></FaWiersz>",
                "52.50");
        itemTexts.fillMissing();

        String drafts = "/api/stores/" + storeId + "/new-articles/draft";
        mvc.perform(post(drafts).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ean\":\"5901234123457\",\"name\":\"piwo jasne\",\"weighed\":false,\"deposit\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purchasePrice").value(2))
                .andExpect(jsonPath("$.subfamilyCode").value("300102"))
                .andExpect(jsonPath("$.supplierId").value(supplierId))
                .andExpect(jsonPath("$.vatPercent").value(23))
                .andExpect(jsonPath("$.salePrice").value(3.49))
                .andExpect(jsonPath("$.depositCode").value(70))
                .andExpect(jsonPath("$.checks", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.startsWith("Podrodzinę 300102 wybrało AI"))))
                .andExpect(jsonPath("$.checks", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.startsWith("Markę MARKA AI wybrało"))));

        // Faktura bez kodów: pozycję wybiera model z faktur pasujących do nazwy.
        when(assistant.sameProducts(any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.LinkQuestion> questions = call.getArgument(0);
            return questions.getFirst().candidates().stream().filter(item -> item.name().startsWith("CYDR")).findFirst()
                    .map(item -> Map.of(1, item.itm8())).orElse(Map.of());
        });
        mvc.perform(post(drafts).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ean\":\"5900000000480\",\"name\":\"cydr gruszkowy\",\"weighed\":false,\"deposit\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purchasePrice").value(2.5))
                .andExpect(jsonPath("$.supplierId").value(supplierId))
                .andExpect(jsonPath("$.checks", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.containsString("dobrało AI po nazwie"))));
    }

    @Test
    void newCanArticleGetsDepositAndInvoiceNameWithoutModel() throws Exception {
        String can = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>PIWO JASNE PUSZKA 0,5L</P_7><GTIN>5901234123457"
                + "</GTIN><P_8A>SZT</P_8A><P_8B>24</P_8B><P_9A>2.00</P_9A><P_11>48.00</P_11><P_12>23</P_12></FaWiersz>"
                + "<FaWiersz><NrWierszaFa>5</NrWierszaFa><P_7>KAUCJA PUSZKA</P_7><P_8A>SZT</P_8A><P_8B>24</P_8B>"
                + "<P_9A>0.50</P_9A><P_11>12.00</P_11><P_12>zw</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, can, "87.50");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceDeposit").value(14.5))
                .andExpect(jsonPath("$.expectedDeposit").value(14.5))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[2].known").value(false))
                .andExpect(jsonPath("$.lines[2].name").value(startsWith("PIWO JASNE PUSZKA")))
                .andExpect(jsonPath("$.lines[2].depositCode").value(70))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.flags");
        assertThat(flags).noneMatch(flag -> flag.startsWith("Kaucja"));
        List<String> notes = JsonPath.read(proposal, "$.lines[2].notes");
        assertThat(notes).anyMatch(note -> note.contains("Nazwa z faktury"));
    }

    @Test
    void depositDifferentFromCatalogGoesToVerification() throws Exception {
        String extra = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>KAUCJA BUTELKA</P_7><P_8A>SZT</P_8A>"
                + "<P_8B>4</P_8B><P_9A>0.50</P_9A><P_11>2.00</P_11><P_12>zw</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, extra, "29.50");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceDeposit").value(4.5))
                .andExpect(jsonPath("$.expectedDeposit").value(2.5))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.flags");
        assertThat(flags).anyMatch(flag -> flag.contains("Kaucja z faktury 4,50 zł"));
    }

    @Test
    void packagedArticleInvoicedInKilogramsIsEnteredInPieces() throws Exception {
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "33333333", SOUP_EAN, "SER SMAZONY 200G", "5.6700", "7.99");
        jdbc.update("update products set unit = 'kg', net_content = 0.200 where store_id = ?::uuid "
                + "and itm8 = '33333333'", storeId);
        String line = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>Ser smaż.200g paletka</P_7><GTIN>" + SOUP_EAN
                + "</GTIN><P_8A>kg</P_8A><P_8B>2.400</P_8B><P_9A>28.35</P_9A><P_11>68.04</P_11><P_12>5</P_12>"
                + "</FaWiersz>";
        String id = enteredPreview(NUMBER, line, "95.54");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flags.length()").value(0))
                .andExpect(jsonPath("$.lines[2].itm8").value("33333333"))
                .andExpect(jsonPath("$.lines[2].quantity").value(12))
                .andExpect(jsonPath("$.lines[2].unitNet").value(5.67))
                .andExpect(jsonPath("$.lines[2].invoiceUnit").value("szt"))
                .andExpect(jsonPath("$.lines[2].flags.length()").value(0))
                .andReturn().getResponse().getContentAsString();
        List<String> notes = JsonPath.read(proposal, "$.lines[2].notes");
        assertThat(notes).contains("Faktura w kg: 2,4 kg po 28,35 zł/kg to 12 szt. po 200 g");
    }

    @Test
    void sameArticleInTwoInvoiceLinesIsOneLineWithAveragePrice() throws Exception {
        // 10 szt. po 2,00 zł i 2 szt. tego samego chleba po 0,01 zł.
        String line = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>CHLEB KR 350G</P_7><GTIN>" + BREAD_EAN + "</GTIN>"
                + "<P_8A>SZT</P_8A><P_8B>2</P_8B><P_9A>0.01</P_9A><P_11>0.02</P_11><P_12>5</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, line, "27.52");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.flags.length()").value(0))
                .andExpect(jsonPath("$.lines[0].ean").value(BREAD_EAN))
                .andExpect(jsonPath("$.lines[0].quantity").value(12))
                .andExpect(jsonPath("$.lines[0].unitNet").value(1.66833333))
                .andExpect(jsonPath("$.lines[0].lineNet").value(20.02))
                .andReturn().getResponse().getContentAsString();
        List<String> notes = JsonPath.read(proposal, "$.lines[0].notes");
        assertThat(notes).contains("Połączone pozycje faktury: 10 × 2,00 zł + 2 × 0,01 zł, cena zakupu średnia");
    }

    @Test
    void lineAssignedToArticleOfOtherLineIsMergedOnAccept() throws Exception {
        String line = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>CHLEB DOMOWY GRATIS</P_7>"
                + "<P_8A>SZT</P_8A><P_8B>2</P_8B><P_9A>2.60</P_9A><P_11>5.20</P_11><P_12>5</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, line, "32.70");
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(put(path("/" + id + "/entry/lines/3/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"11111111\"}"))
                .andExpect(status().isOk());
        // W podglądzie osobno, żeby dało się zmienić artykuł; do programu sklepu idzie jedna pozycja.
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner)).andExpect(jsonPath("$.lines.length()").value(3));
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].quantity").value(12))
                .andExpect(jsonPath("$.lines[0].unitNet").value(2.1));
    }

    @Test
    void lineWithoutEanGetsArticleFromSupplierAssortmentByModel() throws Exception {
        soupOfSupplier();
        when(assistant.available()).thenReturn(true);
        when(assistant.pickProducts(any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.LinkQuestion> questions = call.getArgument(0);
            assertThat(questions).singleElement().satisfies(question -> assertThat(question.candidates())
                    .anyMatch(c -> "33333333".equals(c.itm8()) && "supplier".equals(c.source())));
            return Map.of(questions.getFirst().no(), "33333333");
        });
        String id = enteredPreview(NUMBER, SOUP_LINE, "45.50");
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("PREVIEW"));
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].itm8").value("33333333"))
                .andExpect(jsonPath("$.lines[2].picked").value(false))
                .andExpect(jsonPath("$.lines[2].linkCode").value("ZUREK DOMOWY 500 ML"))
                .andReturn().getResponse().getContentAsString();
        List<String> notes = JsonPath.read(proposal, "$.lines[2].notes");
        assertThat(notes).anyMatch(note -> note.contains("asortymentu dostawcy"));
    }

    @Test
    void codePointingAtDifferentKindOfGoodsIsAnomalyAndLooksForRightArticle() throws Exception {
        soupOfSupplier();
        when(assistant.available()).thenReturn(true);
        when(assistant.mismatches(any(), any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.CheckQuestion> questions = call.getArgument(1);
            assertThat(questions).anySatisfy(question -> {
                assertThat(question.no()).isEqualTo(3);
                assertThat(question.code()).isEqualTo(SOUP_EAN);
                assertThat(question.catalogName()).isEqualTo("ZUREK DOM. 0,5L");
            });
            return Map.of(3, "na fakturze ogony wieprzowe, w kartotece zupa");
        });
        when(assistant.pickProducts(any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.LinkQuestion> questions = call.getArgument(0);
            assertThat(questions).allSatisfy(question -> assertThat(question.candidates())
                    .noneMatch(candidate -> "33333333".equals(candidate.itm8())));
            return Map.of();
        });
        String line = "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>OGONY WP</P_7><GTIN>" + SOUP_EAN + "</GTIN>"
                + "<P_8A>SZT</P_8A><P_8B>6</P_8B><P_9A>3.00</P_9A><P_11>18.00</P_11><P_12>5</P_12></FaWiersz>";
        String id = enteredPreview(NUMBER, line, "45.50");

        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("MANUAL"));
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(false))
                .andExpect(jsonPath("$.lines[2].manual").value(true))
                .andExpect(jsonPath("$.lines[2].itm8").value(nullValue()))
                .andExpect(jsonPath("$.lines[2].linkCode").value(SOUP_EAN))
                .andExpect(jsonPath("$.lines[0].known").value(true))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.lines[2].flags");
        assertThat(flags).anyMatch(flag -> flag.startsWith("Anomalia: kod " + SOUP_EAN)
                && flag.contains("ZUREK DOM. 0,5L") && flag.contains("ogony wieprzowe"));
    }

    @Test
    void lineWithoutArticleWaitsForPickInPreviewAndLinksOnAccept() throws Exception {
        soupOfSupplier();
        String id = enteredPreview(NUMBER, SOUP_LINE, "45.50");
        mvc.perform(get(path("/" + id)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("MANUAL"))
                .andExpect(jsonPath("$.progress.entryError").value(startsWith("AI nie znalazło")));
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].manual").value(true))
                .andExpect(jsonPath("$.lines[2].linkCode").value("ZUREK DOMOWY 500 ML"));

        mvc.perform(put(path("/" + id + "/entry/lines/3/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"33333333\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("PREVIEW"));
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].manual").value(false))
                .andExpect(jsonPath("$.lines[2].picked").value(true))
                .andExpect(jsonPath("$.lines[2].ean").value(SOUP_EAN))
                .andExpect(jsonPath("$.lines[2].quantity").value(6))
                .andExpect(jsonPath("$.lines[2].salePrice").value(5.99));

        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("SAVING"));
        assertThat(jdbc.queryForObject("""
                select count(*) from data_entry_product_links l join products p on p.id = l.product_id
                where l.store_id = ?::uuid and l.invoice_code = 'ZUREK DOMOWY 500 ML' and p.itm8 = '33333333'
                    and l.deleted_at is null""", Integer.class, storeId)).isEqualTo(1);
    }

    @Test
    void wrongArticleFromModelBecomesNewArticleWithEanFromPackageAndBack() throws Exception {
        soupOfSupplier();
        when(assistant.available()).thenReturn(true);
        when(assistant.pickProducts(any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.LinkQuestion> questions = call.getArgument(0);
            return Map.of(questions.getFirst().no(), "33333333");
        });
        String id = enteredPreview(NUMBER, SOUP_LINE, "45.50");

        mvc.perform(put(path("/" + id + "/entry/lines/3/new-article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ean\":\"5901234123458\"}"))
                .andExpect(status().isBadRequest());
        // Kod z opakowania jest w kartotece: pozycja dostaje ten artykuł zamiast nowego.
        mvc.perform(put(path("/" + id + "/entry/lines/3/new-article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ean\":\"" + SOUP_EAN + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].itm8").value("33333333"))
                .andExpect(jsonPath("$.lines[2].picked").value(true));

        mvc.perform(put(path("/" + id + "/entry/lines/3/new-article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ean\":\"5901234123457\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("PREVIEW"));
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(false))
                .andExpect(jsonPath("$.lines[2].manual").value(false))
                .andExpect(jsonPath("$.lines[2].itm8").value(nullValue()))
                .andExpect(jsonPath("$.lines[2].ean").value("5901234123457"))
                .andExpect(jsonPath("$.lines[2].picked").value(true))
                .andExpect(jsonPath("$.lines[2].linkCode").value("ZUREK DOMOWY 500 ML"))
                .andExpect(jsonPath("$.lines[2].name").value(notNullValue()));

        // Jednak artykuł z kartoteki: pozycja wraca do przypięcia kodu z faktury, bez nowego kodu EAN.
        mvc.perform(put(path("/" + id + "/entry/lines/3/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"33333333\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].ean").value(SOUP_EAN))
                .andExpect(jsonPath("$.lines[2].extraEan").value(nullValue()))
                .andExpect(jsonPath("$.lines[2].linkCode").value("ZUREK DOMOWY 500 ML"));
    }

    @Test
    void lineGetsArticleEnteredInStoreProgramBeforeCatalogReport() throws Exception {
        jdbc.update("""
                insert into product_drafts (store_id, ean, name, unit, net_content, purchase_price, vat_percent,
                    sale_price, subfamily_code, supplier_name, invoice_number, file_name)
                values (?::uuid, '5901234123457', 'ZUREK WIEJSKI 0,5L', 'L', 0.5, 3.0000, 5, 6.49, '110101',
                    'Piekarnia Sikora', 'FV 1/2026', 'CADBEZP_test.xls')""", storeId);
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/product-drafts").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ean").value("5901234123457"))
                .andExpect(jsonPath("$[0].name").value("ZUREK WIEJSKI 0,5L"));
        String id = enteredPreview(NUMBER, SOUP_LINE, "45.50");

        mvc.perform(put(path("/" + id + "/entry/lines/3/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ean\":\"5901234123457\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.stage").value("PREVIEW"));
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].manual").value(false))
                .andExpect(jsonPath("$.lines[2].itm8").value(nullValue()))
                .andExpect(jsonPath("$.lines[2].ean").value("5901234123457"))
                .andExpect(jsonPath("$.lines[2].name").value("ZUREK WIEJSKI 0,5L"));
    }

    @Test
    void producerWeightCodeFindsArticleByFirstSixDigitsAndLinksCodesOnAccept() throws Exception {
        curd("2962526000000", "12.7800");
        String id = enteredPreview(NUMBER, CURD_LINE, "45.50");
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].itm8").value("0000099006878"))
                .andExpect(jsonPath("$.lines[2].extraEan").value("2962528000000"))
                .andExpect(jsonPath("$.lines[2].linkCode").value("SER TW.POLT.KRAJ.PR"))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.lines[2].flags");
        assertThat(flags).anyMatch(flag -> flag.contains("2962528000000") && flag.contains("makro dopnie"));

        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isOk());
        // Wzór kodu producenta i dodatkowo wolny kod 24, bo artykuł żadnego nie miał.
        assertThat(jdbc.queryForList("select ean from product_code_links where store_id = ?::uuid and "
                + "itm8 = '0000099006878' order by ean", String.class, storeId))
                .containsExactly("2400010000000", "2962528000000");
    }

    @Test
    void producerWeightCodeOfOtherFamilyFindsArticleByName() throws Exception {
        curd("2711110000000", "12.7800");
        when(assistant.available()).thenReturn(true);
        when(assistant.pickProducts(any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.LinkQuestion> questions = call.getArgument(0);
            return Map.of(questions.getFirst().no(), "0000099006878");
        });
        String id = enteredPreview(NUMBER, CURD_LINE, "45.50");
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].itm8").value("0000099006878"))
                .andExpect(jsonPath("$.lines[2].extraEan").value("2962528000000"));
    }

    @Test
    void newEanOfCatalogArticleIsLinkedByMacroOnAccept() throws Exception {
        String id = cheddarPreview();
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(true))
                .andExpect(jsonPath("$.lines[2].itm8").value("0000001084642"))
                .andExpect(jsonPath("$.lines[2].ean").value(SOUP_EAN))
                .andExpect(jsonPath("$.lines[2].extraEan").value("5901126014276"))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.lines[2].flags");
        assertThat(flags).anyMatch(flag -> flag.startsWith("Nowy EAN 5901126014276")
                && flag.endsWith("po zatwierdzeniu makro dopisze ten kod w Mercalys"));
        assertThat(codeLinks()).isEmpty();

        // Samo „Zatwierdź” nie wystarcza: AI mogło pomylić artykuł.
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().is4xxClientError());
        acceptEntry(id, "{\"lines\":[{\"no\":3,\"sameArticle\":true}]}");
        assertThat(codeLinks()).containsExactly("5901126014276");
        assertThat(jdbc.queryForObject("select entry_edits from deliveries where id = ?::uuid", Integer.class, id))
                .isZero();
    }

    @Test
    void newEanRejectedByPersonBecomesNewArticle() throws Exception {
        String id = cheddarPreview();
        mvc.perform(put(path("/" + id + "/entry/lines/3/new-article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ean\":\"5901126014276\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andExpect(jsonPath("$.lines[2].known").value(false))
                .andExpect(jsonPath("$.lines[2].ean").value("5901126014276"))
                .andExpect(jsonPath("$.lines[2].extraEan").value(nullValue()));
    }

    @Test
    void newEanOfMultipackIsNotLinkedByMacro() throws Exception {
        String id = cheddarPreview();
        acceptEntry(id, "{\"lines\":[{\"no\":3,\"packSize\":6,\"sameArticle\":true}]}");
        assertThat(codeLinks()).isEmpty();
    }

    @Test
    void newEanAlreadyWaitingIsExplainedInPreviewAfterPick() throws Exception {
        String id = cheddarPreview();
        jdbc.update("insert into product_code_links (id, store_id, itm8, ean, name, created_at) values "
                + "(gen_random_uuid(), ?::uuid, '0000001084642', '5901126014276', 'SER TOP PLS CHEDDAR 130G', now())", storeId);
        mvc.perform(put(path("/" + id + "/entry/lines/3/article")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itm8\":\"0000001084642\"}"))
                .andExpect(status().isOk());
        String proposal = mvc.perform(get(path("/" + id + "/entry")).cookie(owner))
                .andReturn().getResponse().getContentAsString();
        List<String> flags = JsonPath.read(proposal, "$.lines[2].flags");
        assertThat(flags).anyMatch(flag -> flag.contains("Makro nie dopisze tego kodu") && flag.contains("czeka już"));
    }

    /** Podgląd z serem pod nowym EAN-em, który model rozpoznał jako artykuł z kartoteki. */
    private String cheddarPreview() throws Exception {
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "0000001084642", SOUP_EAN, "SER TOP PLS CHEDDAR 130G", "3.0000", "5.99");
        when(assistant.available()).thenReturn(true);
        when(assistant.sameProducts(any())).thenAnswer(call -> {
            List<DeliveryEntryAssistant.LinkQuestion> questions = call.getArgument(0);
            return Map.of(questions.getFirst().no(), "0000001084642");
        });
        return enteredPreview(NUMBER, "<FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>SER TOP PLS CHEDDAR 130G</P_7>"
                + "<GTIN>5901126014276</GTIN><P_8A>SZT</P_8A><P_8B>6</P_8B><P_9A>3.00</P_9A><P_11>18.00</P_11>"
                + "<P_12>5</P_12></FaWiersz>", "45.50");
    }

    private void acceptEntry(String id, String body) throws Exception {
        jdbc.update("insert into store_agent_settings (store_id, enabled, updated_at) values (?::uuid, true, now())",
                storeId);
        mvc.perform(post(path("/" + id + "/entry/accept")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private List<String> codeLinks() {
        return jdbc.queryForList("select ean from product_code_links where store_id = ?::uuid", String.class, storeId);
    }

    /** Twaróg na wagę dostawcy faktury z jednym kodem wagi producenta w kartotece. */
    private void curd(String ean, String purchase) {
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "0000099006878", ean, "SER TWAROGOWY POLTLUSTY KRAJ", purchase, "19.99");
        jdbc.update("update products set unit = 'KG', supplier = 'Piekarnia Sikora' where store_id = ?::uuid "
                + "and itm8 = '0000099006878'", storeId);
    }

    /** Żurek w kartotece z dostawcą z listy dostawców (asortyment dostawcy faktury). */
    private void soupOfSupplier() {
        String productImport = jdbc.queryForObject("select id::text from product_imports where store_id = ?::uuid",
                String.class, storeId);
        product(productImport, "33333333", SOUP_EAN, "ZUREK DOM. 0,5L", "3.0000", "5.99");
        jdbc.update("update products set supplier = 'Piekarnia Sikora' where store_id = ?::uuid and itm8 = '33333333'",
                storeId);
    }

    /** Dostawa z fakturą z dodatkowymi pozycjami ({@code extraLines}) i jej podgląd. */
    private String enteredPreview(String number, String extraLines, String net) throws Exception {
        String invoiceId = invoice(number, extraLines, net);
        String id = confirmedDelivery(number);
        waitFor("select count(*) from deliveries where id = ?::uuid and ksef_invoice_id = ?::uuid", id, invoiceId);
        mvc.perform(post(path("/" + id + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        return id;
    }

    private String confirmedDelivery(String documentNumber) throws Exception {
        return confirmedDelivery(documentNumber, "PALLET");
    }

    private String confirmedDelivery(String documentNumber, String photoKind) throws Exception {
        String photo = JsonPath.read(mvc.perform(multipart(path("/photos")).file(new MockMultipartFile("file",
                        "zdjecie.jpg", "image/jpeg", PHOTO)).param("kind", photoKind).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.photoId");
        String id = UUID.randomUUID().toString();
        mvc.perform(post(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","supplierRecognized":true,
                                 "documentNumber":%s,"quantitiesMatch":true,"photoIds":["%s"]}"""
                                .formatted(id, supplierId, documentNumber == null ? "null" : "\"" + documentNumber
                                        + "\"", photo)))
                .andExpect(status().isOk());
        mvc.perform(post(path("/" + id + "/confirm")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        return id;
    }

    private void waitFor(String sql, Object... args) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            Integer count = jdbc.queryForObject(sql, Integer.class, args);
            if (count != null && count > 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Nie doczekano się: " + sql);
    }

    private void product(String productImport, String itm8, String ean, String name, String purchase, String sale) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, supplier, active, first_seen_import_id,
                    last_seen_import_id, purchase_price, sale_price)
                values (?::uuid, ?, ?, ?, 'PIEKARNIA SIKORA', true, ?::uuid, ?::uuid, ?::numeric, ?::numeric)""",
                storeId, itm8, ean, name, productImport, productImport, purchase, sale);
    }

    private String invoice(String number) {
        return invoice(number, "", "27.50");
    }

    private String invoice(String number, String extraLines, String net) {
        String id = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, ?, ?::date, now(), now(), ?, 'PIEKARNIA SIKORA', ?::numeric, 27.53,
                    1.53, 'PLN', 'VAT', false, now(), now(), ?) returning id::text""", String.class,
                SELLER_NIP + "-" + UUID.randomUUID().toString().substring(0, 20).toUpperCase(), number,
                day.toString(), SELLER_NIP, net, nip);
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(id), xml(number, extraLines).getBytes(StandardCharsets.UTF_8));
        return id;
    }

    private String xml(String number, String extraLines) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)" wersjaSchemy="1-0E">FA</KodFormularza></Naglowek>
                  <Podmiot1><DaneIdentyfikacyjne><NIP>%s</NIP><Nazwa>PIEKARNIA SIKORA</Nazwa>
                    </DaneIdentyfikacyjne></Podmiot1>
                  <Podmiot2><DaneIdentyfikacyjne><NIP>%s</NIP><Nazwa>SKLEP</Nazwa></DaneIdentyfikacyjne>
                    </Podmiot2>
                  <Fa>
                    <KodWaluty>PLN</KodWaluty><P_1>%s</P_1><P_2>%s</P_2>
                    <P_15>27.53</P_15><RodzajFaktury>VAT</RodzajFaktury>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>CHLEB KR 350G</P_7><GTIN>%s</GTIN>
                      <P_8A>SZT</P_8A><P_8B>10</P_8B><P_9A>2.00</P_9A><P_11>20.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>BULKA</P_7><GTIN>%s</GTIN>
                      <P_8A>SZT</P_8A><P_8B>5</P_8B><P_9A>1.00</P_9A><P_11>5.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>3</NrWierszaFa><P_7>KAUCJA BUTELKA</P_7>
                      <P_8A>SZT</P_8A><P_8B>5</P_8B><P_9A>0.50</P_9A><P_11>2.50</P_11><P_12>zw</P_12></FaWiersz>
                    %s
                  </Fa>
                </Faktura>""".formatted(SELLER_NIP, nip, day, number, BREAD_EAN, ROLL_EAN, extraLines);
    }

    private String path(String rest) {
        return "/api/stores/" + storeId + "/deliveries" + rest;
    }
}
