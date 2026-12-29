package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Zwrot do dostawcy z listy kolektora (dostawca z ostatnich dostaw, korekta podpięta automatycznie po artykułach) oraz
 * inwentaryzacja i zamówienie z kolektora w historii (na później, plik z historii, wgranie).
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class SupplierReturnIntegrationTests {

    private static final String BEER = "0000001234567";
    private static final String BUTTER = "0000006893790";
    private static final String BEER_EAN = "5903538901205";
    private static final String BUTTER_EAN = "5900000000001";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private Cookie owner;
    private String storeId;
    private String importId;
    private String listId;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep zwrotów\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String report = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', now(), 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        product(BEER, BEER_EAN, "PIWO LOMZA 4X0,5L", report);
        product(BUTTER, BUTTER_EAN, "MASLO EXTRA 200G", report);
        jdbc.update("insert into suppliers (store_id, code, keyword, name) values (?::uuid, '50', 'LOMZA', 'BROWAR')",
                storeId);
        importId = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', 3, 3, 3, 0, 0) returning id""", String.class, storeId);

        String key = newCollector();
        listId = UUID.randomUUID().toString();
        String lines = BEER + "\t" + BEER_EAN + "\t" + BEER_EAN + "\tPIWO LOMZA 4X0,5L\tLOMZA\t3\t3\t1\n"
                + BUTTER + "\t" + BUTTER_EAN + "\t" + BUTTER_EAN + "\tMASLO EXTRA 200G\t\t1.5\t1.5\t2\n";
        mvc.perform(post("/api/collector/lists").header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("id=" + listId + "&started=20261125081500&lines="
                                + URLEncoder.encode(lines, StandardCharsets.UTF_8)))
                .andExpect(status().isOk());
    }

    @Test
    void returnFromCollectorFindsSupplierAndAttachesCorrectionByArticles() throws Exception {
        LocalDate today = LocalDate.now();
        String delivery = document("PZ", "999300", today.minusDays(10), "120.00");
        line(delivery, 1, BEER, BEER_EAN, "10", "100.00");
        line(delivery, 2, BUTTER, BUTTER_EAN, "4", "20.00");
        String correction = document("WZ", "WZ0001", today, "-30.00");
        line(correction, 1, BEER, BEER_EAN, "-3", "-30.00");
        String other = document("WZ", "WZ0002", today, "-5.00");
        line(other, 1, "0000000000999", "5900000000999", "-1", "-5.00");

        String base = "/api/stores/" + storeId + "/supplier-returns";
        String created = mvc.perform(post(base + "/from-collector").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"listIds\":[\"" + listId + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.summary.supplier.code").value("50"))
                .andExpect(jsonPath("$.summary.lineCount").value(2))
                // Korekta z jednym z dwóch artykułów (połowa) i jedyna taka: podpięta sama, ale masła na niej nie ma.
                .andExpect(jsonPath("$.summary.corrections[0].number").value("WZ0001"))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"))
                // Sklep bez KSeF: liczą się bony korekt.
                .andExpect(jsonPath("$.ksefRequired").value(false))
                .andExpect(jsonPath("$.lines[?(@.settled == true)].onNotes").value(3.0))
                .andExpect(jsonPath("$.lines[?(@.settled == false)].missing").value(1.5))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.summary.id");
        assertThat(JsonPath.<java.util.List<Boolean>>read(created, "$.events[*].automatic")).contains(true);
        mvc.perform(get("/api/stores/" + storeId + "/collector-lists").cookie(owner))
                .andExpect(jsonPath("$[0].protocols[0].kind").value("SUPPLIER_RETURN"));

        // Towar przyjechał dwiema dostawami: na drugim bonie tylko masło. Przy kandydatach widać, które artykuły są.
        String butterOnly = document("PZ", "999400", today.minusDays(5), "20.00");
        line(butterOnly, 1, BUTTER, BUTTER_EAN, "4", "20.00");
        String candidates = mvc.perform(get(base + "/" + id + "/candidates").cookie(owner))
                .andExpect(jsonPath("$.deliveries[0].document.bonNumber").value("9993"))
                .andExpect(jsonPath("$.deliveries[0].common").value(2))
                .andExpect(jsonPath("$.deliveries[1].document.bonNumber").value("9994"))
                .andExpect(jsonPath("$.deliveries[1].common").value(1))
                .andExpect(jsonPath("$.deliveries[1].attached").value(false))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        int butterRow = JsonPath.<java.util.List<Integer>>read(candidates, "$.deliveries[1].rows").getFirst();
        assertThat(JsonPath.<String>read(candidates, "$.lines[" + butterRow + "].itm8")).isEqualTo(BUTTER);
        // Przy każdym wspólnym artykule ilość na dokumencie (korekta ze znakiem minus).
        assertThat(JsonPath.<Integer>read(candidates, "$.deliveries[1].amounts[0].row")).isEqualTo(butterRow);
        assertThat(JsonPath.<Number>read(candidates, "$.deliveries[1].amounts[0].quantity").doubleValue())
                .isEqualTo(4.0);
        assertThat(JsonPath.<Number>read(candidates, "$.corrections[0].amounts[0].quantity").doubleValue())
                .isEqualTo(-3.0);
        mvc.perform(post(base + "/" + id + "/documents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + delivery + "\"}"))
                .andExpect(jsonPath("$.summary.deliveries[0].bonNumber").value("9993"));
        mvc.perform(post(base + "/" + id + "/documents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + butterOnly + "\"}"))
                .andExpect(jsonPath("$.summary.deliveries.length()").value(2))
                .andExpect(jsonPath("$.summary.deliveries[1].bonNumber").value("9994"))
                .andExpect(jsonPath("$.matches[?(@.id == '" + butterOnly + "')].rows[0]").value(butterRow));
        mvc.perform(delete(base + "/" + id + "/documents/" + butterOnly).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.summary.deliveries.length()").value(1))
                .andExpect(jsonPath("$.events[-1].detail").value(org.hamcrest.Matchers.startsWith(
                        "Odpięto bon dostawy 9994")));
        // Bon korekty przy jednym zwrocie: drugi zwrot go nie dostanie.
        String second = JsonPath.read(mvc.perform(post(base + "/from-protocols").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"itm8\":\"" + BEER + "\",\"ean\":\"" + BEER_EAN
                                + "\",\"name\":\"PIWO\",\"quantity\":2}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.summary.corrections").isEmpty())
                .andReturn().getResponse().getContentAsString(), "$.summary.id");
        mvc.perform(post(base + "/" + second + "/documents").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + correction + "\"}"))
                .andExpect(status().isConflict());
        mvc.perform(put(base + "/" + second + "/status").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REJECTED\",\"comment\":\"Dostawca nie przyjął\"}"))
                .andExpect(jsonPath("$.summary.status").value("REJECTED"))
                .andExpect(jsonPath("$.events[-1].detail").value("Do zgłoszenia → Odrzucony: Dostawca nie przyjął"));
        mvc.perform(get(base + "/count").cookie(owner)).andExpect(jsonPath("$.open").value(1));
        // Kolejna korekta mieści się w brakującej ilości: podpina się sama i rozlicza resztę.
        String rest = document("WZ", "WZ0003", today, "-15.00");
        line(rest, 1, BUTTER, BUTTER_EAN, "-1.5", "-15.00");
        mvc.perform(get(base).cookie(owner))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].status").value("CORRECTED"))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].corrections.length()").value(2));
        mvc.perform(get(base + "/count").cookie(owner)).andExpect(jsonPath("$.open").value(0));
        byte[] pdf = mvc.perform(get(base + "/" + id + "/pdf").cookie(owner)).andReturn().getResponse()
                .getContentAsByteArray();
        assertThat(pdf).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
        save("zwrot.pdf", pdf);
    }

    @Test
    void returnTakesSeveralKsefCorrections() throws Exception {
        String storeNip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        String sellerNip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("update stores set nip = ? where id = ?::uuid", storeNip, storeId);
        jdbc.update("update suppliers set nip = ? where store_id = ?::uuid", sellerNip, storeId);
        String first = correctionInvoice("KOR/1/2026", sellerNip, storeNip);
        String second = correctionInvoice("KOR/2/2026", sellerNip, storeNip);

        String base = "/api/stores/" + storeId + "/supplier-returns";
        String id = JsonPath.read(mvc.perform(post(base + "/from-protocols").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"itm8\":\"" + BEER + "\",\"ean\":\"" + BEER_EAN
                                + "\",\"name\":\"PIWO\",\"quantity\":2}]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.summary.id");
        mvc.perform(post(base + "/" + id + "/invoices").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + first + "\"}"))
                .andExpect(jsonPath("$.summary.invoices.length()").value(1))
                // Bez XML-a nie wiadomo, ile rozlicza.
                .andExpect(jsonPath("$.matches[0].readable").value(false))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"));
        mvc.perform(post(base + "/" + id + "/invoices").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + second + "\"}"))
                .andExpect(jsonPath("$.summary.invoices.length()").value(2))
                .andExpect(jsonPath("$.summary.invoices[1].invoiceNumber").value("KOR/2/2026"))
                .andExpect(jsonPath("$.matches.length()").value(2));
        mvc.perform(get(base + "/" + id + "/candidates").cookie(owner))
                .andExpect(jsonPath("$.invoices[?(@.attached == true)].invoice.id").value(
                        org.hamcrest.Matchers.containsInAnyOrder(first, second)));
        mvc.perform(delete(base + "/" + id + "/invoices/" + first).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.summary.invoices.length()").value(1))
                .andExpect(jsonPath("$.events[-1].detail").value("Odpięto korektę KOR/1/2026"));

        // Korekta przy jednym zwrocie: drugi zwrot jej nie dostanie.
        String other = JsonPath.read(mvc.perform(post(base + "/from-protocols").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"itm8\":\"" + BUTTER + "\",\"name\":\"MASLO\",\"quantity\":1}]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.summary.id");
        mvc.perform(post(base + "/" + other + "/invoices").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + second + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void ksefCorrectionSettlesByQuantityAndBringsItsDocuments() throws Exception {
        String storeNip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        String sellerNip = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
        jdbc.update("update stores set nip = ? where id = ?::uuid", storeNip, storeId);
        jdbc.update("update suppliers set nip = ? where store_id = ?::uuid", sellerNip, storeId);
        LocalDate today = LocalDate.now();
        String delivery = document("PZ", "999300", today.minusDays(10), "120.00");
        jdbc.update("update documents set supplier_document_number = 'FV/7/2026' where id = ?::uuid", delivery);
        line(delivery, 1, BEER, BEER_EAN, "10", "100.00");
        String note = document("WZ", "WZ0009", today.minusDays(40), "-50.00");
        line(note, 1, BEER, BEER_EAN, "-5", "-50.00");

        // Dostawca powtarza całą fakturę: masła korekta nie zmienia, a pozycja bez kodu to też piwo ze zwrotu.
        String invoice = correctionInvoice("KOR/5/2026", sellerNip, storeNip);
        xml(invoice, row(1, true, BEER_EAN, "PIWO", "10", "10") + row(1, false, BEER_EAN, "PIWO", "5", "10")
                + row(2, false, BUTTER_EAN, "MASLO", "20", "5")
                + row(3, true, null, "PIWO PROMO", "4", "10") + row(3, false, null, "PIWO PROMO", "0", "10"));
        jdbc.update("insert into ksef_invoice_corrected (invoice_id, invoice_number) values (?::uuid, 'FV/7/2026')",
                invoice);
        jdbc.update("""
                insert into document_ksef_invoices (id, document_id, invoice_id, linked_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, now())""", note, invoice);

        String base = "/api/stores/" + storeId + "/supplier-returns";
        String created = mvc.perform(post(base + "/from-protocols").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[{\"itm8\":\"" + BEER + "\",\"ean\":\"" + BEER_EAN
                                + "\",\"name\":\"PIWO\",\"quantity\":10}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.summary.invoices[0].invoiceNumber").value("KOR/5/2026"))
                // Korekta przyniosła swój bon korekty i bon dostawy, której fakturę poprawia.
                .andExpect(jsonPath("$.summary.corrections[0].number").value("WZ0009"))
                .andExpect(jsonPath("$.summary.deliveries[0].bonNumber").value("9993"))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"))
                .andExpect(jsonPath("$.ksefRequired").value(true))
                .andExpect(jsonPath("$.lines[0].credited").value(5))
                .andExpect(jsonPath("$.lines[0].missing").value(5))
                .andExpect(jsonPath("$.matches[?(@.id == '" + invoice + "')].unlinkedPositions").value(1))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.summary.id");
        String lineId = JsonPath.read(created, "$.lines[0].id");

        // Rozliczony przed sprawdzaniem ilości wraca do częściowego, a ustawiony ręcznie zostaje.
        jdbc.update("update supplier_returns set status = 'CORRECTED', recheck = true where id = ?::uuid", id);
        mvc.perform(get(base + "/" + id).cookie(owner)).andExpect(jsonPath("$.summary.status").value("PARTIAL"));
        jdbc.update("update supplier_returns set status = 'CORRECTED', status_automatic = false where id = ?::uuid", id);
        mvc.perform(get(base + "/" + id).cookie(owner)).andExpect(jsonPath("$.summary.status").value("CORRECTED"));
        jdbc.update("update supplier_returns set status = 'PARTIAL', status_automatic = true where id = ?::uuid", id);

        // Odpiętego ręcznie bonu dostawy odczyt nie podpina z powrotem.
        mvc.perform(delete(base + "/" + id + "/documents/" + delivery).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.summary.deliveries.length()").value(0));
        mvc.perform(get(base + "/" + id).cookie(owner)).andExpect(jsonPath("$.summary.deliveries.length()").value(0));

        // Pozycja bez kodu połączona ręcznie: 5 + 4 z 10.
        String positions = base + "/" + id + "/invoices/" + invoice + "/positions";
        mvc.perform(get(positions).cookie(owner))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].lineId").value(lineId))
                .andExpect(jsonPath("$[1].name").value("PIWO PROMO"))
                .andExpect(jsonPath("$[1].quantity").value(4))
                .andExpect(jsonPath("$[1].lineId").isEmpty());
        String link = "{\"key\":\"name:PIWO PROMO\",\"lineId\":\"" + lineId + "\"";
        mvc.perform(put(positions).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(link + "}"))
                .andExpect(jsonPath("$.lines[0].credited").value(9))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"));
        // Zmiana połączenia na ilość wpisaną ręcznie domyka całość.
        mvc.perform(put(positions).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(link + ",\"quantity\":5}"))
                .andExpect(jsonPath("$.lines[0].credited").value(10))
                .andExpect(jsonPath("$.lines[0].settled").value(true))
                .andExpect(jsonPath("$.summary.status").value("CORRECTED"));
        mvc.perform(put(positions).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"name:PIWO PROMO\"}"))
                .andExpect(jsonPath("$.lines[0].credited").value(5))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"));

        // Poprawiona ilość przelicza stan w obie strony.
        String quantity = base + "/" + id + "/lines/" + lineId + "/quantity";
        mvc.perform(put(quantity).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":5}"))
                .andExpect(jsonPath("$.lines[0].originalQuantity").value(10))
                .andExpect(jsonPath("$.summary.status").value("CORRECTED"));
        mvc.perform(put(quantity).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":-1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(quantity).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":0}"))
                .andExpect(jsonPath("$.summary.lineCount").value(0))
                .andExpect(jsonPath("$.lines[0].settled").value(false));
        mvc.perform(put(quantity).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":10}"))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"));

        // Po odpięciu korekty zostaje jej bon korekty, a po odpięciu obu zwrot wraca do stanu sprzed rozliczania.
        mvc.perform(delete(base + "/" + id + "/invoices/" + invoice).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.lines[0].credited").value(0))
                .andExpect(jsonPath("$.lines[0].onNotes").value(5))
                .andExpect(jsonPath("$.summary.status").value("PARTIAL"));
        mvc.perform(delete(base + "/" + id + "/documents/" + note).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.summary.status").value("NEW"));
        mvc.perform(post(base + "/" + id + "/invoices").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + invoice + "\"}"))
                .andExpect(jsonPath("$.summary.invoices.length()").value(1))
                .andExpect(jsonPath("$.summary.corrections.length()").value(0));
    }

    @Test
    void candidatesShowDeliveriesOfEveryArticleAndEveryCodeOfTheSupplier() throws Exception {
        jdbc.update("update suppliers set nip = '5260001246' where store_id = ?::uuid", storeId);
        jdbc.update("""
                insert into suppliers (store_id, code, keyword, name, nip)
                values (?::uuid, '0777', 'LOMZA 2', 'BROWAR 2', '5260001246')""", storeId);
        LocalDate today = LocalDate.now();
        String water = "0000007777777";
        for (int index = 0; index < 18; index++) {
            String common = document("PZ", "88" + (10 + index) + "00", today.minusDays(index + 1), "10.00");
            line(common, 1, BEER, BEER_EAN, "1", "1.00");
            line(common, 2, water, "5907777777770", "1", "1.00");
        }
        String rare = document("PZ", "770000", today.minusDays(90), "10.00");
        line(rare, 1, BUTTER, BUTTER_EAN, "6", "1.00");
        String otherCode = document("PZ", "660000", today.minusDays(120), "10.00");
        line(otherCode, 1, BUTTER, BUTTER_EAN, "6", "1.00");
        jdbc.update("update document_lines set supplier_code = '777' where document_id = ?::uuid", otherCode);

        String base = "/api/stores/" + storeId + "/supplier-returns";
        String supplierId = jdbc.queryForObject(
                "select id::text from suppliers where store_id = ?::uuid and code = '50'", String.class, storeId);
        String id = JsonPath.read(mvc.perform(post(base + "/from-protocols").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplierId + "\",\"lines\":[{\"itm8\":\"" + BEER
                                + "\",\"name\":\"PIWO\",\"quantity\":1},{\"itm8\":\"" + water
                                + "\",\"name\":\"WODA\",\"quantity\":1},{\"itm8\":\"" + BUTTER
                                + "\",\"name\":\"MASLO\",\"quantity\":1}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.summary.id");
        mvc.perform(get(base + "/" + id + "/candidates").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(20))
                .andExpect(jsonPath("$.deliveries[*].document.bonNumber").value(
                        org.hamcrest.Matchers.hasItems("7700", "6600")));
    }

    private static String row(int number, boolean before, String gtin, String name, String quantity, String price) {
        return "<FaWiersz><NrWierszaFa>" + number + "</NrWierszaFa><P_7>" + name + "</P_7>"
                + (gtin == null ? "" : "<GTIN>" + gtin + "</GTIN>") + "<P_8B>" + quantity + "</P_8B><P_9A>" + price
                + "</P_9A>" + (before ? "<StanPrzed>1</StanPrzed>" : "") + "</FaWiersz>";
    }

    private void xml(String invoiceId, String rows) {
        jdbc.update("insert into ksef_invoice_xml (invoice_id, content, downloaded_at) values (?::uuid, ?, now())",
                invoiceId, ("<Faktura><Fa>" + rows + "</Fa></Faktura>").getBytes(StandardCharsets.UTF_8));
    }

    private String correctionInvoice(String number, String sellerNip, String storeNip) {
        return jdbc.queryForObject("""
                insert into ksef_invoices (id, ksef_number, invoice_number, issue_date, invoicing_date,
                    permanent_storage_date, seller_nip, seller_name, net_amount, gross_amount, vat_amount, currency,
                    invoice_type, has_attachment, created_at, updated_at, nip)
                values (gen_random_uuid(), ?, ?, current_date, now(), now(), ?, 'BROWAR', -10, -12.3, -2.3, 'PLN',
                    'Kor', false, now(), now(), ?) returning id::text""", String.class,
                sellerNip + "-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(), number, sellerNip,
                storeNip);
    }

    /** {@code -DargLine=-Dcollector.pdf.out=<folder>} zapisuje wydruki do obejrzenia. */
    private static void save(String name, byte[] content) throws java.io.IOException {
        String folder = System.getProperty("collector.pdf.out");
        if (folder != null) {
            java.nio.file.Files.write(java.nio.file.Path.of(folder, name), content);
        }
    }

    @Test
    void inventoryForLaterGetsFileFromHistoryAndOrderKeepsCartons() throws Exception {
        String base = "/api/stores/" + storeId + "/collector-files";
        String created = mvc.perform(post(base).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"INVENTORY\",\"listIds\":[\"" + listId + "\"],\"note\":\"Na 1 grudnia\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file.status").value("WAITING"))
                .andExpect(jsonPath("$.file.lineCount").value(2))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.file.id");
        mvc.perform(get(base + "/count?kind=INVENTORY").cookie(owner)).andExpect(jsonPath("$.waiting").value(1));

        MockHttpServletResponse file = mvc.perform(get(base + "/" + id + "/file").cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(file.getContentAsString()).isEqualTo(BEER_EAN + "00003000\r\n" + BUTTER_EAN + "00001500\r\n");
        assertThat(file.getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains("INVENTAIRE_").contains(".Traite0");
        mvc.perform(post(base + "/" + id + "/loaded").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"INVENTAIRE_x.Traite0\"}"))
                .andExpect(jsonPath("$.status").value("LOADED"));
        mvc.perform(get(base + "/count?kind=INVENTORY").cookie(owner)).andExpect(jsonPath("$.waiting").value(0));

        String order = JsonPath.read(mvc.perform(post(base).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"ORDER\",\"listIds\":[\"" + listId + "\"],\"lines\":[{\"ean\":\""
                                + BEER_EAN + "\",\"quantity\":4}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.file.id");
        assertThat(mvc.perform(get(base + "/" + order + "/file").cookie(owner)).andReturn().getResponse()
                .getContentAsString()).isEqualTo(BEER_EAN + "04\r\n");
        mvc.perform(get(base).cookie(owner)).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].kind").value("ORDER"));

        // Z tabeli wprowadzania danych albo Protokołów: bez list, ilości z pozycji; kod, który nie jest EAN-em, odpada.
        String fromTable = JsonPath.read(mvc.perform(post(base).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"INVENTORY\",\"items\":[{\"itm8\":\"" + BUTTER + "\",\"ean\":\""
                                + BUTTER_EAN + "\",\"name\":\"MASLO\",\"quantity\":7},"
                                + "{\"ean\":\"ABC\",\"name\":\"ZLY\",\"quantity\":1}]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.skipped").value(1))
                .andReturn().getResponse().getContentAsString(), "$.file.id");
        assertThat(mvc.perform(get(base + "/" + fromTable + "/file").cookie(owner)).andReturn().getResponse()
                .getContentAsString()).isEqualTo(BUTTER_EAN + "00007000\r\n");
        mvc.perform(post(base).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"ORDER\",\"items\":[]}"))
                .andExpect(status().isBadRequest());
        assertThat(mvc.perform(get(base + "/" + id + "/xlsx").cookie(owner)).andReturn().getResponse()
                .getContentAsByteArray()).startsWith("PK".getBytes(StandardCharsets.US_ASCII));
        save("inwentaryzacja.pdf", mvc.perform(get(base + "/" + id + "/pdf").cookie(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private String newCollector() throws Exception {
        String code = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/collectors").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Kolektor\"}"))
                .andReturn().getResponse().getContentAsString(), "$[0].pairCode");
        String response = mvc.perform(post("/api/collector/pair").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("code=" + code + "&device=MC3190&version=1.0.0"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (String line : response.split("\n")) {
            if (line.startsWith("key=")) {
                return line.substring(4);
            }
        }
        throw new IllegalStateException("Brak klucza kolektora");
    }

    private void product(String itm8, String ean, String name, String importId) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, unit, net_content, purchase_price, sale_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, 'szt.', 1, 10, 16.49, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, importId, importId);
    }

    private String document(String type, String number, LocalDate day, String value) {
        return jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, supplier_code, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, 1, ?::numeric, 0, '50', ?::uuid, ?::uuid) returning id::text""",
                String.class, storeId, type, number, day.toString(), value, importId, importId);
    }

    private void line(String documentId, int number, String itm8, String ean, String quantity, String value) {
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, ean, name, quantity, purchase_value,
                    supplier_code)
                values (?::uuid, ?, ?, ?, 'ARTYKUŁ', ?::numeric, ?::numeric, '50')""", UUID.fromString(documentId),
                number, itm8, ean, quantity, value);
    }
}
