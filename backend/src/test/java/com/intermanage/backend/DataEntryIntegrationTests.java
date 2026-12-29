package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.entity.AiFeature;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.agent.service.CorrectionMacroService;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.dataentry.component.SuggestionModel;
import com.intermanage.backend.ksef.service.KsefCorrectedInvoiceService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Wprowadzanie danych: faktura z KSeF w tabeli, propozycje dla nowych artykułów (model podmieniony), eksport. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class DataEntryIntegrationTests {

    private static final String SELLER_NIP = "1111111111";
    /** Producent z pięcioma serami w jednej podrodzinie (prefiks EAN 590123456). */
    private static final String CHEESE_EAN = "5901234560009";
    private static final String CHIPS_EAN = "5907777000001";
    private static final String MARSHMALLOW_EAN = "5908888000001";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @MockitoBean
    SuggestionModel model;

    @Autowired
    AiUsageMeter usageMeter;

    @Autowired
    CorrectionMacroService correctionMacros;

    @Autowired
    KsefCorrectedInvoiceService correctedInvoices;

    private Cookie owner;
    private String storeId;
    private String invoiceId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        storeId = createStore();
        String nip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("""
                insert into ksef_connections (store_id, nip, certificate_pem, private_key_pem, password_encrypted,
                    certificate_subject, certificate_valid_to, updated_at)
                values (?::uuid, ?, 'x', 'x', 'x', 'TEST', now() + interval '1 year', now())""", storeId, nip);
        invoiceId = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, 'FV/77/2026', date '2026-10-30', now(), now(), ?, 'SERY I CHIPSY SA',
                    100, 110, 10, 'PLN', 'Vat', false, now(), now(), ?) returning id""", String.class,
                SELLER_NIP + "-20261030-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(), SELLER_NIP,
                nip);
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(invoiceId), invoiceXml().getBytes(StandardCharsets.UTF_8));

        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 10, 10, 0, 0, 0) returning id""", String.class, storeId);
        // Znany artykuł po bieżącym EAN-ie i drugi po dawnym EAN-ie (para w product_eans).
        insertProduct(productImport, "0000000000101", "5900000000012", "MLEKO 3,2% 1L", "LAKA", "L", "1", "3.49",
                "25 42 01");
        String yogurt = insertProduct(productImport, "0000000000102", "5900000000036", "JOGURT NATURALNY 400G",
                "LAKA", "kg", "0.4", "4.99", "25 44 01");
        jdbc.update("""
                insert into product_eans (product_id, ean, first_seen_import_id, last_seen_import_id)
                values (?::uuid, '5900000000029', ?::uuid, ?::uuid)""", yogurt, productImport, productImport);
        // Jogurt bez CENA_CAD: cena z kartoteki zostaje, ale bez znacznika cadencier.
        jdbc.update("update products set cadencier_price = null where id = ?::uuid", yogurt);
        // EAN tylko w polu Indeks i tylko w dodatkowym opisie pozycji.
        insertProduct(productImport, "0000000000103", "5900000000043", "MASLO EKSTRA 200G", "LAKA", "kg", "0.2",
                "7.99", "25 42 01");
        insertProduct(productImport, "0000000000104", "5900000000050", "KEFIR 400G", "LAKA", "kg", "0.4", "3.49",
                "25 44 01");
        // Producent serów: pięć artykułów w jednej podrodzinie, nazwy podobne do sera z faktury.
        String[] cheeses = {"SER LILIPUT PLASTRY 150G", "SER LILIPUT KLINEK 300G", "SER GOUDA PLASTRY 150G",
                "SER EDAMSKI PLASTRY 150G", "SER LILIPUT WEDZONY 200G"};
        for (int i = 0; i < cheeses.length; i++) {
            insertProduct(productImport, "000000000020" + i, "590123456000" + (i + 1), cheeses[i], "SERPOL", "kg",
                    "0.15", "6.99", "25 43 02");
        }
        insertProduct(productImport, "0000000000301", "5905555000001", "CHIPSY PAPRYKOWE 100G", "LAJKONIK", "kg",
                "0.1", "5.49", "01 01 05");
        insertProduct(productImport, "0000000000302", "5905555000002", "CHIPSY SOLONE 100G", "LAJKONIK", "kg",
                "0.1", "5.49", "01 01 05");
        // Aktywne w cadencier tylko mleko: masło ma CENA_CAD, ale nie ma go na liście, więc bez znacznika.
        String cadencierImport = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, total_rows)
                values (?::uuid, 'obecne w cad.xlsx', 1) returning id""", String.class, storeId);
        jdbc.update("""
                insert into cadencier_items (store_id, itm8, ean, import_id)
                values (?::uuid, '0000000000101', '5900000000012', ?::uuid)""", storeId, cadencierImport);

        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 10, 10, 0, 0) returning id""", String.class, storeId);
        String[][] nomenclature = {{"01", "REGION", "01_DELIKATESY"}, {"0101", "FAMILY", "CHRUPKI"},
                {"010105", "SUBFAMILY", "CHIPSY"}, {"010106", "SUBFAMILY", "INNE"}, {"0109", "FAMILY", "CUKIERKI"},
                {"010904", "SUBFAMILY", "ZELKI I PIANKI"}, {"010909", "SUBFAMILY", "INNE"},
                {"25", "REGION", "25_NABIAL"}, {"2542", "FAMILY", "MLEKO"}, {"254201", "SUBFAMILY", "MLEKO UHT"},
                {"2543", "FAMILY", "SERY"}, {"254302", "SUBFAMILY", "SERY ZOLTE PLASTRY"},
                {"2544", "FAMILY", "JOGURTY"}, {"254401", "SUBFAMILY", "JOGURTY NATURALNE"}};
        for (String[] item : nomenclature) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, name, last_import_id, parent_id)
                    values (?::uuid, ?, ?, ?, ?::uuid, (select n.id from nomenclatures n
                        where n.store_id = ?::uuid and n.code = left(?, length(?) - 2)))""",
                    storeId, item[0], item[1], item[2], nomenclatureImport, storeId, item[0], item[0]);
        }
    }

    @Test
    void baseInvoiceFindsArticleByItm8InIndex() throws Exception {
        // Baza SCA PR podaje w indeksie ITM8 artykułu z zerem na początku; w kolumnie EAN ma być EAN z kartoteki.
        String nip = jdbc.queryForObject("select nip from ksef_connections where store_id = ?::uuid", String.class,
                storeId);
        String baseInvoice = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, '0695421740', date '2026-11-09', now(), now(), '7821977018',
                    'SCA PR POLSKA', -10, -10.5, -0.5, 'PLN', 'Kor', false, now(), now(), ?) returning id""",
                String.class, "7821977018-20261110-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(),
                nip);
        String xml = """
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)">FA</KodFormularza></Naglowek>
                  <Fa><KodWaluty>PLN</KodWaluty><P_1>2026-11-09</P_1><P_2>0695421740</P_2><RodzajFaktury>KOR</RodzajFaktury>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>MLEKO 3,2% 1L</P_7><Indeks>00000101</Indeks>
                      <P_8A>szt</P_8A><P_8B>-2</P_8B><P_9A>2.00</P_9A><P_11>-4.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>JOGURT 400G</P_7><Indeks>61653837</Indeks>
                      <P_8A>szt</P_8A><P_8B>-1</P_8B><P_9A>3.00</P_9A><P_11>-3.00</P_11><P_12>5</P_12></FaWiersz>
                  </Fa>
                </Faktura>""";
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(baseInvoice), xml.getBytes(StandardCharsets.UTF_8));
        // Własny ITM8 bazy, którego nie ma w kartotece: EAN z linii przyjęcia PZ prowadzi do artykułu sklepu.
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 1, 1, 1, 0, 0) returning id""", String.class, storeId);
        String pz = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', '777700', now(), 1, 3, 0, ?::uuid, ?::uuid) returning id""", String.class,
                storeId, documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value)
                values (gen_random_uuid(), ?::uuid, 1, '0000061653837', '5900000000036', 'JOGURT', 1, 3)""", pz);
        mvc.perform(get(url("/invoices/" + baseInvoice)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].ean").value("5900000000012"))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000101"))
                .andExpect(jsonPath("$.lines[1].ean").value("5900000000036"))
                .andExpect(jsonPath("$.lines[1].product.itm8").value("0000000000102"));
    }

    @Test
    void baseCorrectionPicksDeliveryByWzNumbersAndArticles() throws Exception {
        // Faktura bazy z dwoma WZ (numery WZ = nr dok. dostawcy w PZ), korekta artykułu z drugiego przyjęcia.
        String nip = jdbc.queryForObject("select nip from ksef_connections where store_id = ?::uuid", String.class,
                storeId);
        String originalKsef = "7821977018-20261106-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        String original = insertBaseInvoice(nip, originalKsef, "0956335475", "Vat", """
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)">FA</KodFormularza></Naglowek>
                  <Fa><P_2>0956335475</P_2><WZ>09516050250</WZ><WZ>09516050639</WZ><RodzajFaktury>VAT</RodzajFaktury></Fa>
                </Faktura>""");
        String correction = insertBaseInvoice(nip,
                "7821977018-20261110-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(), "0695421999",
                "Kor", """
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)">FA</KodFormularza></Naglowek>
                  <Fa><P_2>0695421999</P_2><RodzajFaktury>KOR</RodzajFaktury>
                    <DaneFaKorygowanej><DataWystFaKorygowanej>2026-11-06</DataWystFaKorygowanej>
                      <NrFaKorygowanej>0956335475</NrFaKorygowanej><NrKSeF>1</NrKSeF>
                      <NrKSeFFaKorygowanej>%s</NrKSeFFaKorygowanej></DaneFaKorygowanej>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>JOGURT</P_7><Indeks>00000102</Indeks>
                      <P_8B>-1</P_8B><P_9A>3.00</P_9A><P_11>-3.00</P_11><P_12>5</P_12></FaWiersz>
                  </Fa>
                </Faktura>""".formatted(originalKsef));
        String first = insertDelivery("1078200", "09516050250", "0000000000101", "5900000000012");
        String second = insertDelivery("1070900", "09516050639", "0000000000102", "5900000000036");
        mvc.perform(get(url("/invoices/" + correction + "/correction-deliveries")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(jsonPath("$[0].matched").value(true))
                .andExpect(jsonPath("$[0].commonArticles").value(1))
                .andExpect(jsonPath("$[1].id").value(first))
                .andExpect(jsonPath("$[1].commonArticles").value(0));
        assertThat(original).isNotNull();
    }

    @Test
    void baseMeatLineFindsArticleByScaleCodeInName() throws Exception {
        // Mięso od bazy: indeks 03466053 spoza kartoteki, w nazwie kod towaru i kod wagowy 2436010000002, a multikody
        // mają kod wagowy 2436010000000 przy artykule sklepu.
        String nip = jdbc.queryForObject("select nip from ksef_connections where store_id = ?::uuid", String.class,
                storeId);
        String productImport = jdbc.queryForObject("select id from product_imports where store_id = ?::uuid limit 1",
                String.class, storeId);
        insertProduct(productImport, "0000099058426", "0000000990584", "FILET SWIEZY KL A", "KURCZAK", "kg", "1",
                "24.99", "24 36 01");
        String codes = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, report_generated_at, total_rows)
                values (?::uuid, 'Multikody.xlsx', now(), 1) returning id""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, first_import_id, last_import_id)
                values (?::uuid, '0000099058426', '2436010000000', false, ?::uuid, ?::uuid)""", storeId, codes, codes);
        String invoice = insertBaseInvoice(nip,
                "7821977018-20261105-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(), "0695412473",
                "Kor", """
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)">FA</KodFormularza></Naglowek>
                  <Fa><P_2>0695412473</P_2><RodzajFaktury>KOR</RodzajFaktury>
                    <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>FILET Z KURCZAKA 0000130111768 2436010000002</P_7>
                      <Indeks>03466053</Indeks><P_8A>KG</P_8A><P_8B>15</P_8B><P_9A>13.99</P_9A><P_11>209.85</P_11>
                      <P_12>5</P_12></FaWiersz>
                  </Fa>
                </Faktura>""");
        mvc.perform(get(url("/invoices/" + invoice)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000099058426"));

        // Kod z nazwy mięsa zwykle nie jest kodem sklepu: indeks przypięty ręcznie ma pierwszeństwo.
        mvc.perform(post(url("/links")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sellerNip\":\"7821977018\",\"code\":\"03466053\",\"itm8\":\"0000000000102\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(url("/invoices/" + invoice)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000102"))
                .andExpect(jsonPath("$.lines[0].ean").value("5900000000036"))
                .andExpect(jsonPath("$.lines[0].eanSource").value("LINK"));
    }

    private String insertBaseInvoice(String nip, String ksefNumber, String number, String type, String xml) {
        String id = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, ?, date '2026-11-06', now(), now(), '7821977018', 'SCA PR POLSKA',
                    10, 10.5, 0.5, 'PLN', ?, false, now(), now(), ?) returning id""", String.class, ksefNumber,
                number, type, nip);
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(id), xml.getBytes(StandardCharsets.UTF_8));
        return id;
    }

    /** Przyjęcie PZ od bazy z jedną linią; zwraca id. */
    private String insertDelivery(String number, String supplierDocumentNumber, String itm8, String ean) {
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 1, 1, 1, 0, 0) returning id""", String.class, storeId);
        String id = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, supplier_code, supplier_document_number,
                    report_supplier_document_number, line_count, purchase_value, sale_value_gross, first_import_id,
                    last_import_id)
                values (?::uuid, 'PZ', ?, now(), '538', ?, ?, 1, 3, 0, ?::uuid, ?::uuid) returning id""",
                String.class, storeId, number, supplierDocumentNumber, supplierDocumentNumber, documentImport,
                documentImport);
        jdbc.update("""
                insert into document_lines (id, document_id, line_number, itm8, ean, name, quantity, purchase_value)
                values (gen_random_uuid(), ?::uuid, 1, ?, ?, 'TOWAR', 1, 3)""", id, itm8, ean);
        return id;
    }

    @Test
    void loadsInvoiceLinesWithCatalogProducts() throws Exception {
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceNumber").value("FV/77/2026"))
                .andExpect(jsonPath("$.sellerNip").value(SELLER_NIP))
                // Bez podsumowania stawek sumy z pozycji (VAT wyliczony ze stawek), bez wiersza "przed korektą".
                .andExpect(jsonPath("$.netTotal").value(295.00))
                .andExpect(jsonPath("$.vatTotal").value(16.55))
                // Wiersz "przed korektą" pominięty.
                .andExpect(jsonPath("$.lines.length()").value(8))
                .andExpect(jsonPath("$.source").value("AUTO"))
                // GTIN-14 z zerem na początku = EAN-13 z kartoteki.
                .andExpect(jsonPath("$.lines[0].ean").value("5900000000012"))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000101"))
                .andExpect(jsonPath("$.lines[0].product.salePrice").value(3.49))
                .andExpect(jsonPath("$.lines[0].fallbackCode").doesNotExist())
                .andExpect(jsonPath("$.lines[0].product.subfamilyCode").value("254201"))
                .andExpect(jsonPath("$.lines[0].unit").value("L"))
                .andExpect(jsonPath("$.lines[0].vatPercent").value(5))
                .andExpect(jsonPath("$.lines[0].unitNet").value(2.0))
                // Dawny EAN artykułu (para z product_eans).
                .andExpect(jsonPath("$.lines[1].product.itm8").value("0000000000102"))
                .andExpect(jsonPath("$.lines[0].product.cadencier").value(true))
                .andExpect(jsonPath("$.lines[1].product.salePrice").value(4.99))
                .andExpect(jsonPath("$.lines[1].product.cadencier").value(false))
                .andExpect(jsonPath("$.lines[1].netContent").value(0.4))
                // Nowy artykuł: miara z nazwy z faktury, karton "/12" nie zmienia sztuki.
                .andExpect(jsonPath("$.lines[2].product").doesNotExist())
                .andExpect(jsonPath("$.lines[2].unit").value("kg"))
                .andExpect(jsonPath("$.lines[2].netContent").value(0.35))
                .andExpect(jsonPath("$.lines[3].unit").value("kg"))
                .andExpect(jsonPath("$.lines[3].netContent").value(0.15))
                .andExpect(jsonPath("$.lines[3].invoiceUnit").value("op."))
                // Pozycja bez kodu: bez EAN-u, sztuka.
                .andExpect(jsonPath("$.lines[5].ean").doesNotExist())
                // Bez EAN-u do kolumny idzie inny kod z faktury (indeks dostawcy), żeby pozycję dało się rozpoznać.
                .andExpect(jsonPath("$.lines[5].fallbackCode").value("12345678"))
                .andExpect(jsonPath("$.lines[5].fallbackSource").value("Indeks dostawcy"))
                .andExpect(jsonPath("$.lines[5].unit").value("szt."))
                .andExpect(jsonPath("$.lines[5].netContent").value(1))
                .andExpect(jsonPath("$.lines[5].vatPercent").value(23))
                // EAN z innych miejsc niż GTIN; indeks dostawcy "12345678" tylko wygląda jak EAN-8 (zła cyfra kontrolna).
                .andExpect(jsonPath("$.lines[6].ean").value("5900000000043"))
                .andExpect(jsonPath("$.lines[6].eanSource").value("INDEX"))
                .andExpect(jsonPath("$.lines[6].product.itm8").value("0000000000103"))
                .andExpect(jsonPath("$.lines[6].product.cadencier").value(false))
                .andExpect(jsonPath("$.lines[6].product.cadencierPrice").doesNotExist())
                .andExpect(jsonPath("$.lines[7].ean").value("5900000000050"))
                .andExpect(jsonPath("$.lines[7].eanSource").value("EXTRA:EAN"))
                // Cena przed rabatem (3,00 z rabatem 0,50): obowiązuje wartość netto pozycji.
                .andExpect(jsonPath("$.lines[7].unitNet").value(2.5))
                .andExpect(jsonPath("$.sources[0].key").value("AUTO"))
                .andExpect(jsonPath("$.sources[0].filled").value(7))
                .andExpect(jsonPath("$.sources[0].matched").value(4))
                .andExpect(jsonPath("$.sources[?(@.key == 'GTIN')].matched").value(hasItem(2)))
                .andExpect(jsonPath("$.sources[?(@.key == 'INDEX')].matched").value(hasItem(1)))
                // Indeks liczy też kody własne dostawcy ("KF-400"), więc da się go wybrać jak w piekarniach.
                .andExpect(jsonPath("$.sources[?(@.key == 'INDEX')].filled").value(hasItem(3)))
                .andExpect(jsonPath("$.sources[?(@.key == 'EXTRA:EAN')].label").value(hasItem("Dodatkowy opis: EAN")))
                .andExpect(jsonPath("$.sources[?(@.key == 'NAME')]").isEmpty());

        // Wybrane źródło: tylko GTIN - pozycje z EAN-em w indeksie albo opisie zostają bez kodu.
        mvc.perform(get(url("/invoices/" + invoiceId + "?source=GTIN")).cookie(owner))
                .andExpect(jsonPath("$.source").value("GTIN"))
                .andExpect(jsonPath("$.lines[6].ean").doesNotExist())
                .andExpect(jsonPath("$.lines[6].product").doesNotExist())
                .andExpect(jsonPath("$.lines[6].fallbackCode").value("5900000000043"))
                .andExpect(jsonPath("$.lines[7].fallbackCode").value("KF-400"))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000101"));
        // Wybrany indeks: pozycja bez EAN-u w indeksie dostaje w kolumnie kod własny dostawcy, nie EAN z opisu.
        mvc.perform(get(url("/invoices/" + invoiceId + "?source=INDEX")).cookie(owner))
                .andExpect(jsonPath("$.lines[6].ean").value("5900000000043"))
                .andExpect(jsonPath("$.lines[7].ean").doesNotExist())
                .andExpect(jsonPath("$.lines[7].fallbackCode").value("KF-400"))
                .andExpect(jsonPath("$.lines[7].fallbackSource").value("Indeks dostawcy"));
        mvc.perform(get(url("/invoices/" + invoiceId + "?source=COS")).cookie(owner))
                .andExpect(status().isBadRequest());

        mvc.perform(get(url("/products?ean=05900000000012&ean=5900000000029&ean=123")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(url("/nomenclatures")).cookie(owner))
                .andExpect(jsonPath("$[?(@.code == '254302')].name").value(hasItem("SERY ZOLTE PLASTRY")));
    }

    @Test
    void catalogListFindsShortCodeByWholeCodeWithoutLeadingZeros() throws Exception {
        jdbc.update("update products set ean = '0000059030300' where store_id = ?::uuid and itm8 = '0000000000301'",
                storeId);

        mvc.perform(get(url("/catalog?ean=5903*")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("CHIPSY PAPRYKOWE 100G")));
        mvc.perform(get(url("/catalog")).param("query", "5903*").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("CHIPSY PAPRYKOWE 100G")));
    }

    @Test
    void catalogListFiltersEachColumnWithWildcards() throws Exception {
        // Dostawca z kartoteki bywa błędny, więc filtr idzie po przyjęciach PZ z 6 miesięcy.
        jdbc.update("update products set supplier = 'INNY DOSTAWCA' where store_id = ?::uuid and brand = 'LAKA'",
                storeId);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 3, 3, 3, 0, 0) returning id""", String.class, storeId);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Europe/Warsaw"));
        // Masło: dawno od innego dostawcy, niedawno od Łąki. Mleko od Łąki tylko ponad 6 miesięcy temu (i zero sztuk).
        for (String[] doc : new String[][] {
                {"10", today.minusMonths(8).toString(), "0000000000103", "11", "STARY DOSTAWCA", "5"},
                {"20", today.minusDays(3).toString(), "0000000000103", "4321", "MLECZARNIA ŁAKA", "10"},
                {"30", today.minusMonths(7).toString(), "0000000000101", "4321", "MLECZARNIA ŁAKA", "10"},
                {"40", today.minusDays(1).toString(), "0000000000101", "4321", "MLECZARNIA ŁAKA", "0"}}) {
            String documentId = jdbc.queryForObject("""
                    insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                        sale_value_gross, first_import_id, last_import_id)
                    values (?::uuid, 'PZ', ?, ?::timestamp, 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                    String.class, storeId, doc[0], doc[1], documentImport, documentImport);
            jdbc.update("""
                    insert into document_lines (document_id, line_number, itm8, quantity, supplier_code, supplier_name)
                    values (?::uuid, 1, ?, ?::numeric, ?, ?)""", UUID.fromString(documentId), doc[2], doc[5], doc[3],
                    doc[4]);
        }

        // Gwiazdka = dowolny ciąg między członami, bez wielkości liter.
        mvc.perform(get(url("/catalog?name=ser*plas")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].name").value(
                        contains("SER EDAMSKI PLASTRY 150G", "SER GOUDA PLASTRY 150G", "SER LILIPUT PLASTRY 150G")))
                .andExpect(jsonPath("$.hasMore").value(false));
        // Kilka kolumn naraz; dostawca z przyjęć bez polskich znaków, ITM8 i EAN jako fragment.
        mvc.perform(get(url("/catalog?supplier=laka&ean=0000004&itm8=103")).cookie(owner))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("MASLO EKSTRA 200G"))
                .andExpect(jsonPath("$.items[0].lastDelivery.supplierName").value("MLECZARNIA ŁAKA"))
                .andExpect(jsonPath("$.items[0].lastDelivery.date").value(today.minusDays(3).toString()))
                .andExpect(jsonPath("$.items[0].subfamilyName").value("MLEKO UHT"));
        // Po kodzie dostawcy; mleko przyjechało od niego ponad 6 miesięcy temu, a niedawno tylko za 0 sztuk.
        mvc.perform(get(url("/catalog?supplier=4321")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("MASLO EKSTRA 200G")));
        mvc.perform(get(url("/catalog?supplier=stary")).cookie(owner))
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get(url("/catalog")).param("name", "mleko 3").cookie(owner))
                .andExpect(jsonPath("$.items[0].lastDelivery.date").value(today.minusMonths(7).toString()));
        // Lokalny ITM8 dostawcy, którego nie ma w kartotece: dostawa należy do artykułu po EAN-ie.
        String localDelivery = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', '50', ?::timestamp, 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                String.class, storeId, today.minusDays(2).toString(), documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, quantity, supplier_code, supplier_name)
                values (?::uuid, 1, '0000099000001', '05900000000012', 3, '132', 'HURTOWNIA LOKALNA')""",
                UUID.fromString(localDelivery));
        mvc.perform(get(url("/catalog")).param("name", "mleko 3").cookie(owner))
                .andExpect(jsonPath("$.items[0].lastDelivery.supplierName").value("HURTOWNIA LOKALNA"))
                .andExpect(jsonPath("$.items[0].lastDelivery.date").value(today.minusDays(2).toString()));
        // Słowa w dowolnej kolejności, każde musi pasować.
        mvc.perform(get(url("/catalog")).param("name", "pla gou 15").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("SER GOUDA PLASTRY 150G")));
        // Pole Szukaj: każde słowo w nazwie albo marce (marka producenta nie jest w nazwie), EAN-ie albo ITM8.
        mvc.perform(get(url("/catalog")).param("query", "pla ser lili").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("SER LILIPUT PLASTRY 150G")));
        mvc.perform(get(url("/catalog")).param("query", "plas serp gou").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("SER GOUDA PLASTRY 150G")));
        mvc.perform(get(url("/catalog")).param("query", "chi 5905555000002").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("CHIPSY SOLONE 100G")));
        // W kodach gwiazdka wyznacza początek albo koniec całego kodu; bez niej to fragment (0001 jest w wielu EAN-ach).
        mvc.perform(get(url("/catalog?ean=5905*")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("CHIPSY PAPRYKOWE 100G", "CHIPSY SOLONE 100G")));
        mvc.perform(get(url("/catalog?ean=*0001")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(
                        contains("CHIPSY PAPRYKOWE 100G", "SER LILIPUT PLASTRY 150G")));
        // Znaki specjalne LIKE są dosłowne.
        mvc.perform(get(url("/catalog")).param("name", "3,2%").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("MLEKO 3,2% 1L")));
        mvc.perform(get(url("/catalog?name=_")).cookie(owner))
                .andExpect(jsonPath("$.items.length()").value(0));

        // Nomenklatura: kod (ze spacjami) jako początek kodu podrodziny albo nazwa dowolnego poziomu.
        mvc.perform(get(url("/catalog")).param("nomenclature", "25 44").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("JOGURT NATURALNY 400G", "KEFIR 400G")));
        mvc.perform(get(url("/catalog")).param("nomenclature", "chrup").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("CHIPSY PAPRYKOWE 100G", "CHIPSY SOLONE 100G")));
        // Przedział ceny sprzedaży z granicami włącznie i sortowanie po stanie (puste na końcu).
        mvc.perform(get(url("/catalog?saleFrom=3.49&saleTo=4.99")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name")
                        .value(contains("JOGURT NATURALNY 400G", "KEFIR 400G", "MLEKO 3,2% 1L")));
        jdbc.update("update products set stock = 5, purchase_price = 2 where store_id = ?::uuid and itm8 = '0000000000101'",
                storeId);
        jdbc.update("update products set stock = -3, purchase_price = 3 where store_id = ?::uuid and itm8 = '0000000000104'",
                storeId);
        mvc.perform(get(url("/catalog?purchaseFrom=1&sort=stock&direction=desc")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("MLEKO 3,2% 1L", "KEFIR 400G")));
        mvc.perform(get(url("/catalog?saleTo=3.49&sort=stock")).cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("KEFIR 400G", "MLEKO 3,2% 1L")));
        // Sortowanie po kolumnie tekstowej malejąco; nieznana kolumna = po nazwie.
        mvc.perform(get(url("/catalog")).param("nomenclature", "2544").param("sort", "name")
                .param("direction", "desc").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("KEFIR 400G", "JOGURT NATURALNY 400G")));
        mvc.perform(get(url("/catalog")).param("nomenclature", "2544").param("sort", "p.name; drop").cookie(owner))
                .andExpect(jsonPath("$.items[*].name").value(contains("JOGURT NATURALNY 400G", "KEFIR 400G")));
    }

    @Test
    void linksInvoiceCodeToCatalogProductForSupplier() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        insertProduct(productImport, "0000000000601", "5906666000001", "SZY KRU WIEP 1KG", "MASARNIA", "kg", "1",
                "29.99", "25 42 01");
        insertProduct(productImport, "0000000000602", "5906666000002", "KRUCHE CIASTKA 200G", "WAFLE", "kg", "0.2",
                "4.99", "01 09 04");

        // Kartoteka skraca nazwy: początki słów z faktury trafiają w skrót, kraj pochodzenia jest pomijany.
        mvc.perform(get(url("/link-suggestions")).param("text", "Szynka krucha wieprzowa kr. poch. PL")
                        .param("sellerNip", SELLER_NIP).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].itm8").value("0000000000601"));

        // Ser z faktury (EAN spoza kartoteki) przypięty do sera z kartoteki u tego dostawcy.
        String link = mvc.perform(post(url("/links")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerNip":"%s","code":"%s","itm8":"0000000000200"}"""
                                .formatted(SELLER_NIP, CHEESE_EAN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.product.itm8").value("0000000000200"))
                .andReturn().getResponse().getContentAsString();
        String linkId = JsonPath.read(link, "$.id");

        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[2].product.itm8").value("0000000000200"))
                .andExpect(jsonPath("$.lines[2].ean").value("5901234560001"))
                .andExpect(jsonPath("$.lines[2].eanSource").value("LINK"))
                .andExpect(jsonPath("$.lines[2].linkId").value(linkId))
                .andExpect(jsonPath("$.lines[2].linkedCode").value(CHEESE_EAN));

        // Kod własny dostawcy z indeksu przypięty przy wyborze "Indeks dostawcy".
        mvc.perform(post(url("/links")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerNip":"%s","code":"kf-400","itm8":"0000000000601"}""".formatted(SELLER_NIP)))
                .andExpect(status().isOk());
        mvc.perform(get(url("/invoices/" + invoiceId + "?source=INDEX")).cookie(owner))
                .andExpect(jsonPath("$.lines[7].product.itm8").value("0000000000601"))
                .andExpect(jsonPath("$.lines[7].eanSource").value("LINK"))
                .andExpect(jsonPath("$.lines[7].linkedCode").value("KF-400"));

        // Odpięcie to znacznik: faktura wczytuje się znowu bez artykułu.
        mvc.perform(delete(url("/links/" + linkId)).with(csrf()).cookie(owner))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[2].product").doesNotExist())
                .andExpect(jsonPath("$.lines[2].linkId").doesNotExist());
        assertThat(jdbc.queryForObject("select count(*) from data_entry_product_links where deleted_at is not null",
                Integer.class)).isPositive();
    }

    /** System sklepu przeniósł EAN na nowy ITM8: starej karty spoza raportu nie ma w propozycjach i nie da się przypiąć. */
    @Test
    void oldCardWhoseEanBelongsToOtherArticleIsNotSuggested() throws Exception {
        String insertImport = """
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', now() + ?::interval, 2, 2, 0, 0, 0) returning id""";
        // Importy testów bez daty raportu byłyby przy sortowaniu malejącym najnowsze.
        jdbc.update("update product_imports set report_generated_at = now() where store_id = ?::uuid "
                + "and report_generated_at is null", storeId);
        String before = jdbc.queryForObject(insertImport, String.class, storeId, "1 day");
        String latest = jdbc.queryForObject(insertImport, String.class, storeId, "2 days");
        insertProduct(before, "0000000000611", "5906666000011", "PAPRYKA CZERWONA", "SWIEZE", "kg", "1", "9.99",
                "25 42 01");
        insertProduct(before, "0000000000613", "5906666000013", "PAPRYKA CZERWONA LUZ", "SWIEZE", "kg", "1", "9.99",
                "25 42 01");
        insertProduct(latest, "0000000000612", "5906666000011", "PAPRYKA CZERWONA 5KG", "SWIEZE", "kg", "1", "9.99",
                "25 42 01");

        String found = mvc.perform(get(url("/link-suggestions")).param("text", "Papryka czerwona 5kg")
                        .param("sellerNip", SELLER_NIP).cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // Karta spoza raportu z EAN-em, którego nikt nie przejął, zostaje.
        assertThat(JsonPath.<List<String>>read(found, "$[*].itm8")).contains("0000000000612", "0000000000613")
                .doesNotContain("0000000000611");

        mvc.perform(post(url("/links")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerNip":"%s","code":"PAPRYKA","itm8":"0000000000611"}""".formatted(SELLER_NIP)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
                        "PAPRYKA CZERWONA 5KG (ITM8 612)")));
    }

    @Test
    void productNameInsteadOfEanIsLinkedToArticleForSupplier() throws Exception {
        // Nazwa zamiast EAN-u: w kolumnie nazwa także przy kodzie z kartoteki, artykuł dopiero po powiązaniu.
        mvc.perform(get(url("/invoices/" + invoiceId + "?source=PRODUCT_NAME")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("PRODUCT_NAME"))
                .andExpect(jsonPath("$.lines[0].ean").doesNotExist())
                .andExpect(jsonPath("$.lines[0].product").doesNotExist())
                .andExpect(jsonPath("$.lines[0].fallbackCode").value("Mleko 3,2% 1 l"))
                .andExpect(jsonPath("$.lines[0].fallbackSource").value("Nazwa towaru"))
                .andExpect(jsonPath("$.sources[?(@.key == 'PRODUCT_NAME')].filled").value(hasItem(8)))
                .andExpect(jsonPath("$.sources[?(@.key == 'PRODUCT_NAME')].matched").value(hasItem(0)));

        for (String name : List.of("Mleko 3,2% 1 l", "Wisła Pianka Pasek Pom pon magic 30g/30")) {
            mvc.perform(post(url("/links")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sellerNip\":\"" + SELLER_NIP + "\",\"code\":\"" + name
                                    + "\",\"itm8\":\"0000000000102\"}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(get(url("/invoices/" + invoiceId + "?source=PRODUCT_NAME")).cookie(owner))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000102"))
                .andExpect(jsonPath("$.lines[0].eanSource").value("LINK"))
                .andExpect(jsonPath("$.lines[0].linkedCode").value("MLEKO 3,2% 1 L"))
                .andExpect(jsonPath("$.lines[0].fallbackCode").doesNotExist())
                .andExpect(jsonPath("$.lines[4].product.itm8").value("0000000000102"))
                .andExpect(jsonPath("$.sources[?(@.key == 'PRODUCT_NAME')].matched").value(hasItem(2)));
        // Bez tego wyboru EAN z kartoteki ma pierwszeństwo, a pozycja spoza kartoteki bierze przypiętą nazwę.
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000101"))
                .andExpect(jsonPath("$.lines[0].eanSource").value("GTIN"))
                .andExpect(jsonPath("$.lines[4].product.itm8").value("0000000000102"))
                .andExpect(jsonPath("$.lines[4].eanSource").value("LINK"));
    }

    @Test
    void linkReplacesCatalogHitOfIncompleteEan() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        insertProduct(productImport, "0000000000901", "0001234567890", "PACZEK KROTKI KOD", "SOFIAN", "szt", "1",
                "1.99", "25 42 01");
        jdbc.update("""
                update ksef_invoice_xml set content = ? where invoice_id = ?::uuid""",
                invoiceXml().replace("<GTIN>05900000000012</GTIN>", "<GTIN>1234567890</GTIN>")
                        .getBytes(StandardCharsets.UTF_8), UUID.fromString(invoiceId));

        // Kod z 10 cyframi trafia w kartotekę, ale jako EAN jest niepełny.
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[0].ean").value("1234567890"))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000901"));

        mvc.perform(post(url("/links")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerNip":"%s","code":"1234567890","itm8":"0000000000101"}""".formatted(SELLER_NIP)))
                .andExpect(status().isOk());

        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[0].ean").value("5900000000012"))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000101"))
                .andExpect(jsonPath("$.lines[0].eanSource").value("LINK"))
                .andExpect(jsonPath("$.lines[0].linkedCode").value("1234567890"));
    }

    @Test
    void linkReplacesArticleFoundByGtinAndMarksArticleMissingFromLastReport() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        insertProduct(productImport, "0000000000902", "5900000000999", "MLEKO 2% 1L", "LAKA", "L", "1", "3.29",
                "25 42 01");
        // Najnowszy raport kartoteki ma tylko nowy artykuł, więc artykułu z EAN-u faktury w nim nie było.
        jdbc.update("update product_imports set report_generated_at = case when id = ?::uuid"
                + " then timestamp '2026-11-01 06:00' else timestamp '2026-01-01 06:00' end where store_id = ?::uuid",
                productImport, storeId);

        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000101"))
                .andExpect(jsonPath("$.lines[0].product.inLastReport").value(false))
                .andExpect(jsonPath("$.lines[0].eanSource").value("GTIN"));

        // EAN z faktury trafia w kartotekę, a mimo to u tego dostawcy przypinamy go do innego artykułu.
        mvc.perform(post(url("/links")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerNip":"%s","code":"5900000000012","itm8":"0000000000902"}""".formatted(SELLER_NIP)))
                .andExpect(status().isOk());

        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.lines[0].ean").value("5900000000999"))
                .andExpect(jsonPath("$.lines[0].product.itm8").value("0000000000902"))
                .andExpect(jsonPath("$.lines[0].eanSource").value("LINK"))
                .andExpect(jsonPath("$.lines[0].linkedCode").value("5900000000012"));
    }

    @Test
    void looksUpScaleLabelCodesWithPurchasePriceAndVat() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        insertProduct(productImport, "0000000000501", "2404140000000", "KABANOS WIEPRZOWY", "MASARNIA", "kg", "1",
                "39.99", "25 42 01");
        insertProduct(productImport, "0000000000502", "2991150000000", "LOSOS FILET", "MORSKIE", "kg", "1",
                "89.90", "25 42 01");
        jdbc.update("update products set purchase_price = 26.5 where store_id = ?::uuid and itm8 = '0000000000501'",
                storeId);
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 2, 2, 2, 0, 0) returning id""", String.class, storeId);
        // Starsza dostawa ze stawką 8%, nowsza z 5%: obowiązuje najnowsza.
        for (String[] doc : new String[][] {{"100", "2026-09-01", "8"}, {"200", "2026-10-01", "5"}}) {
            String documentId = jdbc.queryForObject("""
                    insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                        sale_value_gross, first_import_id, last_import_id)
                    values (?::uuid, 'PZ', ?, ?::timestamp, 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                    String.class, storeId, doc[0], doc[1], documentImport, documentImport);
            jdbc.update("""
                    insert into document_lines (document_id, line_number, itm8, quantity, vat_rate)
                    values (?::uuid, 1, '0000000000501', 1, ?::numeric)""", UUID.fromString(documentId), doc[2]);
        }

        // Etykieta ceny (24, 49,20 zł) z cyfrą kontrolną i bez niej, etykieta wagi (29, 1,234 kg).
        mvc.perform(get(url("/products?ean=2404140049205&ean=240414004920&ean=2991150012347")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.ean == '2404140049205')].catalogEan").value(hasItem("2404140000000")))
                .andExpect(jsonPath("$[?(@.ean == '240414004920')].itm8").value(hasItem("0000000000501")))
                .andExpect(jsonPath("$[?(@.ean == '2404140049205')].purchasePrice").value(hasItem(26.5)))
                .andExpect(jsonPath("$[?(@.ean == '2404140049205')].vatPercent").value(hasItem(5)))
                .andExpect(jsonPath("$[?(@.ean == '2404140049205')].catalogVat").value(hasItem(5)))
                .andExpect(jsonPath("$[?(@.ean == '2991150012347')].itm8").value(hasItem("0000000000502")))
                // Bez własnego dokumentu stawka z podrodziny to tylko podpowiedź, nie stawka artykułu.
                .andExpect(jsonPath("$[?(@.ean == '2991150012347')].vatPercent").value(hasItem(5)))
                .andExpect(jsonPath("$[?(@.ean == '2991150012347')].catalogVat").value(not(hasItem(5))));
        // Inny artykuł z tym samym początkiem prefiksu nie łapie się.
        mvc.perform(get(url("/products?ean=2404150049205")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void suggestsWithModelAndExports() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                // Ser: warstwa bez modelu jest pewna, więc podrodzina modelu (inna) jej nie zmienia.
                new SuggestionModel.Answer(0, "Ser Liliput 350 g.", "serpol", "254401", List.of(), 0.7, "kg",
                        new BigDecimal("0.35"), false),
                // Chipsy: model zgodny z podobnymi nazwami i pewny; marka jak w kartotece, kod spoza nomenklatury
                // w alternatywach pominięty.
                new SuggestionModel.Answer(1, "Chipsy paprykowe 150g/12", "lajkonik", "010105",
                        List.of("999999", "010106"), 0.95, "kg", new BigDecimal("0.15"), null),
                // Pianki: model niepewny - podrodziny nie wpisujemy, są propozycje do wyboru.
                new SuggestionModel.Answer(2, "Pianki pasek pompon 30g", "Wisła", "010909", List.of("010904"),
                        0.6, "kg", new BigDecimal("0.03"), false)));

        String response = suggest(owner, items()).andExpect(status().isOk())
                .andExpect(jsonPath("$.modelUsed").value(true))
                .andExpect(jsonPath("$.items[0].key").value("a"))
                .andExpect(jsonPath("$.items[0].status").value("CERTAIN"))
                .andExpect(jsonPath("$.items[0].subfamilyCode").value("254302"))
                .andExpect(jsonPath("$.items[0].name").value("SER LILIPUT 350G"))
                .andExpect(jsonPath("$.items[0].brand").value("SERPOL"))
                .andExpect(jsonPath("$.items[0].proposals[0].code").value("254302"))
                .andExpect(jsonPath("$.items[0].proposals[0].sources").value(hasItem("PRODUCER")))
                .andExpect(jsonPath("$.items[1].status").value("AGREED"))
                .andExpect(jsonPath("$.items[1].subfamilyCode").value("010105"))
                .andExpect(jsonPath("$.items[1].name").value("CHIPSY PAPRYKOWE 150G"))
                .andExpect(jsonPath("$.items[1].brand").value("LAJKONIK"))
                .andExpect(jsonPath("$.items[1].proposals[*].code").value(not(hasItem("999999"))))
                .andExpect(jsonPath("$.items[1].proposals[1].code").value("010106"))
                .andExpect(jsonPath("$.items[2].status").value("TO_CHECK"))
                .andExpect(jsonPath("$.items[2].subfamilyCode").doesNotExist())
                .andExpect(jsonPath("$.items[2].proposals[0].code").value("010909"))
                .andExpect(jsonPath("$.items[2].proposals[1].code").value("010904"))
                .andExpect(jsonPath("$.items[2].name").value("PIANKI PASEK POMPON 30G"))
                .andExpect(jsonPath("$.items[2].brand").value("WISLA"))
                .andReturn().getResponse().getContentAsString();

        // Instrukcja ma drzewo nomenklatury, zapytanie wskazówki z kartoteki.
        ArgumentCaptor<String> instruction = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(model).suggest(instruction.capture(), prompt.capture());
        assertThat(instruction.getValue()).contains("    254302 SERY ZOLTE PLASTRY");
        assertThat(prompt.getValue()).contains("ten sam producent (prefiks EAN, 5 produktów")
                .contains("SER LILIPUT PLASTRY 150G | SERPOL | 254302")
                .contains("Mleko 3,2% 1 l  ->  MLEKO 3,2% 1L | LAKA");
        assertThat(jdbc.queryForObject("select count(*) from data_entry_suggestions where store_id = ?::uuid",
                Integer.class, storeId)).isEqualTo(3);

        // Eksport: plik Excel, a przy propozycjach to, co wyszło z tabeli.
        String chipsId = JsonPath.read(response, "$.items[1].id");
        byte[] file = mvc.perform(post(url("/export/xlsx")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"invoiceNumber":"FV/77/2026","sellerName":"SERY I CHIPSY SA","rows":[
                                 {"suggestionId":"%s","ean":"%s","quantity":12,"unitNet":2.5,"invoiceUnit":"szt.",
                                  "name":"CHIPSY PAPRYKA 150G","brand":"LAJKONIK","vatPercent":5,"salePrice":4.99,
                                  "subfamilyCode":"010105","unit":"kg","netContent":0.15,"status":"AGREED",
                                  "known":false},
                                 {"ean":"5900000000012","quantity":1,"unitNet":2,"name":"MLEKO","vatPercent":5,
                                  "known":true}]}""".formatted(chipsId, CHIPS_EAN)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString(".xlsx")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(file, 0, 2, StandardCharsets.US_ASCII)).isEqualTo("PK");
        assertThat(jdbc.queryForObject("select final_name from data_entry_suggestions where id = ?::uuid",
                String.class, chipsId)).isEqualTo("CHIPSY PAPRYKA 150G");
    }

    private static final String AUTO_NUMBER = "(?s).*<NR_DOKUMENTU>WPR/\\d{8}/\\d{6}</NR_DOKUMENTU>.*";

    @Test
    void invoiceXmlFile() throws Exception {
        String number = jdbc.queryForObject("select number from stores where id = ?::uuid", String.class, storeId);
        jdbc.update("""
                insert into suppliers (store_id, code, keyword, name, nip)
                values (?::uuid, '154', 'SERY', 'SERY I CHIPSY SP. Z O.O.', ?)""",
                storeId, SELLER_NIP);
        // Nagłówek z faktury KSeF i listy dostawców; kod spoza EAN-u (zastępczy z faktury) daje 13 zer.
        String table = """
                {"invoiceId":"%s","rows":[
                 {"ean":"%s","quantity":12,"unitNet":2.499,"name":"CHIPSY & PAPRYKA 150G",
                  "vatPercent":5,"known":false},
                 {"ean":"Gratis Lipton","quantity":1,"unitNet":0.01,"name":"GRATIS","vatPercent":23,
                  "known":false}]}""".formatted(invoiceId, CHIPS_EAN);
        var exported = mvc.perform(post(url("/export/xml")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(table))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        containsString("filename=\"" + number + "_154_SERY_I_CHIPSY_SP._Z_O.O._FV_77_2026.xml\"")))
                .andReturn().getResponse();
        byte[] file = exported.getContentAsByteArray();
        String exportId = exported.getHeader("X-Xml-Export-Id");
        assertThat(new String(file, Charset.forName("windows-1250"))).isEqualTo("""
                <?xml version="1.0" encoding="windows-1250"?>
                <DOKUMENT>
                \t<NAGLOWEK>
                \t\t<NR_DOKUMENTU>FV/77/2026</NR_DOKUMENTU>
                \t\t<DATA_DOKUMENTU>2026.10.30</DATA_DOKUMENTU>
                \t\t<KOD_DOSTAWCY>SERY I CHIPSY SP. Z O.O.</KOD_DOSTAWCY>
                \t\t<KOD_ODBIORCY>%s</KOD_ODBIORCY>
                \t\t<ILOSC_POZYCJI>2</ILOSC_POZYCJI>
                \t\t<WART_NET>30.00</WART_NET>
                \t\t<NIP_DOSTAWCY>%s</NIP_DOSTAWCY>
                \t</NAGLOWEK>
                \t<POZYCJE>
                \t\t<POZYCJA>
                \t\t\t<OPERACJA>D</OPERACJA>
                \t\t\t<LP>1</LP>
                \t\t\t<NAZWA>CHIPSY &amp; PAPRYKA 150G</NAZWA>
                \t\t\t<KOD_KRESKOWY>%s</KOD_KRESKOWY>
                \t\t\t<CENA_NET>2.499</CENA_NET>
                \t\t\t<PROC_RABAT>0.00</PROC_RABAT>
                \t\t\t<PROC_VAT>5.00</PROC_VAT>
                \t\t\t<PKWiU />
                \t\t\t<ILOSC>12.000</ILOSC>
                \t\t</POZYCJA>
                \t\t<POZYCJA>
                \t\t\t<OPERACJA>D</OPERACJA>
                \t\t\t<LP>2</LP>
                \t\t\t<NAZWA>GRATIS</NAZWA>
                \t\t\t<KOD_KRESKOWY>0000000000000</KOD_KRESKOWY>
                \t\t\t<CENA_NET>0.01</CENA_NET>
                \t\t\t<PROC_RABAT>0.00</PROC_RABAT>
                \t\t\t<PROC_VAT>23.00</PROC_VAT>
                \t\t\t<PKWiU />
                \t\t\t<ILOSC>1.000</ILOSC>
                \t\t</POZYCJA>
                \t</POZYCJE>
                </DOKUMENT>
                """.formatted(number, SELLER_NIP, CHIPS_EAN).replace("\n", "\r\n"));

        // Inny dostawca niż sprzedawca z faktury: nazwa i NIP z listy dostawców, numer faktury zastępuje numer z czasu
        // zapisu (program sklepu nie przyjmuje pustego), data zostaje.
        String otherSupplier = jdbc.queryForObject("""
                insert into suppliers (store_id, code, keyword, name, nip)
                values (?::uuid, '771', 'HURT', 'HURTOWNIA SP. Z O.O.', '5260250995') returning id::text""",
                String.class, storeId);
        mvc.perform(post(url("/export/xml")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(table.replaceFirst("\\{", "{\"supplierId\":\"" + otherSupplier + "\",")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"" + number
                                + "_HURTOWNIA_SP\\._Z_O\\.O\\._wprowadzanie_\\d{8}_\\d{6}\\.xml\".*")))
                .andExpect(content().string(matchesPattern(AUTO_NUMBER)))
                .andExpect(content().string(containsString("<DATA_DOKUMENTU>2026.10.30</DATA_DOKUMENTU>")))
                .andExpect(content().string(containsString("<KOD_DOSTAWCY>HURTOWNIA SP. Z O.O.</KOD_DOSTAWCY>")))
                .andExpect(content().string(containsString("<NIP_DOSTAWCY>5260250995</NIP_DOSTAWCY>")));

        // Tabela bez faktury: numer z czasu zapisu, bez dostawcy, nazwa pliku z datą.
        mvc.perform(post(url("/export/xml")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rows\":[{\"ean\":\"%s\",\"quantity\":1,\"unitNet\":2,\"name\":\"CHIPSY\",\"known\":false}]}"
                                .formatted(CHIPS_EAN)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"" + number + "_wprowadzanie_\\d{8}_\\d{6}\\.xml\".*")))
                .andExpect(content().string(matchesPattern(AUTO_NUMBER)));

        // Do historii trafia tylko plik, którego zapis na dysku przeglądarka potwierdziła; niepotwierdzony nie istnieje.
        mvc.perform(get(url("/xml-history")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(url("/xml-history/" + exportId)).cookie(owner)).andExpect(status().isNotFound());
        mvc.perform(post(url("/xml-history/" + exportId + "/saved")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(table))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/xml-history")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(exportId))
                .andExpect(jsonPath("$[0].documentNumber").value("FV/77/2026"))
                .andExpect(jsonPath("$[0].supplierName").value("SERY I CHIPSY SP. Z O.O."))
                .andExpect(jsonPath("$[0].lineCount").value(2))
                .andExpect(jsonPath("$[0].netValue").value(30.00));

        // Zapisany plik trafia do kolejki faktur do zamknięcia; ta sama faktura zapisana ponownie nie daje drugiego wpisu.
        String secondExportId = mvc.perform(post(url("/export/xml")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(table))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("X-Xml-Export-Id");
        mvc.perform(post(url("/xml-history/" + secondExportId + "/saved")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(table))
                .andExpect(status().isNoContent());
        String closingId = JsonPath.read(mvc.perform(get(url("/invoice-closings")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentNumber").value("FV/77/2026"))
                .andExpect(jsonPath("$[0].generatedAt").doesNotExist())
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        String closingIds = "{\"ids\":[\"" + closingId + "\"]}";
        mvc.perform(get(url("/invoice-closings")).cookie(owner))
                .andExpect(jsonPath("$[0].newArticlesPending").value(false));
        // Plik CADBEZP tej faktury z artykułem spoza kartoteki: zamknięcie pyta, czy go wprowadzono.
        mvc.perform(post(url("/export/product-file")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerName":"Impek","invoiceNumber":"FV/77/2026","rows":[{
                                 "ean":"5901414299422","name":"NOWY ARTYKUL","unit":"szt.","netContent":1,
                                 "purchasePrice":1,"vatPercent":5,"salePrice":2,"subfamilyCode":"010205"}]}"""))
                .andExpect(status().isOk());
        mvc.perform(get(url("/invoice-closings")).cookie(owner))
                .andExpect(jsonPath("$[0].newArticlesPending").value(true));
        // „Tak” w oknie zamykania: artykuł zostaje szkicem, a faktura przestaje pytać.
        mvc.perform(post(url("/invoice-closings/new-articles")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(closingIds))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdIds.length()").value(1));
        mvc.perform(get(url("/invoice-closings")).cookie(owner))
                .andExpect(jsonPath("$[0].newArticlesPending").value(false));
        mvc.perform(post(url("/invoice-closings/generated")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(closingIds))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].generatedAt").exists());
        // Wygenerowana faktura zostaje na liście, a usunięcie ma "Przywróć".
        mvc.perform(post(url("/invoice-closings/delete")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(closingIds))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(url("/invoice-closings/restore")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(closingIds))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].generatedAt").exists());
        // Ta sama faktura zapisana znowu po zamknięciu i usunięciu z listy: wraca do kolejki z nowym plikiem.
        mvc.perform(post(url("/invoice-closings/delete")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(closingIds))
                .andExpect(status().isOk());
        String thirdExportId = mvc.perform(post(url("/export/xml")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(table))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("X-Xml-Export-Id");
        mvc.perform(post(url("/xml-history/" + thirdExportId + "/saved")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(table))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/invoice-closings")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(closingId))
                .andExpect(jsonPath("$[0].generatedAt").doesNotExist());
        assertThat(jdbc.queryForObject(
                "select export_id::text from data_entry_invoice_closings where id = ?::uuid", String.class, closingId))
                .isEqualTo(thirdExportId);

        mvc.perform(get(url("/xml-history/" + exportId + "/file")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(content().bytes(file));
        mvc.perform(get(url("/xml-history/" + exportId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.otherStore").value(false))
                .andExpect(jsonPath("$.document.invoiceId").value(invoiceId.toString()))
                .andExpect(jsonPath("$.document.lines[0].ean").value(CHIPS_EAN))
                .andExpect(jsonPath("$.document.lines[0].quantity").value(12))
                .andExpect(jsonPath("$.document.lines[0].unitNet").value(2.499))
                .andExpect(jsonPath("$.document.lines[1].ean").doesNotExist())
                .andExpect(jsonPath("$.document.lines[1].fallbackCode").value("GRATIS"))
                .andExpect(jsonPath("$.draft").doesNotExist());

        // Zapisy tymczasowe: z tabelą z przeglądarki, najwyżej 10 (starszy dostaje znacznik), usunięcie z "Przywróć".
        String first = null;
        for (int i = 0; i < 11; i++) {
            String saved = mvc.perform(post(url("/xml-temporary")).cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"export\":%s,\"draft\":\"{\\\"rows\\\":[%d]}\"}".formatted(table, i)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.documentNumber").value("FV/77/2026"))
                    .andReturn().getResponse().getContentAsString();
            if (i == 0) {
                first = JsonPath.read(saved, "$.id");
            }
        }
        String temporary = mvc.perform(get(url("/xml-temporary")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(10))
                .andExpect(jsonPath("$[*].id", not(hasItem(first))))
                .andReturn().getResponse().getContentAsString();
        String newest = JsonPath.read(temporary, "$[0].id");
        mvc.perform(get(url("/xml-history/" + newest)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.draft").value("{\"rows\":[10]}"))
                .andExpect(jsonPath("$.document.lines.length()").value(2));
        mvc.perform(delete(url("/xml-temporary/" + newest)).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9));
        mvc.perform(post(url("/xml-temporary/" + newest + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(10))
                .andExpect(jsonPath("$[0].id").value(newest));
        // Zapisy tymczasowe nie są w historii zapisanych na dysku.
        mvc.perform(get(url("/xml-history")).cookie(owner)).andExpect(jsonPath("$.length()").value(3));

        // Plik z dysku: faktura z KSeF po NIP-ie i numerze; plik innego sklepu jest oznaczony.
        mvc.perform(multipart(url("/xml-documents"))
                        .file(new MockMultipartFile("file", "faktura.xml", "application/xml", file))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileName").value("faktura.xml"))
                .andExpect(jsonPath("$.document.invoiceId").value(invoiceId.toString()))
                .andExpect(jsonPath("$.document.lines.length()").value(2));
        byte[] otherStore = new String(file, Charset.forName("windows-1250"))
                .replace("<KOD_ODBIORCY>" + number, "<KOD_ODBIORCY>39270")
                .replace("FV/77/2026", "FS-1/26").getBytes(Charset.forName("windows-1250"));
        mvc.perform(multipart(url("/xml-documents"))
                        .file(new MockMultipartFile("file", "inny.xml", "application/xml", otherStore))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.otherStore").value(true))
                .andExpect(jsonPath("$.recipientCode").value("39270"))
                .andExpect(jsonPath("$.document.invoiceId").doesNotExist())
                .andExpect(jsonPath("$.document.invoiceNumber").value("FS-1/26"))
                .andExpect(jsonPath("$.document.sellerNip").value(SELLER_NIP))
                .andExpect(jsonPath("$.document.netTotal").value(30.00));
        mvc.perform(multipart(url("/xml-documents"))
                        .file(new MockMultipartFile("file", "zly.xml", "application/xml",
                                "<FAKTURA/>".getBytes(StandardCharsets.UTF_8)))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void marksDepositAndKeepsItAndBrandOutOfName() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                // Kaucję widać w nazwie z faktury, model jej nie zgłosił i zostawił ją razem z marką w nazwie.
                new SuggestionModel.Answer(0, "Hortex Napój Jabłko KAUCJA 330ml", "Hortex", "010909", List.of(), 0.6,
                        "L", new BigDecimal("0.33"), false),
                // Tylko model wie, że to puszka z kaucją.
                new SuggestionModel.Answer(1, "Piwo jasne 500ml", "Tyskie", "010909", List.of(), 0.6, "L",
                        new BigDecimal("0.5"), true)));

        suggest(owner, """
                {"items":[
                  {"key":"a","ean":null,"invoiceName":"Hortex Napój Jabłko 0.33L Puszka KAUCJA","invoiceUnit":"szt."},
                  {"key":"b","ean":null,"invoiceName":"Piwo Tyskie 0,5l","invoiceUnit":"szt."},
                  {"key":"c","ean":null,"invoiceName":"Sok jabłkowy bez kaucji 1l","invoiceUnit":"szt."}
                ]}""").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("NAPOJ JABLKO 330ML"))
                .andExpect(jsonPath("$.items[0].brand").value("HORTEX"))
                .andExpect(jsonPath("$.items[0].deposit").value(true))
                .andExpect(jsonPath("$.items[1].name").value("PIWO JASNE 500ML"))
                .andExpect(jsonPath("$.items[1].deposit").value(true))
                .andExpect(jsonPath("$.items[2].deposit").value(false));
    }

    @Test
    void modelSpellingMistakesGetInvoiceSpelling() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                // Model zapisał wymowę zamiast zdjąć ogonek.
                new SuggestionModel.Answer(0, "RZUREK SLASKI 500ML", "", "010909", List.of(), 0.6, "L",
                        new BigDecimal("0.5"), false),
                new SuggestionModel.Answer(1, "CHERBATA ZIELONA", "", "010909", List.of(), 0.6, "szt.", BigDecimal.ONE,
                        false)));

        suggest(owner, """
                {"items":[
                  {"key":"a","ean":null,"invoiceName":"Żurek śląski 500ml","invoiceUnit":"szt."},
                  {"key":"b","ean":null,"invoiceName":"Herbata zielona 20 torebek","invoiceUnit":"szt."}
                ]}""").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("ZUREK SLASKI 500ML"))
                .andExpect(jsonPath("$.items[1].name").value("HERBATA ZIELONA"));
    }

    @Test
    void tobaccoKeepsBrandInName() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                new SuggestionModel.Answer(0, "Winston Blue Superline", "Winston", "390101", List.of(), 0.9, "szt.",
                        BigDecimal.ONE, false),
                new SuggestionModel.Answer(1, "Winston Krem do rąk", "Winston", "010909", List.of(), 0.9, "szt.",
                        BigDecimal.ONE, false)));

        suggest(owner, """
                {"items":[
                  {"key":"a","ean":null,"invoiceName":"P.Winston Blue Superline /10/ (25.50)","invoiceUnit":"szt."},
                  {"key":"b","ean":null,"invoiceName":"Winston Krem do rąk","invoiceUnit":"szt."}
                ]}""").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("WINSTON BLUE SUPERLINE"))
                .andExpect(jsonPath("$.items[0].brand").value("WINSTON"))
                .andExpect(jsonPath("$.items[1].name").value("KREM DO RAK"));
    }

    @Test
    void drinksGetBrandInFrontOfNameWhenItFits() throws Exception {
        String nomenclatureImport = jdbc.queryForObject(
                "select last_import_id::text from nomenclatures where store_id = ?::uuid and code = '01'", String.class,
                storeId);
        for (String[] item : new String[][] {{"66", "REGION", "66_NAPOJE"}, {"6601", "FAMILY", "NAPOJE GAZOWANE"},
                {"660101", "SUBFAMILY", "COLA"}}) {
            jdbc.update("""
                    insert into nomenclatures (store_id, code, level, name, last_import_id, parent_id)
                    values (?::uuid, ?, ?, ?, ?::uuid, (select n.id from nomenclatures n
                        where n.store_id = ?::uuid and n.code = left(?, length(?) - 2)))""",
                    storeId, item[0], item[1], item[2], nomenclatureImport, storeId, item[0], item[0]);
        }
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                new SuggestionModel.Answer(0, "Napój Coca-Cola Zero 500ml", "Coca-Cola", "660101", List.of(), 0.6,
                        "L", new BigDecimal("0.5"), true),
                // Z marką byłoby 33 znaki.
                new SuggestionModel.Answer(1, "Napój gazowany limonka 330ml", "Hortex", "660101", List.of(), 0.6, "L",
                        new BigDecimal("0.33"), true),
                // Poza napojami marka zostaje tylko w swojej kolumnie.
                new SuggestionModel.Answer(2, "Chipsy paprykowe 150g", "Lay's", "010105", List.of(), 0.6, "kg",
                        new BigDecimal("0.15"), false)));

        suggest(owner, """
                {"items":[
                  {"key":"a","ean":null,"invoiceName":"Coca-Cola Zero 0,5l PET","invoiceUnit":"szt."},
                  {"key":"b","ean":null,"invoiceName":"Hortex napój gazowany limonka 0,33l","invoiceUnit":"szt."},
                  {"key":"c","ean":null,"invoiceName":"Lay's chipsy paprykowe 150g","invoiceUnit":"szt."}
                ]}""").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("COCA-COLA NAPOJ ZERO 500ML"))
                .andExpect(jsonPath("$.items[1].name").value("NAPOJ GAZOWANY LIMONKA 330ML"))
                .andExpect(jsonPath("$.items[2].name").value("CHIPSY PAPRYKOWE 150G"));
    }

    @Test
    void recordsTokenUsageOfModelForStore() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        // Jak klient Gemini: po odpowiedzi zapisuje usageMetadata i modelVersion (w wątku paczki).
        when(model.suggest(anyString(), anyString())).thenAnswer(invocation -> {
            usageMeter.record(AiFeature.DATA_ENTRY_SUGGESTIONS, "test-model", JsonMapper.builder().build().readTree("""
                    {"modelVersion":"gemini-3.5-flash-lite","usageMetadata":{"promptTokenCount":1200,
                     "candidatesTokenCount":300,"thoughtsTokenCount":50,"totalTokenCount":1550}}"""));
            return List.of(new SuggestionModel.Answer(2, "Pianki 30g", "Wisła", "010909", List.of(), 0.6, "kg",
                    new BigDecimal("0.03"), false));
        });

        suggest(owner, items()).andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.model").value("gemini-3.5-flash-lite"))
                .andExpect(jsonPath("$.usage.requests").value(1))
                .andExpect(jsonPath("$.usage.promptTokens").value(1200))
                .andExpect(jsonPath("$.usage.totalTokens").value(1550));

        String today = java.time.LocalDate.now(com.intermanage.backend.common.component.StoreTime.ZONE).toString();
        mvc.perform(get("/api/stores/" + storeId + "/ai-usage").param("from", today).param("to", today).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].model").value("gemini-3.5-flash-lite"))
                .andExpect(jsonPath("$.rows[0].feature").value("DATA_ENTRY_SUGGESTIONS"))
                .andExpect(jsonPath("$.rows[0].outputTokens").value(300))
                // 1200 wejścia po 0,30 $ i 350 odpowiedzi z myśleniem po 2,50 $ za milion
                .andExpect(jsonPath("$.rows[0].costUsd").value(0.001235))
                .andExpect(jsonPath("$.total.costUsd").value(0.001235))
                .andExpect(jsonPath("$.total.totalTokens").value(1550));
    }

    /** Nazwa i marka od mocnego modelu, podrodzina i miara od małego; pominięta pozycja i awaria = wszystko od małego. */
    @Test
    void takesNameAndBrandFromStrongModel() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("maly");
        when(model.namingModel()).thenReturn("mocny");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                new SuggestionModel.Answer(1, "Chipsy 150g", "zla marka", "010105", List.of(), 0.95, "kg",
                        new BigDecimal("0.15"), null),
                new SuggestionModel.Answer(2, "Pianki pasek pompon 30g", "Wisła", "010909", List.of(), 0.6, "kg",
                        new BigDecimal("0.03"), false)));
        when(model.names(anyString())).thenReturn(List.of(
                new SuggestionModel.Naming(1, "Chipsy paprykowe 140g", "Lajkonik"),
                new SuggestionModel.Naming(7, "Spoza paczki", "X")));

        suggest(owner, items()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[1].name").value("CHIPSY PAPRYKOWE 150G"))
                .andExpect(jsonPath("$.items[1].brand").value("LAJKONIK"))
                .andExpect(jsonPath("$.items[1].subfamilyCode").value("010105"))
                .andExpect(jsonPath("$.items[2].name").value("PIANKI PASEK POMPON 30G"))
                .andExpect(jsonPath("$.items[2].brand").value("WISLA"));
        assertThat(jdbc.queryForList("select model from data_entry_suggestions where store_id = ?::uuid and model_ok",
                String.class, storeId)).containsExactlyInAnyOrder("maly + mocny", "maly");

        when(model.names(anyString())).thenThrow(new SuggestionModel.Unavailable("Model jest chwilowo przeciążony"));
        suggest(owner, items()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[1].name").value("CHIPSY 150G"))
                .andExpect(jsonPath("$.items[1].brand").value("ZLA MARKA"));
    }

    @Test
    void shortensTooLongNames() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString())).thenReturn(List.of(
                new SuggestionModel.Answer(2, "Pianki pasek pompon truskawkowo-malinowe 30g", "Wisła", "010909",
                        List.of(), 0.6, "kg", new BigDecimal("0.03"), false)));
        when(model.shorten(anyString()))
                .thenReturn(List.of(new SuggestionModel.Shortened(0, "pianki pompon trusk-mal")));

        suggest(owner, items()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[2].name").value("PIANKI POMPON TRUSK-MAL 30G"));

        // Skracana tylko nazwa za długa, z limitem bez miary (30 - "30G" - spacja).
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(model).shorten(prompt.capture());
        assertThat(prompt.getValue()).contains("obecnie: PIANKI PASEK POMPON TRUSKAWKOWO-MALINOWE (")
                .contains("limit: 26 znaków").doesNotContain("id=1");
    }

    @Test
    void withoutModelProposesFromCatalog() throws Exception {
        when(model.available()).thenReturn(true);
        when(model.name()).thenReturn("test-model");
        when(model.suggest(anyString(), anyString()))
                .thenThrow(new SuggestionModel.Unavailable("Model jest chwilowo przeciążony"));

        suggest(owner, items()).andExpect(status().isOk())
                .andExpect(jsonPath("$.modelUsed").value(false))
                .andExpect(jsonPath("$.message").value(containsString("przeciążony")))
                .andExpect(jsonPath("$.items[0].status").value("CERTAIN"))
                .andExpect(jsonPath("$.items[0].subfamilyCode").value("254302"))
                .andExpect(jsonPath("$.items[0].name").doesNotExist())
                .andExpect(jsonPath("$.items[0].unit").value("kg"))
                .andExpect(jsonPath("$.items[0].netContent").value(0.35))
                .andExpect(jsonPath("$.items[1].status").value("TO_CHECK"))
                .andExpect(jsonPath("$.items[1].proposals[0].code").value("010105"))
                .andExpect(jsonPath("$.items[1].proposals[0].sources").value(hasItem("NAMES")));

        // Model nieskonfigurowany: bez zapytania, z wyjaśnieniem.
        when(model.available()).thenReturn(false);
        suggest(owner, items()).andExpect(jsonPath("$.modelUsed").value(false))
                .andExpect(jsonPath("$.message").value(containsString("nie jest skonfigurowany")));

        // Bez nomenklatury AI nie ma z czego wybierać.
        jdbc.update("delete from nomenclatures where store_id = ?::uuid", storeId);
        suggest(owner, items()).andExpect(status().isConflict());
    }

    @Test
    void permissions() throws Exception {
        // Samo narzędzie wystarczy do pracy z fakturami KSeF (bez osobnego dostępu do KSeF), ale nie do propozycji AI.
        // Sprzedawca z listy dostawców: fakturę dostawcy spoza listy sprzed 14 dni pracownik otwiera tylko w pracy sklepu.
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?::uuid, '9901', 'SERY I CHIPSY SA', ?)",
                storeId, SELLER_NIP);
        Cookie viewer = employee("{\"DATA_ENTRY\":\"VIEW\"}", storeId);
        mvc.perform(get(url("/nomenclatures")).cookie(viewer)).andExpect(status().isOk());
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(viewer)).andExpect(status().isOk());
        mvc.perform(get("/api/stores/" + storeId + "/ksef/invoices/" + invoiceId + "/xml").cookie(viewer))
                .andExpect(status().isOk());
        suggest(viewer, items()).andExpect(status().isForbidden());
        verify(model, never()).suggest(anyString(), anyString());

        // Inne narzędzie bez wprowadzania danych nie wczytuje faktury do tabeli.
        Cookie seller = employee("{\"SALES\":\"EDIT\"}", storeId);
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(seller)).andExpect(status().isForbidden());

        // Pracownik innego sklepu.
        Cookie stranger = employee("{\"DATA_ENTRY\":\"EDIT\",\"KSEF_INVOICES\":\"VIEW\"}", createStore());
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(stranger)).andExpect(status().isForbidden());
        suggest(stranger, items()).andExpect(status().isForbidden());
    }

    @Test
    void promoPricesQueueKeepsNewestPricePerEanUntilMacro() throws Exception {
        String first = """
                {"document":"GOBARTO · FV/1","items":[
                 {"ean":"5900000000012","itm8":"1234567","name":"KAWA 250G","salePrice":19.99,"vatCode":"1",
                  "promoPrice":14.99,"promoTo":"2026-12-01"},
                 {"ean":"5904634010327","itm8":"7654321","name":"HERBATA","salePrice":6.49,"vatCode":"2"}]}""";
        mvc.perform(post(url("/promo-prices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        // Ten sam EAN z kolejnego dokumentu, zanim poszedł do makra: zostaje tylko nowsza cena.
        String list = mvc.perform(post(url("/promo-prices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"document":"FV/2","items":[{"ean":"5900000000012","itm8":"1234567",
                                 "name":"KAWA 250G","salePrice":20.49,"vatCode":"1"}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].salePrice").value(20.49))
                .andExpect(jsonPath("$[0].document").value("FV/2"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(list, "$[0].id");
        mvc.perform(post(url("/promo-prices/generated")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + id + "\"]}"))
                .andExpect(jsonPath("$[0].generatedAt").isNotEmpty());
        mvc.perform(post(url("/promo-prices/delete")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + id + "\"]}"))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(post(url("/promo-prices/restore")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + id + "\"]}"))
                .andExpect(jsonPath("$.length()").value(2));
        // Ponowny zapis dokumentu z tą samą ceną, już wygenerowaną: bez drugiego wpisu.
        mvc.perform(post(url("/promo-prices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"ean":"5900000000012","itm8":"1234567","name":"KAWA 250G",
                                 "salePrice":20.49,"vatCode":"1"}]}"""))
                .andExpect(jsonPath("$.length()").value(2));
        // Zła stawka VAT nie trafia do kolejki.
        mvc.perform(post(url("/promo-prices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"ean":"5900000000012","itm8":"1234567","name":"KAWA",
                                 "salePrice":20.49,"vatCode":"9"}]}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void priceControlFile() throws Exception {
        String supplierId = jdbc.queryForObject("""
                insert into suppliers (store_id, code, keyword, name, nip)
                values (?::uuid, '98', 'GOBARTO', 'GOBARTO S.A.', '6991781489') returning id::text""",
                String.class, storeId);
        // Dostawca po NIP-ie sprzedawcy; EAN-8 dopełniony do 13 cyfr, kod zastępczy i cena 0 pominięte.
        String body = """
                {"sellerNip":"699-178-14-89","invoiceNumber":"FV/9","rows":[
                 {"ean":"2432710000000","salePrice":7.99},{"ean":"5904634010327","salePrice":4.99},
                 {"ean":"12345670","salePrice":23.49},{"ean":"SZYNKA","salePrice":1},
                 {"ean":"5900000000012","salePrice":0}]}""";
        byte[] file = mvc.perform(post(url("/export/price-control")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"CTRLPRIX_\\d{8}_\\d{6}_GOBARTO_wlasciciel\\.traite0\".*")))
                .andExpect(header().string("X-Supplier-Code", "98"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(file, StandardCharsets.US_ASCII)).isEqualTo("""
                243271000000000000000000000000799\r
                590463401032700000000000000000499\r
                000001234567000000000000000002349\r
                """);

        // Historia: plik da się zapisać ponownie z tą samą nazwą i treścią.
        String id = jdbc.queryForObject(
                "select id::text from data_entry_price_control_files where store_id = ?::uuid", String.class, storeId);
        mvc.perform(get(url("/price-control-files")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending[0].id").value(id))
                .andExpect(jsonPath("$.pending[0].supplierCode").value("98"))
                .andExpect(jsonPath("$.pending[0].invoiceNumber").value("FV/9"))
                .andExpect(jsonPath("$.pending[0].lineCount").value(3))
                .andExpect(jsonPath("$.pending[0].loadedAt").doesNotExist())
                .andExpect(jsonPath("$.loaded.length()").value(0));
        assertThat(mvc.perform(get(url("/price-control-files/" + id + "/file")).cookie(owner))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).isEqualTo(file);
        mvc.perform(get(url("/price-control-files/pending-count")).cookie(owner))
                .andExpect(jsonPath("$.count").value(1));

        // Ponowny zapis: ta sama treść pod nazwą z nową godziną (program sklepu nie wczytuje znanej nazwy), lista ją zapamiętuje.
        String oldName = jdbc.queryForObject("select file_name from data_entry_price_control_files where id = ?::uuid",
                String.class, id);
        jdbc.update("update data_entry_price_control_files set file_name = ? where id = ?::uuid",
                oldName.replaceFirst("_\\d{8}_\\d{6}_", "_20260101_000000_"), id);
        assertThat(mvc.perform(post(url("/price-control-files/" + id + "/resave")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"CTRLPRIX_(?!20260101_000000)\\d{8}_\\d{6}_GOBARTO_wlasciciel\\.traite0\".*")))
                .andReturn().getResponse().getContentAsByteArray()).isEqualTo(file);
        assertThat(jdbc.queryForObject("select file_name from data_entry_price_control_files where id = ?::uuid",
                String.class, id)).doesNotContain("20260101_000000");

        // Program sklepu wczytał plik (.Traite1 w folderze): plik przechodzi do wgranych, ponowne wczytanie podnosi liczbę.
        mvc.perform(post(url("/price-control-files/seen")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"files\":[{\"id\":\"" + id + "\",\"processedCount\":1}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending.length()").value(0))
                .andExpect(jsonPath("$.loaded[0].id").value(id))
                .andExpect(jsonPath("$.loaded[0].processedCount").value(1))
                .andExpect(jsonPath("$.loaded[0].loadedManually").value(false));
        mvc.perform(post(url("/price-control-files/seen")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"files\":[{\"id\":\"" + id + "\",\"processedCount\":2}]}"))
                .andExpect(jsonPath("$.loaded[0].processedCount").value(2));

        // Cofnięcie i ręczne oznaczenie, potem usunięcie z listy (znacznik) i przywrócenie.
        mvc.perform(delete(url("/price-control-files/" + id + "/loaded")).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.pending[0].id").value(id));
        mvc.perform(put(url("/price-control-files/" + id + "/loaded")).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.loaded[0].loadedManually").value(true))
                .andExpect(jsonPath("$.loaded[0].processedCount").doesNotExist());
        mvc.perform(put(url("/price-control-files/" + id + "/loaded")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(delete(url("/price-control-files/" + id)).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.loaded.length()").value(0));
        assertThat(jdbc.queryForObject("select deleted_at is not null from data_entry_price_control_files where id = ?::uuid",
                Boolean.class, id)).isTrue();
        mvc.perform(post(url("/price-control-files/" + id + "/restore")).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.loaded[0].id").value(id));

        // Dostawca nie jest wymagany: bez hasła i spoza listy w nazwie pliku stoi login (jak w etykietach).
        jdbc.update("update suppliers set keyword = null where id = ?::uuid", supplierId);
        mvc.perform(post(url("/export/price-control")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"CTRLPRIX_\\d{8}_\\d{6}_wlasciciel_wlasciciel\\.traite0\".*")));
        mvc.perform(post(url("/export/price-control")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sellerNip\":\"5260250995\",\"rows\":[{\"ean\":\"5904634010327\",\"salePrice\":4.99}]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Supplier-Code", ""));
    }

    @Test
    void protocolFiles() throws Exception {
        String settings = "/api/stores/" + storeId + "/proto-settings";
        // Bez zapisanych ustawień: domyślny folder i wszystkie protokoły widoczne.
        mvc.perform(get(settings).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.folderPath").value("N:\\AVISOCONFIG\\BACKUP"))
                .andExpect(jsonPath("$.defaultFolder").value(true))
                .andExpect(jsonPath("$.hiddenProtocols.length()").value(0))
                // Folder nowych artykułów też ma domyślną ścieżkę aplikacji.
                .andExpect(jsonPath("$.productFileFolderPath").value("H:\\GCOM\\INTERMANAGE\\CAD_BEZP"));

        // Plik nowych i zmienionych artykułów (CADBEZP): stary Excel, nazwa z dostawcy i numeru faktury.
        byte[] products = mvc.perform(post(url("/export/product-file")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerName":"Impek","invoiceNumber":"FV/1","rows":[{
                                 "ean":"5901414299422","name":"ST.STAND CIAHIT+HIT MINIS","brand":"HIT","unit":"szt.",
                                 "netContent":1,"purchasePrice":0.01,"vatPercent":5,"salePrice":0.02,
                                 "subfamilyCode":"010205"}]}"""))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("CADBEZP-IMPEK-FV_1.xls")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(products).startsWith((byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0);
        mvc.perform(post(url("/export/product-file")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rows\":[]}"))
                .andExpect(status().isBadRequest());

        // Plik PROTO1 (likwidacje): ilości ze znakiem, ten sam artykuł zsumowany, 0 pominięte, w nazwie znacznik protokołu (makro protokołu szuka
        // po nim pliku w historii Mercalys) i login.
        String lines = """
                {"lines":[{"ean":"5900000000012","quantity":3},{"ean":"5900000000036","quantity":-0.5},
                 {"ean":"05900000000012","quantity":-1},{"ean":"5900000000043","quantity":0}]}""";
        byte[] file = mvc.perform(post(url("/protocols/LIQUIDATION")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(lines))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(
                                ".*filename=\"PROTO1_\\d{8}_\\d{6}_IM[A-Z2-9]{6}_wlasciciel\\.Traite0\".*")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(file, StandardCharsets.US_ASCII))
                .isEqualTo("5900000000012000002000\r\n5900000000036-00000500\r\n");
        // MM powstaje tylko dla wskazanego sklepu (transfer-notes/issue), nigdy jako sam plik.
        mvc.perform(post(url("/protocols/TRANSFER")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(lines))
                .andExpect(status().isConflict());

        // Plik zamówienia COMMANDE: EAN i ilość na 2 cyfrach; ilość spoza 1-99 odrzuca plik.
        byte[] order = mvc.perform(post(url("/export/order")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"ean\":\"5900000000012\",\"quantity\":3}]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"COMMANDE_\\d{8}_\\d{6}_wlasciciel_wlasciciel\\.traite0\".*")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(order, StandardCharsets.US_ASCII)).isEqualTo("590000000001203\r\n");
        mvc.perform(post(url("/export/order")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"ean\":\"5900000000012\",\"quantity\":100}]}"))
                .andExpect(status().isBadRequest());

        // Ukryty protokół nie powstaje; folder sklepu wraca w ustawieniach.
        mvc.perform(put(settings).cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"folderPath\":\" D:\\\\proto \",\"hiddenProtocols\":[\"DONATION\",\"ADVERTISING\"],"
                                + "\"productFileFolderPath\":\"N:\\\\cadbezp\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.folderPath").value("D:\\proto"))
                .andExpect(jsonPath("$.productFileFolderPath").value("N:\\cadbezp"))
                .andExpect(jsonPath("$.defaultFolder").value(false))
                .andExpect(jsonPath("$.hiddenProtocols", hasItem("DONATION")))
                .andExpect(jsonPath("$.updatedBy").isNotEmpty());
        mvc.perform(post(url("/protocols/DONATION")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(lines))
                .andExpect(status().isBadRequest());

        // Same zera albo kody niebędące EAN-em: brak pliku.
        mvc.perform(post(url("/protocols/LIQUIDATION")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"ean\":\"5900000000012\",\"quantity\":0}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(url("/protocols/LIQUIDATION")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"ean\":\"KF-400\",\"quantity\":1}]}"))
                .andExpect(status().isBadRequest());

        // Ustawienia zmienia tylko osoba, która zapisuje pliki PROTO; odczyt każdy z dostępem do sklepu.
        Cookie viewer = employee("{\"DATA_ENTRY\":\"VIEW\"}", storeId);
        mvc.perform(get(settings).cookie(viewer)).andExpect(status().isOk());
        mvc.perform(put(settings).cookie(viewer)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"folderPath\":null,\"hiddenProtocols\":[]}"))
                .andExpect(status().isForbidden());
    }

    private String items() {
        return """
                {"invoiceId":"%s","sellerNip":"%s","sellerName":"SERY I CHIPSY SA",
                 "examples":[{"invoiceName":"Mleko 3,2%% 1 l","catalogName":"MLEKO 3,2%% 1L","brand":"LAKA"}],
                 "items":[
                  {"key":"a","ean":"%s","invoiceName":"Ser Liliput 350g /12/","invoiceUnit":"szt."},
                  {"key":"b","ean":"%s","invoiceName":"Chipsy paprykowe 150g/12","invoiceUnit":"szt."},
                  {"key":"c","ean":"%s","invoiceName":"Wisła Pianka Pasek Pom pon magic 30g/30","invoiceUnit":"szt."}
                 ]}""".formatted(invoiceId, SELLER_NIP, CHEESE_EAN, CHIPS_EAN, MARSHMALLOW_EAN);
    }

    @Test
    void invoicePickerTracksStatusesOtherStoresAndSkippedSuppliers() throws Exception {
        // Nowa faktura czeka na wczytanie; korekty to osobna kategoria.
        mvc.perform(get(url("/invoices")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoices.length()").value(1))
                .andExpect(jsonPath("$.invoices[0].invoice.id").value(invoiceId))
                .andExpect(jsonPath("$.invoices[0].status").doesNotExist());
        mvc.perform(get(url("/invoices?kind=CORRECTIONS")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(0));

        // Wczytana w innym sklepie tej samej firmy: tutaj nic nie zmienia (liczy się dopiero dokument), dalej do wczytania.
        String other = createStore();
        jdbc.update("""
                insert into ksef_connections (store_id, nip, certificate_pem, private_key_pem, password_encrypted,
                    certificate_subject, certificate_valid_to, updated_at)
                select ?::uuid, nip, 'x', 'x', 'x', 'TEST', now() + interval '1 year', now()
                from ksef_connections where store_id = ?::uuid""", other, storeId);
        mvc.perform(post("/api/stores/" + other + "/data-entry/invoices/" + invoiceId + "/marks").with(csrf())
                        .cookie(owner).contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"LOADED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOADED"));
        mvc.perform(get(url("/invoices")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(1))
                .andExpect(jsonPath("$.invoices[0].status").doesNotExist())
                .andExpect(jsonPath("$.invoices[0].otherStores").doesNotExist());

        // Pobrana (wydruk podstawowy) to tylko informacja: faktura dalej czeka na wczytanie.
        mvc.perform(get(url("/invoices/" + invoiceId + "/pdf")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));
        mvc.perform(get(url("/invoices")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(1))
                .andExpect(jsonPath("$.invoices[0].status").doesNotExist())
                .andExpect(jsonPath("$.invoices[0].downloadedAt").exists());
        mvc.perform(get(url("/invoices?status=DONE")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(0));

        // Wczytana tutaj: znika z listy do wczytania, jest wśród wczytanych.
        mark("LOADED").andExpect(jsonPath("$.status").value("LOADED"));
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(get(url("/invoices?status=DONE")).cookie(owner))
                .andExpect(jsonPath("$.invoices[0].status").value("LOADED"));

        mvc.perform(get(url("/invoices/" + invoiceId + "/pdf?variant=FULL")).cookie(owner))
                .andExpect(status().isOk());
        mvc.perform(get(url("/invoices?status=DONE")).cookie(owner))
                .andExpect(jsonPath("$.invoices[0].status").value("LOADED"))
                .andExpect(jsonPath("$.invoices[0].downloadedAt").exists());

        // Powrót na listę (informacja o pobraniu zostaje), potem "nie moja faktura" w worku z wczytanymi.
        mvc.perform(delete(url("/invoices/" + invoiceId + "/marks")).with(csrf()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(jsonPath("$.downloadedAt").exists());
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(1));
        mark("NOT_MINE").andExpect(jsonPath("$.status").value("NOT_MINE"));
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(delete(url("/invoices/" + invoiceId + "/marks")).with(csrf()).cookie(owner))
                .andExpect(status().isOk());

        // Dostawca pominięty w Fakturach KSeF też znika z okna i wraca z "Pokaż pomijanych".
        String ksefSkipped = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/ksef/settings/skipped-suppliers")
                        .with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nip\":\"" + SELLER_NIP + "\",\"name\":\"SERY I CHIPSY SA\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.skippedSuppliers[0].id");
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(get(url("/invoices?status=ALL")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(get(url("/invoices?showSkipped=true")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(1));
        mvc.perform(delete("/api/stores/" + storeId + "/ksef/settings/skipped-suppliers/" + ksefSkipped)
                .with(csrf()).cookie(owner)).andExpect(status().isOk());

        // Pomijany dostawca znika z okna; usunięcie z listy (znacznik) i przywrócenie.
        String skipped = JsonPath.read(mvc.perform(post(url("/skipped-suppliers")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sellerNip\":\"" + SELLER_NIP + "\",\"sellerName\":\"SERY I CHIPSY SA\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(get(url("/invoices?showSkipped=true")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(1));
        mvc.perform(get(url("/skipped-suppliers")).cookie(owner))
                .andExpect(jsonPath("$[0].sellerName").value("SERY I CHIPSY SA"));
        mvc.perform(delete(url("/skipped-suppliers/" + skipped)).with(csrf()).cookie(owner))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(1));
        mvc.perform(post(url("/skipped-suppliers/" + skipped + "/restore")).with(csrf()).cookie(owner))
                .andExpect(status().isOk());
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));

        // Odkładany dostawca: jego faktury są od razu w "Wczytane" (zmiana trybu zastępuje regułę pomijania).
        mvc.perform(post(url("/skipped-suppliers")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sellerNip\":\"" + SELLER_NIP + "\",\"mode\":\"DONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DONE"))
                .andExpect(jsonPath("$.sellerName").value("SERY I CHIPSY SA"));
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        String doneRule = JsonPath.read(mvc.perform(get(url("/skipped-suppliers")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        mvc.perform(get(url("/invoices?status=DONE")).cookie(owner))
                .andExpect(jsonPath("$.invoices.length()").value(1))
                .andExpect(jsonPath("$.invoices[0].supplierRule").value("DONE"))
                .andExpect(jsonPath("$.invoices[0].status").doesNotExist());
        mvc.perform(delete(url("/skipped-suppliers/" + doneRule)).with(csrf()).cookie(owner))
                .andExpect(status().isNoContent());

        // Zaznaczenie wszystkich wyfiltrowanych: "nie moje" zbiorczo i „Cofnij”.
        String bulk = mvc.perform(post(url("/invoices/bulk")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"NOT_MINE\",\"filter\":{\"kind\":\"INVOICES\",\"status\":\"NEW\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(0));
        mvc.perform(post(url("/invoices/bulk/undo")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"createdMarkIds\":[\"" + JsonPath.read(bulk, "$.createdMarkIds[0]") + "\"]}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(1));
        // Wykluczona faktura zostaje bez zmian; podane id - tylko one.
        mvc.perform(post(url("/invoices/bulk")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"LOADED\",\"filter\":{\"status\":\"NEW\"},\"excludeIds\":[\""
                                + invoiceId + "\"]}"))
                .andExpect(jsonPath("$.count").value(0));
        mvc.perform(post(url("/invoices/bulk")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"LOADED\",\"invoiceIds\":[\"" + invoiceId + "\"]}"))
                .andExpect(jsonPath("$.count").value(1));
        mvc.perform(post(url("/invoices/bulk")).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"RESTORE\",\"invoiceIds\":[\"" + invoiceId + "\"]}"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.deletedMarkIds.length()").value(1));
        mvc.perform(get(url("/invoices")).cookie(owner)).andExpect(jsonPath("$.invoices.length()").value(1));
    }

    @Test
    void correctionShowsCorrectedInvoiceAndItsDeliveryWithLines() throws Exception {
        String correctionId = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                select gen_random_uuid(), ?, 'KOR/1/2026', date '2026-11-02', now(), now(), seller_nip, seller_name,
                    -4, -4.2, -0.2, 'PLN', 'Kor', false, now(), now(), nip
                from ksef_invoices where id = ?::uuid returning id""", String.class,
                SELLER_NIP + "-20261102-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(),
                UUID.fromString(invoiceId));
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(correctionId), correctionXml().getBytes(StandardCharsets.UTF_8));

        // Numery wierszy po kolei (jak Kuchnia Polki): para po GTIN-ie, pozycja bez pary jest bez zmian.
        mvc.perform(get(url("/invoices/" + correctionId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correction.reason").value("Zwrot"))
                .andExpect(jsonPath("$.correction.hasBeforeRows").value(true))
                .andExpect(jsonPath("$.correction.corrected[0].number").value("FV/77/2026"))
                .andExpect(jsonPath("$.lines.length()").value(4))
                .andExpect(jsonPath("$.lines[0].beforeQuantity").doesNotExist())
                // Zamiana artykułu pod jednym numerem: masło odchodzi, jogurt dochodzi.
                .andExpect(jsonPath("$.lines[2].ean").value("5900000000043"))
                .andExpect(jsonPath("$.lines[2].quantity").value(0))
                .andExpect(jsonPath("$.lines[2].beforeQuantity").value(3))
                .andExpect(jsonPath("$.lines[2].beforeUnitNet").value(6.0))
                .andExpect(jsonPath("$.lines[3].quantity").value(2))
                .andExpect(jsonPath("$.lines[3].beforeQuantity").value(0))
                .andExpect(jsonPath("$.lines[3].beforeUnitNet").value(3.0))
                .andExpect(jsonPath("$.lines[1].quantity").value(4))
                .andExpect(jsonPath("$.lines[1].beforeQuantity").value(6))
                .andExpect(jsonPath("$.lines[1].beforeUnitNet").value(2.0));
        // Zwykła faktura nie jest korektą.
        mvc.perform(get(url("/invoices/" + invoiceId)).cookie(owner))
                .andExpect(jsonPath("$.correction").doesNotExist());

        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 1, 1, 1, 0, 0) returning id""", String.class, storeId);
        String bon = correctionDocument("PZ", "1050000", "FV/77/2026", "16.00", documentImport);
        // Mięso i towar lokalny: linia pod ITM8 99…, artykuł z kartoteki idzie po EAN-ie.
        correctionLine(bon, "0000099000001", "05900000000012", "8", "2.00", "16.00");
        String other = correctionDocument("PZ", "1060000", "FV/INNA", "10.00", documentImport);
        correctionLine(other, "0000099000002", "5900000000050", "5", "2.00", "10.00");
        String earlier = correctionDocument("PK", "PK1", null, "-4.00", documentImport);
        correctionLine(earlier, "0000099000001", "05900000000012", "-2", "2.00", "-4.00");
        String thisOne = correctionDocument("WZ", "WZ1", null, "-2.00", documentImport);
        correctionLine(thisOne, "0000099000001", "05900000000012", "-1", "2.00", "-2.00");
        for (String correction : new String[] {earlier, thisOne}) {
            jdbc.update("""
                    insert into delivery_corrections (id, delivery_id, correction_id, linked_at)
                    values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", UUID.fromString(bon),
                    UUID.fromString(correction));
        }
        jdbc.update("""
                insert into document_ksef_invoices (id, document_id, invoice_id, linked_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", UUID.fromString(thisOne),
                UUID.fromString(correctionId));

        // Bon faktury korygowanej sam, inny dopiero z wyszukiwarki, także po numerze spoza dostawcy.
        mvc.perform(get(url("/invoices/" + correctionId + "/correction-deliveries")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(bon))
                .andExpect(jsonPath("$[0].number").value("1050000"))
                .andExpect(jsonPath("$[0].matched").value(true));
        mvc.perform(get(url("/invoices/" + correctionId + "/correction-deliveries?query=1060000")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].id").value(other))
                .andExpect(jsonPath("$[1].matched").value(false));

        // Wcześniejsza korekta zmniejsza bon, a korekta z tą fakturą nie: to ją właśnie wprowadzamy.
        mvc.perform(get(url("/invoices/" + correctionId + "/correction-deliveries/" + bon + "/lines")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].ean").value("05900000000012"))
                .andExpect(jsonPath("$[0].quantity").value(6))
                .andExpect(jsonPath("$[0].purchasePrice").value(2.0))
                .andExpect(jsonPath("$[0].articleItm8").value("0000000000101"))
                .andExpect(jsonPath("$[0].articleEan").value("5900000000012"));

        // Bon otwierany z raportu: wszystkie korekty odjęte i faktura korekty przypiętej do bonu.
        mvc.perform(get(url("/deliveries/" + bon)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value("1050000"))
                .andExpect(jsonPath("$.supplierDocumentNumber").value("FV/77/2026"))
                .andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.lines[0].quantity").value(5))
                .andExpect(jsonPath("$.lines[0].articleEan").value("5900000000012"))
                .andExpect(jsonPath("$.invoices[?(@.id == '" + correctionId + "')]").exists());
        mvc.perform(get(url("/deliveries/" + thisOne)).cookie(owner)).andExpect(status().isNotFound());

        // Korekta do zera zwykłej faktury (np. błędne podsumowanie w KSeF): faktura koryguje samą siebie, więc jej bon.
        mvc.perform(get(url("/invoices/" + invoiceId + "/correction-deliveries")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(bon))
                .andExpect(jsonPath("$[0].matched").value(true));
        mvc.perform(get(url("/invoices/" + invoiceId + "/correction-deliveries/" + bon + "/lines")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].quantity").value(5));

        // Bez bonu faktury korygowanej: podpowiedzi z okolic jej daty, najpierw bon z ilościami jak na fakturze przed
        // korektą (mleko 6, masło 3), dalej bony z samymi artykułami korekty.
        jdbc.update("update documents set supplier_document_number = null where id = ?::uuid", UUID.fromString(bon));
        String sameQuantities = correctionDocument("PZ", "1070000", null, "30.00", documentImport);
        correctionLine(sameQuantities, "0000099000001", "05900000000012", "6", "2.00", "12.00");
        correctionLine(sameQuantities, "0000099000003", "5900000000043", "3", "6.00", "18.00");
        mvc.perform(get(url("/invoices/" + correctionId + "/correction-deliveries")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(sameQuantities))
                .andExpect(jsonPath("$[0].matched").value(false))
                .andExpect(jsonPath("$[0].suggested").value(true))
                .andExpect(jsonPath("$[0].commonArticles").value(2))
                .andExpect(jsonPath("$[0].quantityMatches").value(2))
                .andExpect(jsonPath("$[0].quantityArticles").value(2))
                .andExpect(jsonPath("$[?(@.id == '" + bon + "')].quantityMatches").value(0));
    }

    @Test
    void correctionGoesToStoreComputerOnlyWhenEverythingMatches() throws Exception {
        String correctionId = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                select gen_random_uuid(), ?, 'KOR/2/2026', date '2026-11-02', now(), now(), seller_nip, seller_name,
                    -4, -4.2, -0.2, 'PLN', 'Kor', false, now(), now(), nip
                from ksef_invoices where id = ?::uuid returning id""", String.class,
                SELLER_NIP + "-20261102-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(),
                UUID.fromString(invoiceId));
        String xml = correctionXml()
                .replaceAll("(?s)<FaWiersz><NrWierszaFa>1</NrWierszaFa>.*?</FaWiersz>", "")
                .replaceAll("(?s)<FaWiersz><NrWierszaFa>4</NrWierszaFa>.*?</FaWiersz>", "");
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(correctionId), xml.getBytes(StandardCharsets.UTF_8));
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 1, 1, 1, 0, 0) returning id""", String.class, storeId);
        String bon = correctionDocument("PZ", "1050000", "FV/77/2026", "12.00", documentImport);
        correctionLine(bon, "0000000000101", "5900000000012", "6", "2.00", "12.00");

        // Korekta czeka na wczytanie, ale tylko pobrana po włączeniu automatu (faktury korygowane odczytuje tło).
        correctedInvoices.read(jdbc.queryForObject("select nip from ksef_connections where store_id = ?::uuid",
                String.class, storeId));
        assertThat(correctionMacros.candidates(UUID.fromString(storeId), java.time.Instant.now().minusSeconds(600)))
                .contains(UUID.fromString(correctionId));
        assertThat(correctionMacros.candidates(UUID.fromString(storeId), java.time.Instant.now().plusSeconds(60)))
                .doesNotContain(UUID.fromString(correctionId));

        // Bon faktury korygowanej z ilością jak na fakturze przed korektą: mleko 6 → 4, kod ITM8 z bonu.
        assertThat(correctionMacros.prepare(UUID.fromString(storeId), UUID.fromString(correctionId)))
                .hasValueSatisfying(prepared -> {
                    assertThat(prepared.protocolType()).isEqualTo("8");
                    assertThat(prepared.invoiceNumber()).isEqualTo("KOR/2/2026");
                    assertThat(prepared.items()).singleElement().satisfies(item -> {
                        assertThat(item.bonNumber()).isEqualTo("1050000");
                        assertThat(item.code()).isEqualTo("0000000000101");
                        assertThat(item.quantity()).isEqualByComparingTo("4");
                        assertThat(item.price()).isEqualByComparingTo("2");
                        assertThat(item.waitForPrice()).isTrue();
                    });
                });

        // Na bonie inna ilość niż na fakturze przed korektą: automat zostawia korektę człowiekowi.
        jdbc.update("update document_lines set quantity = 7, purchase_value = 14 where document_id = ?::uuid",
                UUID.fromString(bon));
        assertThat(correctionMacros.prepare(UUID.fromString(storeId), UUID.fromString(correctionId))).isEmpty();

        // Z okna makra korekty: bez pytania przed zakończeniem, z wydrukiem wybranym przed zleceniem.
        String macroUrl = "/api/stores/" + storeId + "/agent-macros/correction";
        String body = """
                {"invoiceId":"%s","protocolType":"8","print":%s,"confirmed":%s,
                 "items":[{"bonNumber":"1050000","code":"0000000000101","quantity":4,"price":2.0,"waitForPrice":true}]}""";
        mvc.perform(post(macroUrl).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(correctionId, true, false)))
                .andExpect(status().isBadRequest());
        mvc.perform(post(macroUrl).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(correctionId, true, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("CORRECTION"))
                .andExpect(jsonPath("$.title").value("Korekta bonu 1050000 (1 poz.)"))
                .andExpect(jsonPath("$.reference").value(correctionId));
        String macro = jdbc.queryForObject("select macro from agent_macro_jobs where reference = ?", String.class,
                correctionId);
        assertThat(macro).doesNotContain("ASK|").contains("PDFPRINTALL|ahk_class AcrobatSDIWindow|20000")
                .contains("WEBKEY|Mercalys|txtZ6_CodeArticle_TxtBox|^a0000000000101{Enter}");
        // Wczytana do tabeli: automat jej nie bierze.
        mvc.perform(post(url("/invoices/" + correctionId + "/marks")).with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"LOADED\"}"))
                .andExpect(status().isOk());
        assertThat(correctionMacros.candidates(UUID.fromString(storeId), java.time.Instant.now().minusSeconds(600)))
                .doesNotContain(UUID.fromString(correctionId));
        // Ta sama korekta drugi raz, póki pierwsza czeka: odmowa.
        mvc.perform(post(macroUrl).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(correctionId, false, true)))
                .andExpect(status().isConflict());
        // Kod, którego makro nie wpisze (separator pól makra).
        mvc.perform(post(macroUrl).with(csrf()).cookie(owner).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(correctionId, false, true).replace("\"1050000\"", "\"1|WINOPEN\"")
                                .replace("\"%s\"".formatted(correctionId), "null")))
                .andExpect(status().isBadRequest());
    }

    private String correctionDocument(String type, String number, String invoiceNumber, String value,
            String importId) {
        return jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, supplier_document_number, first_import_id, last_import_id)
                values (?::uuid, ?, ?, timestamp '2026-10-20', 1, ?::numeric, 0, ?, ?::uuid, ?::uuid)
                returning id::text""", String.class, storeId, type, number, value, invoiceNumber, importId, importId);
    }

    private void correctionLine(String documentId, String itm8, String ean, String quantity, String price,
            String value) {
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, name, quantity, purchase_price,
                    purchase_value)
                values (?::uuid, 1, ?, ?, 'POZYCJA', ?::numeric, ?::numeric, ?::numeric)""",
                UUID.fromString(documentId), itm8, ean, quantity, price, value);
    }

    private static String correctionXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)" wersjaSchemy="1-0E">FA</KodFormularza></Naglowek>
                  <Podmiot1><DaneIdentyfikacyjne><NIP>1111111111</NIP><Nazwa>SERY I CHIPSY SA</Nazwa>
                    </DaneIdentyfikacyjne></Podmiot1>
                  <Podmiot2><DaneIdentyfikacyjne><NIP>5265877635</NIP><Nazwa>TRYTOMA</Nazwa></DaneIdentyfikacyjne>
                    </Podmiot2>
                  <Fa>
                    <KodWaluty>PLN</KodWaluty><P_1>2026-11-02</P_1><P_2>KOR/1/2026</P_2><P_15>-4.20</P_15>
                    <RodzajFaktury>KOR</RodzajFaktury><PrzyczynaKorekty>Zwrot</PrzyczynaKorekty>
                    <DaneFaKorygowanej><DataWystFaKorygowanej>2026-10-20</DataWystFaKorygowanej>
                      <NrFaKorygowanej>FV/77/2026</NrFaKorygowanej><NrKSeF>1</NrKSeF>
                      <NrKSeFFaKorygowanej>1111111111-20261020-AAAAAAAAAAAA-AA</NrKSeFFaKorygowanej>
                    </DaneFaKorygowanej>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>Kefir 400g</P_7><GTIN>5900000000050</GTIN>
                      <P_8A>szt.</P_8A><P_8B>5</P_8B><P_9A>2.00</P_9A><P_11>10.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>Mleko 3,2%% 1 l</P_7><GTIN>5900000000012</GTIN>
                      <P_8A>szt.</P_8A><P_8B>6</P_8B><P_9A>2.00</P_9A><P_11>12.00</P_11><P_12>5</P_12>
                      <StanPrzed>1</StanPrzed></FaWiersz>
                    <FaWiersz><NrWierszaFa>3</NrWierszaFa><P_7>Mleko 3,2%% 1 l</P_7><GTIN>5900000000012</GTIN>
                      <P_8A>szt.</P_8A><P_8B>4</P_8B><P_9A>2.00</P_9A><P_11>8.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>Masło ekstra 200g</P_7><GTIN>5900000000043</GTIN>
                      <P_8A>szt.</P_8A><P_8B>3</P_8B><P_9A>6.00</P_9A><P_11>18.00</P_11><P_12>5</P_12>
                      <StanPrzed>1</StanPrzed></FaWiersz>
                    <FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>Jogurt naturalny 400g</P_7><GTIN>5900000000029</GTIN>
                      <P_8A>szt.</P_8A><P_8B>2</P_8B><P_9A>3.00</P_9A><P_11>6.00</P_11><P_12>5</P_12></FaWiersz>
                  </Fa>
                </Faktura>""".formatted();
    }

    private ResultActions mark(String kind) throws Exception {
        return mvc.perform(post(url("/invoices/" + invoiceId + "/marks")).with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"" + kind + "\"}"))
                .andExpect(status().isOk());
    }

    private ResultActions suggest(Cookie user, String json) throws Exception {
        return mvc.perform(post(url("/suggestions")).cookie(user).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String invoiceXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/">
                  <Naglowek><KodFormularza kodSystemowy="FA (3)" wersjaSchemy="1-0E">FA</KodFormularza></Naglowek>
                  <Podmiot1><DaneIdentyfikacyjne><NIP>1111111111</NIP><Nazwa>SERY I CHIPSY SA</Nazwa>
                    </DaneIdentyfikacyjne></Podmiot1>
                  <Podmiot2><DaneIdentyfikacyjne><NIP>5265877635</NIP><Nazwa>TRYTOMA</Nazwa></DaneIdentyfikacyjne>
                    </Podmiot2>
                  <Fa>
                    <KodWaluty>PLN</KodWaluty><P_1>2026-10-30</P_1><P_2>FV/77/2026</P_2><P_15>110.00</P_15>
                    <RodzajFaktury>VAT</RodzajFaktury>
                    <DodatkowyOpis><NrWiersza>8</NrWiersza><Klucz>EAN</Klucz><Wartosc>5900000000050</Wartosc>
                      </DodatkowyOpis>
                    <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>Mleko 3,2%% 1 l</P_7><GTIN>05900000000012</GTIN>
                      <P_8A>szt.</P_8A><P_8B>10</P_8B><P_9A>2.00</P_9A><P_11>20.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>Jogurt naturalny 400g</P_7><GTIN>5900000000029</GTIN>
                      <P_8A>szt.</P_8A><P_8B>6</P_8B><P_9A>3.00</P_9A><P_11>18.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>3</NrWierszaFa><P_7>Ser Liliput 350g /12/</P_7><GTIN>%s</GTIN>
                      <P_8A>szt.</P_8A><P_8B>12</P_8B><P_9A>9.00</P_9A><P_11>108.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>Chipsy paprykowe 150g/12</P_7><GTIN>%s</GTIN>
                      <P_8A>op.</P_8A><P_8B>1</P_8B><P_9A>30.00</P_9A><P_11>30.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>4</NrWierszaFa><P_7>Chipsy paprykowe 150g/12</P_7><GTIN>%s</GTIN>
                      <P_8A>op.</P_8A><P_8B>2</P_8B><P_9A>30.00</P_9A><P_11>60.00</P_11><P_12>5</P_12>
                      <StanPrzed>1</StanPrzed></FaWiersz>
                    <FaWiersz><NrWierszaFa>5</NrWierszaFa><P_7>Wisła Pianka Pasek Pom pon magic 30g/30</P_7>
                      <GTIN>%s</GTIN><P_8A>szt.</P_8A><P_8B>30</P_8B><P_9A>0.80</P_9A><P_11>24.00</P_11>
                      <P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>6</NrWierszaFa><P_7>Transport</P_7><Indeks>12345678</Indeks>
                      <P_8A>usł.</P_8A><P_8B>1</P_8B><P_9A>10.00</P_9A><P_11>10.00</P_11><P_12>23</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>7</NrWierszaFa><P_7>Masło ekstra 200g</P_7><Indeks>5900000000043</Indeks>
                      <P_8A>szt.</P_8A><P_8B>10</P_8B><P_9A>6.00</P_9A><P_11>60.00</P_11><P_12>5</P_12></FaWiersz>
                    <FaWiersz><NrWierszaFa>8</NrWierszaFa><P_7>Kefir 400g</P_7><Indeks>KF-400</Indeks>
                      <P_8A>szt.</P_8A><P_8B>10</P_8B><P_9A>3.00</P_9A><P_10>0.50</P_10><P_11>25.00</P_11>
                      <P_12>5</P_12></FaWiersz>
                  </Fa>
                </Faktura>""".formatted(CHEESE_EAN, CHIPS_EAN, CHIPS_EAN, MARSHMALLOW_EAN);
    }

    private String insertProduct(String importId, String itm8, String ean, String name, String brand, String unit,
            String netContent, String salePrice, String nomenclature) {
        return jdbc.queryForObject("""
                insert into products (store_id, itm8, ean, name, brand, unit, net_content, sale_price, cadencier_price,
                    nomenclature, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?, true, ?::uuid, ?::uuid)
                returning id""",
                String.class, storeId, itm8, ean, name, brand, unit, netContent, salePrice, salePrice, nomenclature,
                importId, importId);
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/data-entry" + path;
    }

    @Test
    void priceMarkdownsQueueLabelsUntilTheFileIsSaved() throws Exception {
        String markdowns = "/api/stores/" + storeId + "/price-markdowns";
        String milk = "\"itm8\":\"0000000000101\",\"newPrice\":2.49,\"validFrom\":\"2026-11-10\"";
        mvc.perform(post(markdowns).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{" + milk + ",\"validTo\":\"2026-11-09\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(markdowns).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"9999999999999\",\"newPrice\":2.49,\"validFrom\":\"2026-11-10\","
                                + "\"validTo\":\"2026-11-11\"}"))
                .andExpect(status().isNotFound());

        // Dwie przeceny tego samego artykułu: na liście obie, w pliku jedna cenówka.
        mvc.perform(post(markdowns).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{" + milk + ",\"validTo\":\"2026-11-12\"}"))
                .andExpect(status().isOk());
        String created = mvc.perform(post(markdowns).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{" + milk + ",\"validTo\":\"2026-11-13\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].ean").value("5900000000012"))
                .andExpect(jsonPath("$[0].regularPrice").value(3.49))
                .andExpect(jsonPath("$[0].newPrice").value(2.49))
                .andExpect(jsonPath("$[0].labelsGeneratedAt").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(created, "$[*].id");
        String body = "{\"ids\":[\"" + String.join("\",\"", ids) + "\"]}";

        // Lista należy do osoby w sklepie: ktoś inny w tym samym sklepie jej nie widzi ani nie usuwa.
        Cookie colleague = employee("{\"DATA_ENTRY\":\"VIEW\"}", storeId);
        mvc.perform(get(markdowns).cookie(colleague))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(markdowns + "/delete").cookie(colleague).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(post(markdowns + "/labels-file").cookie(colleague).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(get(markdowns).cookie(owner))
                .andExpect(jsonPath("$.length()").value(2));

        mvc.perform(post(markdowns + "/labels-file").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("_PROPROFOR67_")))
                .andExpect(content().bytes("59000000000120001\r\n".getBytes(StandardCharsets.US_ASCII)));
        // Sam plik nic nie oznacza: dopiero zapis na dysku.
        mvc.perform(get(markdowns).cookie(owner))
                .andExpect(jsonPath("$[0].labelsGeneratedAt").doesNotExist());
        mvc.perform(post(markdowns + "/labels-generated").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].labelsGeneratedAt").exists());

        mvc.perform(post(markdowns + "/delete").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(markdowns + "/labels-file").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post(markdowns + "/restore").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void priceControlFileQueuesPriceChangeLabels() throws Exception {
        jdbc.update("""
                insert into suppliers (store_id, code, keyword, name, nip)
                values (?::uuid, '98', 'GOBARTO', 'GOBARTO S.A.', '6991781489')""", storeId);
        String markdowns = "/api/stores/" + storeId + "/price-markdowns";
        // Artykuł z kartoteki trafia na listę cenówek jako zmiana ceny; kod spoza kartoteki nie.
        mvc.perform(post(url("/export/price-control")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sellerNip":"6991781489","rows":[
                                 {"ean":"5900000000012","salePrice":3.99},{"ean":"5904634010327","salePrice":4.99}]}"""))
                .andExpect(status().isOk());
        // Druga zmiana tego samego artykułu, zanim powstała cenówka: zostaje tylko nowsza cena.
        mvc.perform(post(url("/export/price-control")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sellerNip\":\"6991781489\",\"rows\":[{\"ean\":\"5900000000012\",\"salePrice\":4.19}]}"))
                .andExpect(status().isOk());
        String list = mvc.perform(get(markdowns).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].kind").value("PRICE_CHANGE"))
                .andExpect(jsonPath("$[0].ean").value("5900000000012"))
                .andExpect(jsonPath("$[0].regularPrice").value(3.49))
                .andExpect(jsonPath("$[0].newPrice").value(4.19))
                .andExpect(jsonPath("$[0].validTo").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String changeId = JsonPath.read(list, "$[0].id");

        // Zmiany cen mają białą cenówkę.
        mvc.perform(post(markdowns + "/labels-file").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[\"" + changeId + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("_BIALFOR67_")))
                .andExpect(content().bytes("59000000000120001\r\n".getBytes(StandardCharsets.US_ASCII)));
        // Liczba cenówek przy wpisie i własna nazwa w miejscu formatu (same litery i cyfry).
        mvc.perform(post(markdowns + "/labels-file").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"id\":\"" + changeId + "\",\"count\":4}],\"name\":\"MOJE_CEN 1\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("_MOJECEN1_")))
                .andExpect(content().bytes("59000000000120004\r\n".getBytes(StandardCharsets.US_ASCII)));

        // Przecena i zmiana ceny razem: różne cenówki, więc osobne pliki.
        String both = mvc.perform(post(markdowns).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"0000000000101\",\"newPrice\":2.49,\"validFrom\":\"2026-11-10\","
                                + "\"validTo\":\"2026-11-12\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(both, "$[*].id");
        mvc.perform(post(markdowns + "/labels-file").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"" + String.join("\",\"", ids) + "\"]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void priceMarkdownBatchAddsAllArticlesOrNone() throws Exception {
        String batch = "/api/stores/" + storeId + "/price-markdowns/batch";
        String milk = "{\"itm8\":\"0000000000101\",\"newPrice\":2.49,\"validFrom\":\"2026-11-10\","
                + "\"validTo\":\"2026-11-20\"}";
        String unknown = "{\"itm8\":\"9999999999999\",\"newPrice\":1.99,\"validFrom\":\"2026-11-10\","
                + "\"validTo\":\"2026-11-15\"}";
        // Nieznany artykuł wycofuje całość.
        mvc.perform(post(batch).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[" + milk + "," + unknown + "]}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/stores/" + storeId + "/price-markdowns").cookie(owner))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(batch).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post(batch).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[" + milk + "," + milk.replace("2026-11-20", "2026-11-25") + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].ean").value("5900000000012"))
                .andExpect(jsonPath("$[0].newPrice").value(2.49));
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    /** Pracownik z rolą o podanych uprawnieniach, przypisany do sklepu. */
    private Cookie employee(String permissions, String store) throws Exception {
        String roleJson = "{\"id\":\"" + TestRanks.role(jdbc, permissions) + "\"}";
        String username = "de" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), JsonPath.read(roleJson, "$.id"));
        TestRanks.join(jdbc, userId, store);
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
