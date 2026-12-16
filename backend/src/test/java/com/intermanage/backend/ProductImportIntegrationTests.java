package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ProductImportIntegrationTests {

    private static final String[] HEADER = {"EAN", "NAZWA", "CENA_SPRZEDAZY", "STAN", "ROTACJA", "COLI", "MARKA",
            "CENA_ZAKUPU", "ITM8", "PRIO", "NOM", "DOST", "AKTYWNY", "VAT", "JED", "WAGA", "DLV", "RP", "KAUCJA",
            "REFERENCJA", "KASA", "TYP", "RODZ", "JMSP", "CN", "CENA_CAD"};
    /** Nagłówek raportu z kolumną PLU (od 12.2026). */
    private static final String[] PLU_HEADER = Arrays.copyOf(HEADER, HEADER.length + 1);

    static {
        PLU_HEADER[HEADER.length] = "PLU";
    }
    private static final DateTimeFormatter REPORT_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy  HH:mm:ss");
    /** Każdy import w teście ma późniejszą datę raportu niż poprzedni, bo starsze raporty są odrzucane. */
    private static final AtomicInteger REPORT_HOUR = new AtomicInteger();
    /** Wspólny sklep wszystkich testów tej klasy (baza jest współdzielona przez cały kontekst testowy). */
    private static final String STORE_NUMBER = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    private static String storeId;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void importAddsNewProductsAndUpdatesChangedOnes() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String b = itm8();
        String c = itm8();

        upload(owner, report(nextReportDate(), product(a, "8.99", "12.5", "SER GOUDA 150G"), product(b, "3.49", "0", "MLEKO 2% 1L")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.totalRows").value(2))
                .andExpect(jsonPath("$.result.createdCount").value(2))
                .andExpect(jsonPath("$.result.importedBy").isNotEmpty());

        // Zmiana ceny A, B bez zmian w nowym pliku nie występuje, C to nowy kod.
        upload(owner, report(nextReportDate(), product(a, "9.49", "11", "SER GOUDA 150G"), product(c, "1.99", "4", "BULKA")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.createdCount").value(1))
                .andExpect(jsonPath("$.result.updatedCount").value(1))
                .andExpect(jsonPath("$.result.unchangedCount").value(0));

        Map<String, Object> productA = jdbc.queryForMap("select * from products where itm8 = ?", a);
        assertThat(productA.get("sale_price")).isEqualTo(new BigDecimal("9.49"));
        assertThat(productA.get("stock")).isEqualTo(new BigDecimal("11.000"));
        assertThat(productA.get("ean")).isEqualTo("59" + a.substring(2));
        assertThat(productA.get("active")).isEqualTo(true);
        assertThat(productA.get("first_seen_import_id")).isNotEqualTo(productA.get("last_seen_import_id"));

        // Produkt, którego zabrakło w pliku, zostaje w bazie z danymi z poprzedniego importu.
        Map<String, Object> productB = jdbc.queryForMap("select * from products where itm8 = ?", b);
        assertThat(productB.get("sale_price")).isEqualTo(new BigDecimal("3.49"));
        assertThat(productB.get("last_seen_import_id")).isEqualTo(productA.get("first_seen_import_id"));

        // Ten sam plik drugi raz niczego nie zmienia.
        upload(owner, report(nextReportDate(), product(a, "9.49", "11", "SER GOUDA 150G"), product(c, "1.99", "4", "BULKA")))
                .andExpect(jsonPath("$.result.updatedCount").value(0))
                .andExpect(jsonPath("$.result.unchangedCount").value(2));

        mvc.perform(get(importsUrl()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productCount").isNumber())
                .andExpect(jsonPath("$.imports[0].unchangedCount").value(2));
    }

    /** Wolne łącze sklepu: plik przychodzi kawałkami, powtórzony kawałek jest pomijany, a niepełny plik odrzucany. */
    @Test
    void reportSentInChunksIsImported() throws Exception {
        Cookie owner = login();
        String a = itm8();
        byte[] file = report(nextReportDate(), product(a, "4.99", "3", "CHLEB WIEJSKI 500G"));
        int half = file.length / 2;
        byte[] first = java.util.Arrays.copyOfRange(file, 0, half);
        byte[] second = java.util.Arrays.copyOfRange(file, half, file.length);

        String started = mvc.perform(post("/api/stores/" + storeId + "/imports/uploads").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"BAZA DO STRONY.xlsx\",\"size\":" + file.length + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chunkSize").isNumber())
                .andReturn().getResponse().getContentAsString();
        String uploadId = com.jayway.jsonpath.JsonPath.read(started, "$.id");
        String uploadUrl = "/api/stores/" + storeId + "/imports/uploads/" + uploadId;
        String importUrl = importsUrl() + "/uploads/" + uploadId;

        // Kawałek nie po kolei, a potem plik bez drugiej połowy: oba odrzucone.
        mvc.perform(chunk(uploadUrl, 1, second, owner)).andExpect(status().isConflict());
        mvc.perform(chunk(uploadUrl, 0, first, owner)).andExpect(status().isNoContent());
        mvc.perform(chunk(uploadUrl, 0, first, owner)).andExpect(status().isNoContent());
        mvc.perform(post(importUrl).cookie(owner).with(csrf())).andExpect(status().isConflict());
        // Bez tokenu CSRF: odmowa z `csrf`, po której przeglądarka bierze nowy token i ponawia kawałek.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(uploadUrl + "/chunks/1").cookie(owner)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(second))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.csrf").value(true));
        // Kawałek zamaskowany kluczem z nagłówka (XOR), żeby zapora Cloudflare nie odrzucała treści pliku.
        byte[] key = {7, 42, -100};
        byte[] masked = second.clone();
        for (int i = 0; i < masked.length; i++) {
            masked[i] ^= key[i % key.length];
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(uploadUrl + "/chunks/1").cookie(owner).with(csrf())
                        .header("X-Chunk-Mask", java.util.Base64.getEncoder().encodeToString(key))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(masked))
                .andExpect(status().isNoContent());

        String job = mvc.perform(post(importUrl).cookie(owner).with(csrf()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String jobUrl = importsUrl() + "/jobs/" + com.jayway.jsonpath.JsonPath.read(job, "$.id");
        long deadline = System.currentTimeMillis() + 60_000;
        while (mvc.perform(get(jobUrl).cookie(owner)).andReturn().getResponse().getStatus() == 202) {
            assertThat(System.currentTimeMillis()).as("import trwa za długo").isLessThan(deadline);
            Thread.sleep(50);
        }
        mvc.perform(get(jobUrl).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.totalRows").value(1))
                .andExpect(jsonPath("$.result.createdCount").value(1));
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, a))
                .isEqualTo(new BigDecimal("4.99"));

        // Wysyłka jest zużyta: drugi import tej samej wysyłki nic nie znajduje.
        mvc.perform(post(importUrl).cookie(owner).with(csrf())).andExpect(status().isNotFound());
    }

    private static org.springframework.test.web.servlet.RequestBuilder chunk(String uploadUrl, int index, byte[] bytes,
            Cookie owner) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(uploadUrl + "/chunks/" + index)
                .cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(bytes);
    }

    /** Scalanie idzie paczkami: zmiana EAN-u między artykułami z różnych paczek i artykuł spoza pliku. */
    @Test
    void largeReportIsMergedInChunks() throws Exception {
        Cookie owner = login();
        int size = 4500;
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            codes.add(itm8());
        }
        String[][] first = codes.stream().map(code -> product(code, "1.99", "3", "TOWAR " + code)).toArray(String[][]::new);
        upload(owner, report(nextReportDate(), first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.percent").value(100))
                .andExpect(jsonPath("$.processedRows").value(size))
                .andExpect(jsonPath("$.totalRows").value(size))
                .andExpect(jsonPath("$.result.totalRows").value(size))
                .andExpect(jsonPath("$.result.createdCount").value(size));

        // Pierwszy artykuł (paczka 1) dostaje nowy EAN, jego dawny EAN bierze ostatni (paczka 3), drugiego brak w pliku.
        String moved = "59" + codes.getFirst().substring(2);
        String newEan = ean();
        List<String[]> second = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            if (i == 1) {
                continue;
            }
            String[] row = product(codes.get(i), "1.99", "3", "TOWAR " + codes.get(i));
            second.add(i == 0 ? withEan(row, newEan) : i == size - 1 ? withEan(row, moved) : row);
        }
        upload(owner, report(nextReportDate(), second.toArray(String[][]::new)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.createdCount").value(0))
                .andExpect(jsonPath("$.result.unchangedCount").value(size - 3))
                .andExpect(jsonPath("$.result.updatedCount").value(2))
                .andExpect(jsonPath("$.result.eanChangedCount").value(2))
                .andExpect(jsonPath("$.result.eanMovedCount").value(1));

        Map<String, Object> missing = jdbc.queryForMap("select * from products where itm8 = ?", codes.get(1));
        assertThat(missing.get("stock")).isNull();
        assertThat(missing.get("active")).isEqualTo(false);
        assertThat(jdbc.queryForObject("select stock from products where itm8 = ?", BigDecimal.class, codes.get(2)))
                .isEqualTo(new BigDecimal("3.000"));
        assertThat(jdbc.queryForList("""
                select p.itm8 from product_eans pe join products p on p.id = pe.product_id
                where pe.ean = ? order by pe.id""", String.class, moved))
                .containsExactly(codes.getFirst(), codes.getLast());
    }

    @Test
    void confirmedProductFileDraftsAreResolvedByTheNextReport() throws Exception {
        Cookie owner = login();
        String known = itm8();
        String created = itm8();
        upload(owner, report(nextReportDate(), product(known, "2.99", "1", "ZNANY"))).andExpect(status().isOk());
        String knownEan = "59" + known.substring(2);
        String createdEan = "59" + created.substring(2);
        String missingEan = ean();
        String draftUrl = "/api/stores/" + storeId + "/data-entry/product-drafts";
        String body = """
                {"fileName":"CADBEZP-IMPEK-FV_1.xls","file":{"sellerName":"Impek","invoiceNumber":"FV/1","rows":[
                 {"ean":"%s","name":"ZNANY","unit":"szt.","netContent":1},
                 {"ean":"%s","name":"NOWY 1","unit":"szt.","netContent":1,"purchasePrice":1.5,"salePrice":2.99},
                 {"ean":"%s","name":"NOWY 2","unit":"kg","netContent":0.2},
                 {"ean":"BULKA KAJZERKA","name":"BULKA KAJZERKA","unit":"szt.","netContent":1}]}}"""
                .formatted(knownEan, createdEan, missingEan);

        // Artykuł z kartoteki (w pliku jako zmieniony) i kod zastępczy nie zostają szkicami.
        String json = mvc.perform(post(draftUrl).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdIds.length()").value(2))
                .andExpect(jsonPath("$.knownCount").value(1))
                .andExpect(jsonPath("$.withoutEanCount").value(1))
                .andReturn().getResponse().getContentAsString();

        // Ponowne potwierdzenie zastępuje szkice, a „Cofnij” przywraca zastąpione.
        String again = mvc.perform(post(draftUrl).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> againIds = com.jayway.jsonpath.JsonPath.read(again, "$.createdIds");
        mvc.perform(post(draftUrl + "/undo").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"" + String.join("\",\"", againIds) + "\"]}"))
                .andExpect(status().isNoContent());
        List<String> firstIds = com.jayway.jsonpath.JsonPath.read(json, "$.createdIds");
        assertThat(jdbc.queryForList("""
                select id::text from product_drafts
                where store_id = ?::uuid and matched_at is null and removed_at is null""", String.class, storeId))
                .containsExactlyInAnyOrderElementsOf(firstIds);

        // Do raportu artykuł jest już w programie sklepu: wpisany EAN dostaje dane ze szkicu, bez ITM8.
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/products").param("ean", createdEan).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].draft").value(true))
                .andExpect(jsonPath("$[0].itm8").doesNotExist())
                .andExpect(jsonPath("$[0].name").value("NOWY 1"))
                .andExpect(jsonPath("$[0].salePrice").value(2.99))
                .andExpect(jsonPath("$[0].purchasePrice").value(1.5));

        // Lista towarów pokazuje szkic bez ITM8; słowo, które do niego nie pasuje, i filtr ITM8 go nie znajdują.
        String catalogUrl = "/api/stores/" + storeId + "/data-entry/catalog";
        mvc.perform(get(catalogUrl).param("name", "nowy 1").param("ean", createdEan.replaceFirst("^0+", "")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].draft").value(true))
                .andExpect(jsonPath("$.items[0].itm8").doesNotExist())
                .andExpect(jsonPath("$.items[0].ean").value(createdEan.replaceFirst("^0+", "")))
                .andExpect(jsonPath("$.items[0].salePrice").value(2.99))
                .andExpect(jsonPath("$.items[0].lastDelivery").doesNotExist());
        mvc.perform(get(catalogUrl).param("query", "nowy brak").cookie(owner))
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get(catalogUrl).param("name", "nowy 1").param("itm8", created).cookie(owner))
                .andExpect(jsonPath("$.items.length()").value(0));

        // Kolejny raport: nowy artykuł jest w kartotece, drugiego program sklepu nie założył.
        upload(owner, report(nextReportDate(), product(known, "2.99", "1", "ZNANY"),
                product(created, "2.99", "0", "NOWY 1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.draftsMatchedCount").value(1))
                .andExpect(jsonPath("$.result.draftsRemovedCount").value(1));
        mvc.perform(get(catalogUrl).param("name", "nowy 1").param("ean", createdEan.replaceFirst("^0+", "")).cookie(owner))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].draft").value(false))
                .andExpect(jsonPath("$.items[0].itm8").value(created));
        assertThat(jdbc.queryForObject("""
                select p.itm8 from product_drafts d join products p on p.id = d.matched_product_id
                where d.store_id = ?::uuid and d.ean = ? and d.matched_at is not null""", String.class, storeId,
                createdEan.replaceFirst("^0+", ""))).isEqualTo(created);
        assertThat(jdbc.queryForObject("""
                select removed_reason from product_drafts
                where store_id = ?::uuid and ean = ? and removed_import_id is not null""", String.class, storeId,
                missingEan.replaceFirst("^0+", ""))).isEqualTo("MISSING");
    }

    @Test
    void cadencierPriceIsOnlyFromTheLatestReport() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String b = itm8();
        String c = itm8();

        upload(owner, report(nextReportDate(), withCadencierPrice(product(a, "8.99", "1", "A"), "8.49"),
                withCadencierPrice(product(b, "3.49", "1", "B"), "3.29"), withCadencierPrice(product(c, "1.99", "1", "C"), "1.89")))
                .andExpect(status().isOk());

        // A z nową ceną, B bez CENA_CAD w pliku, C nie ma w pliku: z cadencier zostaje tylko A.
        upload(owner, report(nextReportDate(), withCadencierPrice(product(a, "8.99", "1", "A"), "8.79"),
                product(b, "3.49", "1", "B")))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("select cadencier_price from products where itm8 = ?", BigDecimal.class, a))
                .isEqualTo(new BigDecimal("8.79"));
        assertThat(jdbc.queryForObject("select cadencier_price from products where itm8 = ?", BigDecimal.class, b))
                .isNull();
        // Artykuł spoza pliku zostaje w kartotece z resztą danych, ale bez CENA_CAD, stanu i rotacji, i nie jest
        // aktywny: stary stan liczyłby się drugi raz, gdy system sklepu przeniósł EAN na nowy ITM8.
        Map<String, Object> productC = jdbc.queryForMap("select * from products where itm8 = ?", c);
        assertThat(productC.get("cadencier_price")).isNull();
        assertThat(productC.get("sale_price")).isEqualTo(new BigDecimal("1.99"));
        assertThat(productC.get("stock")).isNull();
        assertThat(productC.get("rotation")).isNull();
        assertThat(productC.get("active")).isEqualTo(false);

        // Gdy wróci do raportu, dostaje dane z pliku.
        upload(owner, report(nextReportDate(), product(a, "8.99", "1", "A"), product(c, "1.99", "4", "C")))
                .andExpect(status().isOk());
        Map<String, Object> returned = jdbc.queryForMap("select * from products where itm8 = ?", c);
        assertThat(returned.get("stock")).isEqualTo(new BigDecimal("4.000"));
        assertThat(returned.get("active")).isEqualTo(true);
    }

    @Test
    void pluColumnIsSavedRepeatedAndKeptByReportsWithoutIt() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String b = itm8();
        String c = itm8();

        // PLU z Excela jako liczba „12.0”, ten sam numer u dwóch artykułów (inne działy), pusta komórka.
        upload(owner, pluReport(nextReportDate(), withPlu(product(a, "8.99", "1", "A"), "12.0"),
                withPlu(product(b, "3.49", "1", "B"), "12"), withPlu(product(c, "1.99", "1", "C"), "")))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select plu from products where itm8 = ?", String.class, a)).isEqualTo("12");
        assertThat(jdbc.queryForObject("select plu from products where itm8 = ?", String.class, b)).isEqualTo("12");
        assertThat(jdbc.queryForObject("select plu from products where itm8 = ?", String.class, c)).isEmpty();

        // Raport bez kolumny PLU nie czyści zapisanych numerów.
        upload(owner, report(nextReportDate(), product(a, "8.99", "1", "A"), product(b, "3.49", "1", "B")))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select plu from products where itm8 = ?", String.class, a)).isEqualTo("12");

        // Pusta komórka w raporcie z kolumną czyści (pusty tekst, nie null jak raport bez kolumny), nowa zastępuje.
        upload(owner, pluReport(nextReportDate(), withPlu(product(a, "8.99", "1", "A"), ""),
                withPlu(product(b, "3.49", "1", "B"), "345")))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select plu from products where itm8 = ?", String.class, a)).isEmpty();
        assertThat(jdbc.queryForObject("select plu from products where itm8 = ?", String.class, b)).isEqualTo("345");
    }

    @Test
    void eanReassignmentsKeepEveryItm8EanPairAndAreReported() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String b = itm8();
        String eanFirst = ean();
        String eanSecond = ean();

        upload(owner, report(nextReportDate(), withEan(product(a, "5.00", "1", "JOGURT"), eanFirst)))
                .andExpect(jsonPath("$.result.eanChangedCount").value(0))
                .andExpect(jsonPath("$.result.eanMovedCount").value(0));

        // A dostaje nowy EAN, a jego dotychczasowy EAN przechodzi do nowego ITM8 B.
        String result = upload(owner, report(nextReportDate(),
                withEan(product(a, "5.00", "1", "JOGURT"), eanSecond),
                withEan(product(b, "5.00", "1", "JOGURT NOWY"), eanFirst)))
                .andExpect(jsonPath("$.result.eanChangedCount").value(1))
                .andExpect(jsonPath("$.result.eanMovedCount").value(1))
                .andReturn().getResponse().getContentAsString();
        String importId = ((String) com.jayway.jsonpath.JsonPath.read(result, "$.result.id"));

        assertThat(jdbc.queryForList("""
                select pe.ean from product_eans pe join products p on p.id = pe.product_id
                where p.itm8 = ? order by pe.id""", String.class, a)).containsExactly(eanFirst, eanSecond);
        assertThat(jdbc.queryForList("""
                select p.itm8 from product_eans pe join products p on p.id = pe.product_id
                where pe.ean = ? order by pe.id""", String.class, eanFirst)).containsExactly(a, b);

        mvc.perform(get(importsUrl() + "/" + importId + "/ean-changes").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.itm8 == '" + a + "')].previousEan").value(eanFirst))
                .andExpect(jsonPath("$[?(@.itm8 == '" + b + "')].previousItm8").value(a));

        // Te same pary w kolejnym pliku nie są zgłaszane drugi raz.
        upload(owner, report(nextReportDate(),
                withEan(product(a, "5.00", "1", "JOGURT"), eanSecond),
                withEan(product(b, "5.00", "1", "JOGURT NOWY"), eanFirst)))
                .andExpect(jsonPath("$.result.eanChangedCount").value(0))
                .andExpect(jsonPath("$.result.eanMovedCount").value(0));

        // Korekta pomyłki: A wraca do pierwszego EAN-u, który nadal ma też B - to zmiana EAN, nie nowe przeniesienie.
        upload(owner, report(nextReportDate(),
                withEan(product(a, "5.00", "1", "JOGURT"), eanFirst),
                withEan(product(b, "5.00", "1", "JOGURT NOWY"), eanFirst)))
                .andExpect(jsonPath("$.result.eanChangedCount").value(1))
                .andExpect(jsonPath("$.result.eanMovedCount").value(0));
    }

    @Test
    void fileWithInvalidRowsIsRejectedAsAWhole() throws Exception {
        Cookie owner = login();
        String good = itm8();
        String[] broken = product(itm8(), "abc", "1", "ZLA CENA");

        upload(owner, report(nextReportDate(), product(good, "1.00", "1", "OK"), broken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.rowErrorCount").value(1))
                .andExpect(jsonPath("$.rowErrors[0]").value(org.hamcrest.Matchers.containsString("CENA_SPRZEDAZY")));

        assertThat(jdbc.queryForObject("select count(*) from products where itm8 = ?", Integer.class, good)).isZero();
    }

    @Test
    void incompleteFileIsRejected() throws Exception {
        Cookie owner = login();
        byte[] file = workbook(List.of(
                row("Data : " + REPORT_DATE.format(nextReportDate())),
                row(HEADER),
                product(itm8(), "1.00", "1", "JEDEN"),
                row("Ilość linii: :000002")));

        upload(owner, file)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("niekompletny")));
    }

    @Test
    void vatColumnKeepsCodeFromCodeWithRate() throws Exception {
        Cookie owner = login();
        String reduced = itm8();
        String standard = itm8();
        String plain = itm8();
        String[] reducedRow = product(reduced, "1.00", "1", "VAT 5");
        reducedRow[13] = "6 5.0%";
        String[] standardRow = product(standard, "1.00", "1", "VAT 23");
        standardRow[13] = "1 23.0%";
        String[] plainRow = product(plain, "1.00", "1", "VAT KOD");
        plainRow[13] = "2";

        upload(owner, report(nextReportDate(), reducedRow, standardRow, plainRow)).andExpect(status().isOk());

        assertThat(jdbc.queryForList("select vat_code from products where itm8 in (?, ?, ?) order by itm8",
                Short.class, reduced, standard, plain)).containsExactlyInAnyOrder((short) 6, (short) 1, (short) 2);
    }

    @Test
    void reportWithoutRequiredColumnIsRejected() throws Exception {
        Cookie owner = login();
        String itm8 = itm8();
        byte[] file = workbook(List.of(
                row("Data : " + REPORT_DATE.format(nextReportDate())),
                row(Arrays.stream(HEADER).filter(name -> !name.equals("VAT")).toArray(String[]::new)),
                product(itm8, "1.00", "1", "BEZ VAT")));

        upload(owner, file)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Brakuje kolumn: VAT"));

        assertThat(jdbc.queryForObject("select count(*) from products where itm8 = ?", Integer.class, itm8)).isZero();
    }

    @Test
    void cnColumnIsOptionalAndReportsWithoutItKeepSavedCodes() throws Exception {
        Cookie owner = login();
        String saved = itm8();
        String fresh = itm8();
        int cn = Arrays.asList(HEADER).indexOf("CN");
        String[] withCn = product(saved, "1.00", "1", "Z CN");
        withCn[cn] = "19023010";
        upload(owner, report(nextReportDate(), withCn)).andExpect(status().isOk());

        // Raport bez kolumny CN: nowa cena wchodzi, zapisany kod zostaje, nowy artykuł nie ma kodu.
        upload(owner, workbook(List.of(
                row("TRYTOMA  Sp. z o.o. - Numer punktu sprzedaży " + STORE_NUMBER),
                row("Data : " + REPORT_DATE.format(nextReportDate())),
                withoutColumn(HEADER, cn),
                withoutColumn(product(saved, "2.00", "1", "Z CN"), cn),
                withoutColumn(product(fresh, "1.00", "1", "NOWY"), cn)))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select cn_code from products where itm8 = ?", String.class, saved))
                .isEqualTo("19023010");
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, saved))
                .isEqualByComparingTo("2.00");
        assertThat(jdbc.queryForObject("select cn_code from products where itm8 = ?", String.class, fresh)).isNull();

        // Pusta komórka w raporcie z kolumną czyści kod.
        String[] emptyCn = product(saved, "2.00", "1", "Z CN");
        emptyCn[cn] = "";
        upload(owner, report(nextReportDate(), emptyCn)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select cn_code from products where itm8 = ?", String.class, saved)).isNull();
    }

    private static String[] withoutColumn(String[] cells, int column) {
        String[] full = Arrays.copyOf(cells, HEADER.length);
        List<String> row = new ArrayList<>();
        for (int i = 0; i < full.length; i++) {
            if (i != column) {
                row.add(full[i] == null ? "" : full[i]);
            }
        }
        return row.toArray(String[]::new);
    }

    @Test
    void olderReportThanTheLastImportedIsRejected() throws Exception {
        Cookie owner = login();
        upload(owner, report(nextReportDate(), product(itm8(), "1.00", "1", "NOWY"))).andExpect(status().isOk());

        upload(owner, report(LocalDateTime.of(2020, 1, 1, 8, 0), product(itm8(), "1.00", "1", "STARY")))
                .andExpect(status().isConflict());
    }

    @Test
    void reportFromAnotherStoreIsRejected() throws Exception {
        Cookie owner = login();
        String item = itm8();

        upload(owner, report("1", nextReportDate(), product(item, "1.00", "1", "OBCY SKLEP")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("sklepu 1,")));
        assertThat(jdbc.queryForObject("select count(*) from products where itm8 = ?", Integer.class, item)).isZero();
    }

    @Test
    void unknownStoreIsForbidden() throws Exception {
        mvc.perform(get("/api/stores/" + java.util.UUID.randomUUID() + "/imports/products").cookie(login())).andExpect(status().isForbidden());
    }

    @Test
    void notAnExcelFileIsRejected() throws Exception {
        Cookie owner = login();
        upload(owner, "baza.xlsx", "nie excel".getBytes()).andExpect(status().isBadRequest());
        mvc.perform(multipart(importsUrl())
                        .file(new MockMultipartFile("file", "baza.csv", "text/csv", "EAN;NAZWA".getBytes()))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void importRequiresLogin() throws Exception {
        mvc.perform(multipart("/api/stores/1/imports/products")
                        .file(new MockMultipartFile("file", "baza.xlsx", "application/octet-stream", new byte[] {1}))
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void priceFileNewerThanTheReportOverridesThePriceUntilANewerReport() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String b = itm8();
        LocalDateTime reportDate = nextReportDate();
        upload(owner, report(reportDate, product(a, "8.99", "1", "A"), product(b, "3.49", "1", "B")))
                .andExpect(status().isOk());

        // A w promocji (na kasie 7.99, regularna 9.49), B z nową ceną; kod A z etykiety obniżki jest tańszy.
        uploadPriceFiles(owner, priceFile(reportDate.plusMinutes(10),
                priceLine(a, "59" + a.substring(2), "7.99", "9.49", "10126", "311230"),
                priceLine(a, "1305771000006", "2.40", "2.85", "10126", "311230"),
                priceLine(b, "59" + b.substring(2), "3.79", null, null, null),
                priceLine(itm8(), "5900000000001", "1.00", null, null, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported[0].articleCount").value(3))
                .andExpect(jsonPath("$.imported[0].updatedCount").value(2))
                .andExpect(jsonPath("$.imported[0].unknownCount").value(1));

        Map<String, Object> productA = jdbc.queryForMap("select * from products where itm8 = ?", a);
        assertThat(productA.get("sale_price")).isEqualTo(new BigDecimal("9.49"));
        assertThat(productA.get("promo_price")).isEqualTo(new BigDecimal("7.99"));
        assertThat(productA.get("promo_to").toString()).isEqualTo("2030-12-31");
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, b))
                .isEqualTo(new BigDecimal("3.79"));

        // We wprowadzaniu danych cena sprzedaży to w promocji cena z kasy.
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/products").param("ean", "59" + a.substring(2))
                        .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].salePrice").value(7.99))
                .andExpect(jsonPath("$[0].promoPrice").value(7.99))
                .andExpect(jsonPath("$[0].promoTo").value("2030-12-31"));

        // Plik starszy niż ostatni dla artykułu nic nie zmienia.
        uploadPriceFiles(owner, priceFile(reportDate.plusMinutes(5),
                priceLine(b, "59" + b.substring(2), "3.19", null, null, null)))
                .andExpect(jsonPath("$.imported[0].olderCount").value(1));
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, b))
                .isEqualTo(new BigDecimal("3.79"));

        // Nowszy plik bez promocji kończy ją przed datą końca; wprowadzanie danych dostaje znów cenę regularną.
        uploadPriceFiles(owner, priceFile(reportDate.plusMinutes(20),
                priceLine(a, "59" + a.substring(2), "9.49", null, null, null)))
                .andExpect(jsonPath("$.imported[0].updatedCount").value(1));
        Map<String, Object> promoEnded = jdbc.queryForMap("select * from products where itm8 = ?", a);
        assertThat(promoEnded.get("sale_price")).isEqualTo(new BigDecimal("9.49"));
        assertThat(promoEnded.get("promo_price")).isNull();
        assertThat(promoEnded.get("promo_to")).isNull();
        mvc.perform(get("/api/stores/" + storeId + "/data-entry/products").param("ean", "59" + a.substring(2))
                        .cookie(owner))
                .andExpect(jsonPath("$[0].salePrice").value(9.49))
                .andExpect(jsonPath("$[0].promoPrice").doesNotExist());

        // Raport wygenerowany przed plikiem (wgrany później) nie cofa ceny z pliku, nowszy już tak.
        upload(owner, report(reportDate.plusMinutes(1), product(a, "8.99", "1", "A"), product(b, "3.49", "1", "B")))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, b))
                .isEqualTo(new BigDecimal("3.79"));
        upload(owner, report(nextReportDate(), product(a, "8.99", "1", "A"), product(b, "3.49", "1", "B")))
                .andExpect(status().isOk());
        Map<String, Object> productB = jdbc.queryForMap("select * from products where itm8 = ?", b);
        assertThat(productB.get("sale_price")).isEqualTo(new BigDecimal("3.49"));
        assertThat(productB.get("sale_price_at")).isNull();
    }

    @Test
    void priceFileIsImportedOnce() throws Exception {
        Cookie owner = login();
        String a = itm8();
        upload(owner, report(nextReportDate(), product(a, "8.99", "1", "A"))).andExpect(status().isOk());
        MockMultipartFile file = priceFile(LocalDateTime.of(2099, 1, 1, 7, 43, 34),
                priceLine(a, "59" + a.substring(2), "9.99", null, null, null));
        String pending = "{\"fileNames\":[\"" + file.getOriginalFilename() + "\",\"PROTO6_x.Traite0\"]}";

        mvc.perform(post(priceFilesUrl() + "/pending").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(pending))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileNames.length()").value(1))
                .andExpect(jsonPath("$.fileNames[0]").value(file.getOriginalFilename()));

        uploadPriceFiles(owner, file).andExpect(jsonPath("$.imported.length()").value(1));
        uploadPriceFiles(owner, file)
                .andExpect(jsonPath("$.imported.length()").value(0))
                .andExpect(jsonPath("$.skipped[0]").value(file.getOriginalFilename()));
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, a))
                .isEqualTo(new BigDecimal("9.99"));

        mvc.perform(post(priceFilesUrl() + "/pending").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(pending))
                .andExpect(jsonPath("$.fileNames.length()").value(0));
        mvc.perform(get(priceFilesUrl()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.latest[0].fileName").value(file.getOriginalFilename()));
    }

    @Test
    void promotionsAreKeptFromFilesOlderThanTheCatalogAndReadAgainFromEarlierImports() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String b = itm8();
        LocalDateTime reportDate = nextReportDate();
        upload(owner, report(reportDate, product(a, "8.99", "1", "A"), product(b, "5.99", "1", "B")))
                .andExpect(status().isOk());

        // Plik starszy niż kartoteka nie zmienia ceny, ale promocja zostaje.
        uploadPriceFiles(owner, priceFile(reportDate.minusDays(3),
                priceLine(a, "59" + a.substring(2), "7.99", "9.49", "10126", "151026")))
                .andExpect(jsonPath("$.imported[0].olderCount").value(1));
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, a))
                .isEqualTo(new BigDecimal("8.99"));
        assertThat(jdbc.queryForMap("select * from till_promotions where itm8 = ?", a))
                .containsEntry("promo_from", java.sql.Date.valueOf("2026-01-01"))
                .containsEntry("promo_to", java.sql.Date.valueOf("2026-10-15"))
                .containsEntry("promo_price", new BigDecimal("7.99"))
                .containsEntry("regular_price", new BigDecimal("9.49"));

        // Plik wczytany przed zapisywaniem promocji: serwer prosi o niego jeszcze raz i bierze tylko promocje.
        MockMultipartFile earlier = priceFile(reportDate.plusMinutes(10),
                priceLine(b, "59" + b.substring(2), "3.99", "6.49", "10126", "151026"));
        uploadPriceFiles(owner, earlier);
        jdbc.update("delete from till_promotions where itm8 = ?", b);
        jdbc.update("update products set sale_price = 5.99 where itm8 = ?", b);
        jdbc.update("update price_file_imports set promotions_read = false where file_name = ?",
                earlier.getOriginalFilename());
        mvc.perform(post(priceFilesUrl() + "/pending").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileNames\":[\"" + earlier.getOriginalFilename() + "\"]}"))
                .andExpect(jsonPath("$.fileNames.length()").value(1));

        uploadPriceFiles(owner, earlier)
                .andExpect(jsonPath("$.imported.length()").value(0))
                .andExpect(jsonPath("$.skipped[0]").value(earlier.getOriginalFilename()));
        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, b))
                .isEqualTo(new BigDecimal("5.99"));
        assertThat(jdbc.queryForObject("select regular_price from till_promotions where itm8 = ?", BigDecimal.class, b))
                .isEqualTo(new BigDecimal("6.49"));
        mvc.perform(post(priceFilesUrl() + "/pending").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileNames\":[\"" + earlier.getOriginalFilename() + "\"]}"))
                .andExpect(jsonPath("$.fileNames.length()").value(0));
    }

    @Test
    void searchFindsEan8WithAndWithoutLeadingZeros() throws Exception {
        Cookie owner = login();
        String a = itm8();
        upload(owner, report(nextReportDate(), product(a, "8.99", "1", "A"))).andExpect(status().isOk());
        String ean = "5" + a.substring(6);
        jdbc.update("update products set ean = ? where store_id = ?::uuid and itm8 = ?", "00000" + ean,
                storeId, a);

        for (String query : List.of(ean, "00000" + ean, ean.substring(0, 4))) {
            mvc.perform(get("/api/stores/" + storeId + "/products").param("query", query).cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].itm8").value(hasItem(a)));
        }
    }

    @Test
    void priceChangesFromTillAndReportAreKeptAsArticleHistory() throws Exception {
        Cookie owner = login();
        String a = itm8();
        LocalDateTime reportDate = nextReportDate();
        upload(owner, report(reportDate, product(a, "8.99", "1", "A"))).andExpect(status().isOk());
        uploadPriceFiles(owner, priceFile(reportDate.plusMinutes(10),
                priceLine(a, "59" + a.substring(2), "7.99", "9.49", "10126", "311230")))
                .andExpect(jsonPath("$.imported[0].updatedCount").value(1));
        upload(owner, report(nextReportDate(), product(a, "8.79", "1", "A"))).andExpect(status().isOk());

        mvc.perform(get("/api/stores/" + storeId + "/products").param("query", a).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].itm8").value(a))
                .andExpect(jsonPath("$.items[0].salePrice").value(8.79))
                .andExpect(jsonPath("$.items[0].promoPrice").value(7.99));
        // Filtry: artykułu nie ma na liście cadencier, a stan ujemny go wyklucza (raport testowy ma stan dodatni).
        mvc.perform(get("/api/stores/" + storeId + "/products").param("query", a).param("cadencier", "WITHOUT")
                        .param("stock", "POSITIVE").param("sort", "stock").param("direction", "desc").cookie(owner))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/stores/" + storeId + "/products").param("query", a).param("cadencier", "WITH")
                        .cookie(owner))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/stores/" + storeId + "/products").param("query", a).param("stock", "NEGATIVE")
                        .param("nomenclatures", "99").param("rotationFrom", "0").cookie(owner))
                .andExpect(jsonPath("$.total").value(0));

        mvc.perform(get("/api/stores/" + storeId + "/products/" + a + "/prices").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(2))
                .andExpect(jsonPath("$.changes[0].source").value("REPORT"))
                .andExpect(jsonPath("$.changes[0].previousSalePrice").value(9.49))
                .andExpect(jsonPath("$.changes[0].salePrice").value(8.79))
                .andExpect(jsonPath("$.changes[1].source").value("TILL"))
                .andExpect(jsonPath("$.changes[1].ean").value("59" + a.substring(2)))
                .andExpect(jsonPath("$.changes[1].previousSalePrice").isEmpty())
                .andExpect(jsonPath("$.changes[1].salePrice").value(9.49))
                .andExpect(jsonPath("$.changes[1].promoPrice").value(7.99))
                .andExpect(jsonPath("$.changes[1].promoTo").value("2030-12-31"))
                .andExpect(jsonPath("$.promotions.length()").value(0));

        mvc.perform(get("/api/stores/" + storeId + "/products/9999999999999/prices").cookie(owner))
                .andExpect(status().isNotFound());
    }

    @Test
    void tillPriceHistoryIsKeptPerEanAlsoFromFilesOlderThanCatalog() throws Exception {
        Cookie owner = login();
        String a = itm8();
        String main = "59" + a.substring(2);
        String label = "13" + a.substring(2);
        LocalDateTime reportDate = nextReportDate();
        upload(owner, report(reportDate, product(a, "8.99", "1", "A"))).andExpect(status().isOk());

        // Wszystkie pliki są starsze niż kartoteka, a drugi przyszedł później niż trzeci: liczy się czas z nazwy pliku.
        uploadPriceFiles(owner, priceFile(reportDate.minusDays(5), priceLine(a, main, "7.00", null, null, null),
                priceLine(a, label, "3.50", null, null, null)));
        uploadPriceFiles(owner, priceFile(reportDate.minusDays(1), priceLine(a, main, "7.50", null, null, null),
                priceLine(a, label, "3.50", null, null, null)));
        MockMultipartFile second = priceFile(reportDate.minusDays(3), priceLine(a, main, "7.00", null, null, null));
        uploadPriceFiles(owner, second).andExpect(jsonPath("$.imported[0].olderCount").value(1));

        assertThat(jdbc.queryForObject("select sale_price from products where itm8 = ?", BigDecimal.class, a))
                .isEqualTo(new BigDecimal("8.99"));
        mvc.perform(get("/api/stores/" + storeId + "/products/" + a + "/prices").cookie(owner))
                .andExpect(jsonPath("$.mainEan").value(main))
                .andExpect(jsonPath("$.changes.length()").value(3))
                .andExpect(jsonPath("$.changes[0].ean").value(main))
                .andExpect(jsonPath("$.changes[0].previousSalePrice").value(7.0))
                .andExpect(jsonPath("$.changes[0].salePrice").value(7.5))
                .andExpect(jsonPath("$.changes[1].ean").value(label))
                .andExpect(jsonPath("$.changes[1].salePrice").value(3.5))
                .andExpect(jsonPath("$.changes[2].ean").value(main))
                .andExpect(jsonPath("$.changes[2].salePrice").value(7.0));

        // Plik wczytany przed zapisywaniem cen po EAN-ie: serwer prosi o niego jeszcze raz i bierze tylko ceny.
        jdbc.update("delete from till_prices where file_time = ?", reportDate.minusDays(3));
        jdbc.update("update price_file_imports set prices_read = false where file_name = ?",
                second.getOriginalFilename());
        mvc.perform(post(priceFilesUrl() + "/pending").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileNames\":[\"" + second.getOriginalFilename() + "\"]}"))
                .andExpect(jsonPath("$.fileNames.length()").value(1));
        uploadPriceFiles(owner, second)
                .andExpect(jsonPath("$.imported.length()").value(0))
                .andExpect(jsonPath("$.skipped[0]").value(second.getOriginalFilename()));
        assertThat(jdbc.queryForObject("select count(*) from till_prices where itm8 = ?", Integer.class, a))
                .isEqualTo(5);
        mvc.perform(post(priceFilesUrl() + "/pending").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileNames\":[\"" + second.getOriginalFilename() + "\"]}"))
                .andExpect(jsonPath("$.fileNames.length()").value(0));
    }

    @Test
    void notAPriceFileIsRejected() throws Exception {
        uploadPriceFiles(login(), new MockMultipartFile("files", "PROTO6_20261102.Traite0", "application/octet-stream",
                new byte[] {1}))
                .andExpect(status().isBadRequest());
    }

    private ResultActions uploadPriceFiles(Cookie owner, MockMultipartFile... files) throws Exception {
        var request = multipart(priceFilesUrl());
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        return mvc.perform(request.cookie(owner).with(csrf()));
    }

    private String priceFilesUrl() {
        return "/api/stores/" + storeId + "/imports/price-files";
    }

    private static MockMultipartFile priceFile(LocalDateTime time, String... lines) {
        String name = "TRACEART_" + DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(time)
                + "_SR0AF901_UT0AF907.Traite0";
        return new MockMultipartFile("files", name, "application/octet-stream",
                (String.join("\r\n", lines) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
    }

    /**
     * Linia pliku TRACEART (360 znaków) z polami, które czyta parser; daty DMMRR, {@code regular} i daty tylko
     * w promocji.
     */
    private static String priceLine(String itm8, String ean, String tillPrice, String regular, String promoFrom,
            String promoTo) {
        char[] line = new char[360];
        Arrays.fill(line, ' ');
        put(line, 0, "%13s".formatted(ean).replace(' ', '0'));
        line[13] = '\0';
        put(line, 14, "ARTYKUL TESTOWY");
        put(line, 39, "6");
        put(line, 41, "%9s".formatted(tillPrice).replace(' ', '0'));
        put(line, 120, "%6s".formatted(promoFrom != null ? promoFrom : "10125"));
        put(line, 126, "%6s".formatted(promoTo != null ? promoTo : "0"));
        put(line, 133, itm8);
        put(line, 306, "%9s".formatted(regular != null ? regular : "999999.99"));
        return new String(line);
    }

    private static void put(char[] line, int at, String value) {
        value.getChars(0, value.length(), line, at);
    }

    private ResultActions upload(Cookie owner, byte[] file) throws Exception {
        return upload(owner, "BAZA DO STRONY.xlsx", file);
    }

    /** Wgranie idzie w tle: czeka na koniec zadania i zwraca jego stan (wynik albo błąd importu). */
    private ResultActions upload(Cookie owner, String fileName, byte[] file) throws Exception {
        String started = mvc.perform(multipart(importsUrl())
                        .file(new MockMultipartFile("file", fileName, "application/octet-stream", file))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andReturn().getResponse().getContentAsString();
        String jobUrl = importsUrl() + "/jobs/" + com.jayway.jsonpath.JsonPath.read(started, "$.id");
        long deadline = System.currentTimeMillis() + 60_000;
        while (true) {
            ResultActions job = mvc.perform(get(jobUrl).cookie(owner));
            if (job.andReturn().getResponse().getStatus() != 202) {
                return job;
            }
            assertThat(System.currentTimeMillis()).as("import trwa za długo").isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    private String importsUrl() {
        return "/api/stores/" + storeId + "/imports/products";
    }

    @BeforeEach
    void createStore() throws Exception {
        if (storeId != null) {
            return;
        }
        String json = mvc.perform(post("/api/settings/stores").cookie(login()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + STORE_NUMBER + "\",\"name\":\"Sklep testowy\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        storeId = ((String) com.jayway.jsonpath.JsonPath.read(json, "$.id"));
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private static LocalDateTime nextReportDate() {
        return LocalDateTime.of(2030, 1, 1, 0, 0).plusHours(REPORT_HOUR.incrementAndGet());
    }

    private static String itm8() {
        return "%013d".formatted(ThreadLocalRandom.current().nextLong(1, 9_999_999_999_999L));
    }

    /** Wiersz produktu w układzie z prawdziwego raportu; EAN wynika z ITM8, żeby był unikalny. */
    private static String[] product(String itm8, String salePrice, String stock, String name) {
        return new String[] {"59" + itm8.substring(2), name, salePrice, stock, "2.125", "9", "MARKA", "5.99", itm8,
                "Tak", "01 01 01", "SCAPR POLSKA SP.Z.O.O.", "Tak", "6", "kg", "0.15000000000000002", "144", "3", "0",
                itm8.replaceFirst("^0+", ""), "2", "1", "Inne", "1", "19051000 ------ N"};
    }

    private static String[] withCadencierPrice(String[] product, String price) {
        String[] row = Arrays.copyOf(product, product.length + 1);
        row[product.length] = price;
        return row;
    }

    private static String ean() {
        return "%013d".formatted(ThreadLocalRandom.current().nextLong(1, 9_999_999_999_999L));
    }

    private static String[] withEan(String[] product, String ean) {
        product[0] = ean;
        return product;
    }

    private static String[] row(String... cells) {
        return cells;
    }

    private static byte[] report(LocalDateTime generatedAt, String[]... products) throws IOException {
        return report(STORE_NUMBER, generatedAt, products);
    }

    private static String[] withPlu(String[] product, String plu) {
        String[] row = Arrays.copyOf(product, HEADER.length + 1);
        for (int i = product.length; i < HEADER.length; i++) {
            row[i] = "";
        }
        row[HEADER.length] = plu;
        return row;
    }

    /** Raport z kolumną PLU. */
    private static byte[] pluReport(LocalDateTime generatedAt, String[]... products) throws IOException {
        List<String[]> rows = new ArrayList<>();
        rows.add(row("TRYTOMA  Sp. z o.o. - Numer punktu sprzedaży " + STORE_NUMBER));
        rows.add(row("Data : " + REPORT_DATE.format(generatedAt)));
        rows.add(row("DANE DO IMPEKA"));
        rows.add(row());
        rows.add(PLU_HEADER);
        rows.addAll(List.of(products));
        rows.add(row());
        rows.add(row("Ilość linii: :%06d".formatted(products.length)));
        return workbook(rows);
    }

    private static byte[] report(String storeNumber, LocalDateTime generatedAt, String[]... products)
            throws IOException {
        List<String[]> rows = new ArrayList<>();
        rows.add(row("TRYTOMA  Sp. z o.o. - Numer punktu sprzedaży " + storeNumber));
        rows.add(row("Data : " + REPORT_DATE.format(generatedAt)));
        rows.add(row("DANE DO IMPEKA"));
        rows.add(row());
        rows.add(row(HEADER));
        rows.addAll(List.of(products));
        rows.add(row());
        rows.add(row("Ilość linii: :%06d".formatted(products.length)));
        return workbook(rows);
    }

    /**
     * Minimalny skoroszyt .xlsx. Teksty nagłówka idą przez tabelę współdzieloną (jak w plikach z Excela),
     * pozostałe jako tekst w komórce, a wartości liczbowe jako liczby.
     */
    private static byte[] workbook(List<String[]> rows) throws IOException {
        List<String> shared = new ArrayList<>();
        StringBuilder sheet = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            String[] cells = rows.get(r);
            for (int c = 0; c < cells.length; c++) {
                String ref = (c < 26 ? "" : String.valueOf((char) ('A' + c / 26 - 1))) + (char) ('A' + c % 26)
                        + String.valueOf(r + 1);
                String value = cells[c];
                if (cells == HEADER || cells == PLU_HEADER) {
                    sheet.append("<c r=\"").append(ref).append("\" t=\"s\"><v>").append(shared.size()).append("</v></c>");
                    shared.add(value);
                } else if (value.matches("-?\\d+\\.\\d+|-?[1-9]\\d{0,5}|0")) {
                    sheet.append("<c r=\"").append(ref).append("\"><v>").append(value).append("</v></c>");
                } else {
                    sheet.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t>").append(escape(value))
                            .append("</t></is></c>");
                }
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");

        StringBuilder strings = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        shared.forEach(s -> strings.append("<si><t>").append(escape(s)).append("</t></si>"));
        strings.append("</sst>");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            put(zip, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Mercalys\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            put(zip, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" Target=\"sharedStrings.xml\"/>"
                    + "</Relationships>");
            put(zip, "xl/worksheets/sheet1.xml", sheet.toString());
            put(zip, "xl/sharedStrings.xml", strings.toString());
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
