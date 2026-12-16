package com.intermanage.backend;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.ksef.service.KsefInvoiceItemTextService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Ustawianie promocji: cena zwykła mimo trwającej promocji i ostatnia cena zakupu z przyjęć PZ. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PromotionSetupIntegrationTests {

    private static final String ITM8 = "0000000000001";
    private static final String EAN = "5900000000001";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    KsefInvoiceItemTextService itemTexts;

    private Cookie owner;
    private String store;
    private String productImport;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        store = createStore();
        productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'baza.xlsx', 1, 1, 0, 0, 0) returning id""",
                String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, brand, unit, net_content, purchase_price, sale_price,
                    vat_code, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, 'KAWA 250G', 'MARKA', 'szt.', 1, 9.00, 19.99, 1, true, ?::uuid, ?::uuid)""",
                store, ITM8, EAN, productImport, productImport);
    }

    @Test
    void usesCatalogWithoutDeliveries() throws Exception {
        articles(EAN)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].code").value(EAN))
                .andExpect(jsonPath("$[0].itm8").value(ITM8))
                .andExpect(jsonPath("$[0].ean").value(EAN))
                .andExpect(jsonPath("$[0].vatPercent").value(23))
                .andExpect(jsonPath("$[0].regularPrice").value(19.99))
                .andExpect(jsonPath("$[0].lastPurchasePrice").value(9.0))
                .andExpect(jsonPath("$[0].lastPurchaseDate").value(nullValue()));
    }

    @Test
    void findsArticleByItm8AndSkipsUnknownCodes() throws Exception {
        mvc.perform(get("/api/stores/" + store + "/promotion-setup/articles?code=1&code=5909999999999").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].code").value("1"))
                .andExpect(jsonPath("$[0].ean").value(EAN));
    }

    @Test
    void takesPriceFromLastDeliveryWithValue() throws Exception {
        delivery("100", "2026-10-01", "20", "160.00");
        delivery("200", "2026-10-10", "10", "95.00");
        // Gratis: wartość 0 nie jest ceną zakupu.
        delivery("300", "2026-10-20", "2", "0");

        articles(EAN)
                .andExpect(jsonPath("$[0].lastPurchasePrice").value(9.5))
                .andExpect(jsonPath("$[0].lastPurchaseDate").value("2026-10-10"));
    }

    @Test
    void regularPriceIgnoresPromotionFromList() throws Exception {
        LocalDate today = LocalDate.now();
        jdbc.update("update products set sale_price = 12.99 where store_id = ?::uuid", store);
        String importId = jdbc.queryForObject("""
                insert into promotion_imports (store_id, file_name, report_generated_at, end_from, end_to, total_rows)
                values (?::uuid, 'Taryfy.pdf', now(), ?, ?, 1) returning id""", String.class, store, today,
                today.plusDays(30));
        jdbc.update("""
                insert into promotions (store_id, itm8, name, start_date, end_date, regular_sale_price, promo_price,
                    margin_percent, first_import_id, last_import_id)
                values (?::uuid, ?, 'KAWA', ?, ?, 19.99, 12.99, 10, ?::uuid, ?::uuid)""",
                store, ITM8, today.minusDays(1), today.plusDays(5), importId, importId);

        articles(EAN).andExpect(jsonPath("$[0].regularPrice").value(19.99));
    }

    @Test
    void regularPriceIgnoresPromotionFromTill() throws Exception {
        LocalDate today = LocalDate.now();
        jdbc.update("update products set sale_price = 12.99 where store_id = ?::uuid", store);
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, ?, ?, ?, 12.99, 18.99, now())""", store, ITM8, today.minusDays(1), today.plusDays(5));

        articles(EAN).andExpect(jsonPath("$[0].regularPrice").value(18.99));
    }

    @Test
    void findsInvoiceByProductSupplierAndAmountAndListsItsArticles() throws Exception {
        mvc.perform(get(invoices("")).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.connected").value(false));
        String nip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("""
                insert into ksef_connections (store_id, nip, certificate_pem, private_key_pem, password_encrypted,
                    certificate_subject, certificate_valid_to, updated_at)
                values (?::uuid, ?, 'x', 'x', 'x', 'TEST', now() + interval '1 year', now())""", store, nip);
        String coffee = invoice(nip, "FV/1/2026", "PALARNIA ŁÓDŹ", "1234.56", """
                <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>Kawa mielona żółta 250g</P_7><GTIN>%s</GTIN>
                  <P_8A>szt.</P_8A><P_8B>10</P_8B><P_9A>7.00</P_9A><P_11>70.00</P_11><P_12>23</P_12></FaWiersz>
                <FaWiersz><NrWierszaFa>2</NrWierszaFa><P_7>Kawa mielona żółta 250g</P_7><GTIN>%s</GTIN>
                  <P_8A>szt.</P_8A><P_8B>30</P_8B><P_9A>8.00</P_9A><P_11>240.00</P_11><P_12>23</P_12></FaWiersz>
                <FaWiersz><NrWierszaFa>3</NrWierszaFa><P_7>Transport</P_7>
                  <P_8A>usł.</P_8A><P_8B>1</P_8B><P_9A>10.00</P_9A><P_11>10.00</P_11><P_12>23</P_12></FaWiersz>"""
                .formatted(EAN, EAN));
        String tea = invoice(nip, "FV/2/2026", "HERBACIARNIA", "50.00", """
                <FaWiersz><NrWierszaFa>1</NrWierszaFa><P_7>Herbata czarna</P_7><Indeks>HC-1</Indeks>
                  <P_8A>szt.</P_8A><P_8B>1</P_8B><P_9A>50.00</P_9A><P_11>50.00</P_11><P_12>23</P_12></FaWiersz>""");
        // Znacznik z wprowadzania danych nie chowa faktury.
        jdbc.update("""
                insert into data_entry_invoice_marks (id, store_id, invoice_id, kind, created_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, 'LOADED', now())""", store, coffee);
        itemTexts.fillMissing();

        mvc.perform(get(invoices("")).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.connected").value(true))
                .andExpect(jsonPath("$.more").value(false))
                .andExpect(jsonPath("$.invoices", hasSize(2)));
        // Produkt (bez polskich znaków), kod z faktury, dostawca, kwota przepisana z faktury i produkt z dostawcą.
        for (String query : new String[] {"zolta kawa", EAN, "palarnia", "1 234,56 zł", "1234", "kawa lodz"}) {
            mvc.perform(get("/api/stores/" + store + "/promotion-setup/invoices").param("query", query).cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.invoices", hasSize(1)))
                    .andExpect(jsonPath("$.invoices[0].id").value(coffee));
        }
        mvc.perform(get(invoices("kawa")).cookie(owner))
                .andExpect(jsonPath("$.invoices[0].matchedItems", hasSize(1)))
                .andExpect(jsonPath("$.invoices[0].matchedItems[0]").value("Kawa mielona żółta 250g"));
        mvc.perform(get(invoices("hc-1")).cookie(owner))
                .andExpect(jsonPath("$.invoices[0].id").value(tea));
        // Cztery cyfry to kwota, a nie fragment EAN-u.
        mvc.perform(get(invoices("5900")).cookie(owner)).andExpect(jsonPath("$.invoices", hasSize(0)));

        // Średnia bez przyjęcia tej faktury, gratisu i dostaw sprzed roku.
        LocalDate today = LocalDate.now();
        delivery("100", today.minusDays(40).toString(), "10", "100.00");
        delivery("200", today.minusDays(20).toString(), "30", "240.00");
        delivery("300", today.minusDays(10).toString(), "5", "0");
        delivery("400", today.minusMonths(13).toString(), "10", "10.00");
        delivery("500", today.toString(), "40", "40.00");
        jdbc.update("update documents set supplier_document_number = 'fv/1/2026' where store_id = ?::uuid and number = '500'",
                store);
        mvc.perform(get("/api/stores/" + store + "/promotion-setup/invoices/" + coffee).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].code").value(EAN))
                .andExpect(jsonPath("$[0].name").value("KAWA 250G"))
                .andExpect(jsonPath("$[0].brand").value("MARKA"))
                .andExpect(jsonPath("$[0].quantity").value(40))
                .andExpect(jsonPath("$[0].price").value(7.75))
                .andExpect(jsonPath("$[0].packSize").value(1))
                .andExpect(jsonPath("$[0].averagePrice").value(8.5))
                .andExpect(jsonPath("$[0].deliveries").value(2))
                .andExpect(jsonPath("$[1].code").value(nullValue()))
                .andExpect(jsonPath("$[1].name").value("Transport"));
    }

    @Test
    void splitsCartonPriceByLastDelivery() throws Exception {
        delivery("100", LocalDate.now().minusDays(3).toString(), "24", "48.00");
        mvc.perform(post("/api/stores/" + store + "/promotion-setup/piece-prices").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items": [
                                  {"code": "karton", "itm8": "%1$s", "unit": "karton", "name": "Kawa /12/", "price": 25.2},
                                  {"code": "sztuka", "itm8": "%1$s", "unit": "szt.", "name": "Kawa /12/", "price": 25.2},
                                  {"code": "opak", "itm8": "%1$s", "unit": "op.", "name": "Kawa /12/", "price": 2.1},
                                  {"code": "nieznane", "itm8": "%1$s", "unit": "disp.", "name": "Kawa", "price": 5}
                                ]}""".formatted(ITM8)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].price").value(2.1))
                .andExpect(jsonPath("$[0].packSize").value(12))
                .andExpect(jsonPath("$[1].price").value(25.2))
                .andExpect(jsonPath("$[1].packSize").value(1))
                .andExpect(jsonPath("$[2].packSize").value(1))
                .andExpect(jsonPath("$[3].price").value(5))
                .andExpect(jsonPath("$[3].packSize").value(nullValue()));
    }

    private String invoices(String query) {
        return "/api/stores/" + store + "/promotion-setup/invoices?query=" + query;
    }

    private String invoice(String nip, String number, String seller, String net, String lines) {
        String id = jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, ?, current_date, now(), now(), '1111111111', ?, ?::numeric,
                    ?::numeric, 0, 'PLN', 'Vat', false, now(), now(), ?) returning id""", String.class,
                "1111111111-" + UUID.randomUUID().toString().substring(0, 18), number, seller, net, net, nip);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <Faktura xmlns="http://crd.gov.pl/wzor/2025/06/25/13775/"><Fa><KodWaluty>PLN</KodWaluty>
                <RodzajFaktury>VAT</RodzajFaktury>""" + lines + "</Fa></Faktura>";
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                UUID.fromString(id), xml.getBytes(StandardCharsets.UTF_8));
        return id;
    }

    private org.springframework.test.web.servlet.ResultActions articles(String code) throws Exception {
        return mvc.perform(get("/api/stores/" + store + "/promotion-setup/articles?code=" + code).cookie(owner))
                .andExpect(status().isOk());
    }

    private void delivery(String number, String date, String quantity, String value) {
        String importId = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'dok.xlsx', 1, 1, 1, 0, 0) returning id""",
                String.class, store);
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', ?, ?::timestamp, 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                String.class, store, number, date, importId, importId);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, name, quantity, purchase_value)
                values (?::uuid, 1, ?, ?, 'KAWA 250G', ?::numeric, ?::numeric)""",
                document, ITM8, EAN, quantity, value);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String response = mvc.perform(post("/api/settings/stores").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }
}
