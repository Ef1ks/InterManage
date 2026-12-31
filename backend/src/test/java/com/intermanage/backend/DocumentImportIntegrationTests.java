package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.w3c.dom.NodeList;

import com.intermanage.backend.auth.security.JwtService;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DocumentImportIntegrationTests {

    /** Nagłówek jak w raporcie "Statystyka: Wejścia/Wyjścia" (z francuskimi znakami). */
    private static final String[] HEADER = {"Code nomenclature", "Libellé nomenclature", "Code fournisseur",
            "Libellé fournisseur", "Date Document", "Type Document", "Numéro document interne",
            "Numéro document fournisseur", "N° ligne", "ITM8", "EAN13", "Libellé article", "Marque", "Unité Mesure",
            "Quantité", "Prix achat FIFO", "Prix Vente actuel", "Prix vente document", "Valeur FIFO",
            "Valeur Vente TTC", "Valeur Vente HT", "TVA", "Valeur TVA", "Marge en valeur", "Marge en %"};
    private static final String STORE_NUMBER = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    private static String storeId;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void printsDocumentsToPdfAndExcelWithNomenclatureSummary() throws Exception {
        Cookie owner = login();
        String liquidation = "PL" + docNumber();
        String delivery = docNumber();
        upload(owner, report(STORE_NUMBER,
                line("PL", liquidation, "0", 1, "2", "-1.5", "-3"),
                withoutSale(line("PL", liquidation, "0", 2, "0", "0", "0")),
                line("PZ", delivery, "F/9/26", 1, "3", "4.49", "13.47")))
                .andExpect(status().isCreated());
        String id = id(storeId, "/pl", liquidation);

        mvc.perform(get(url("/pl/" + id + "/print/pdf")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("protokol-likwidacji-" + liquidation + ".pdf")));

        byte[] excel = mvc.perform(get(url("/pl/" + id + "/print/xlsx")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("protokol-likwidacji-" + liquidation + ".xlsx")))
                .andReturn().getResponse().getContentAsByteArray();
        String sheet = sheet(excel);
        org.assertj.core.api.Assertions.assertThat(sheet)
                .contains("PROTOKÓŁ LIKWIDACJI nr " + liquidation)
                .contains("Podsumowanie według nomenklatury")
                .contains("Pominięto pozycje z ilością 0: 1")
                // Wydanie ma w raporcie zakup z minusem, na wydruku z plusem.
                .contains("<v>3</v>")
                .doesNotContain("<v>-3</v>");

        // Przyjęcie drukuje się jak bon dostawy z systemu sklepu.
        byte[] note = mvc.perform(get(url("/pz/" + id(storeId, "/pz", delivery) + "/print/pdf")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("bon-dostawy-")))
                .andReturn().getResponse().getContentAsByteArray();
        String out = System.getProperty("document.print.out");
        if (out != null) {
            java.nio.file.Files.write(java.nio.file.Path.of(out, "wydruk.xlsx"), excel);
            java.nio.file.Files.write(java.nio.file.Path.of(out, "bon.pdf"), note);
        }
        mvc.perform(get(url("/pl/" + java.util.UUID.randomUUID() + "/print/pdf")).cookie(owner))
                .andExpect(status().isNotFound());
    }

    /** Pierwszy, bo liczy wszystkie przyjęcia sklepu, a pozostałe testy dodają swoje. */
    @Test
    @Order(1)
    void importStoresAllDocumentTypesAndMergesLaterReports() throws Exception {
        Cookie owner = login();
        String a = docNumber();
        String b = docNumber();
        String liquidation = "PL" + docNumber();
        String pressReturn = "ZW" + docNumber();

        upload(owner, report(STORE_NUMBER,
                line("PZ", a, "", 1, "3", "4.49", "13.47"),
                line("PZ", a, "", 2, "0", "2.99", "0"),
                line("PZ", b, "F/016441/26", 1, "12", "1.5", "18"),
                // Likwidacja: każda linia od innego dostawcy.
                line("PL", liquidation, "0", 36, "1", "-3.85", "-3.85"),
                withSupplier(line("PL", liquidation, "0", 37, "2", "-1", "-2"), "108", "RADIX-BIS Sp. z o.o."),
                // Zwrot prasy: wszystkie linie z numerem 1, różne ITM8.
                line("ZW", pressReturn, "0", 1, "2", "-3.09", "-6.18"),
                withItm8(line("ZW", pressReturn, "0", 1, "5", "-3.42", "-17.1"), "0000099007468"),
                line("XX", "XX0000120261022", "0", 1, "1", "1", "1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalLines").value(8))
                .andExpect(jsonPath("$.savedLines").value(7))
                .andExpect(jsonPath("$.createdCount").value(4))
                .andExpect(jsonPath("$.skippedLines").value(1))
                .andExpect(jsonPath("$.skippedTypes").value("XX"))
                .andExpect(jsonPath("$.periodFrom").value("2026-10-20"));

        mvc.perform(get(url("")).cookie(owner))
                .andExpect(jsonPath("$.lastReportGeneratedAt").value("2026-10-24T16:10:50"))
                .andExpect(jsonPath("$.types.length()").value(13))
                .andExpect(jsonPath("$.types[0].code").value("PZ"))
                .andExpect(jsonPath("$.types[0].label").value("Przyjęcia towaru"))
                .andExpect(jsonPath("$.types[0].documentCount").value(2))
                .andExpect(jsonPath("$.types[?(@.code == 'PL')].documentCount").value(1))
                .andExpect(jsonPath("$.types[?(@.code == 'RWREP')].documentCount").value(0));
        mvc.perform(get(url("/pl")).cookie(owner))
                .andExpect(jsonPath("$.type.label").value("Likwidacje"))
                .andExpect(jsonPath("$.documents[0].lineCount").value(2))
                .andExpect(jsonPath("$.documents[0].supplierName").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get(url("/zw")).cookie(owner)).andExpect(jsonPath("$.documents[0].lineCount").value(2));
        mvc.perform(get(url("/xx")).cookie(owner)).andExpect(status().isNotFound());

        // Wyszukiwanie, sortowanie i sumy w bazie: numer faktury dostawcy znajduje tylko dokument B, "Razem" liczy się z wyników.
        mvc.perform(get(url("/pz")).param("query", "f/016441").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].number").value(b))
                .andExpect(jsonPath("$.purchaseTotal").value(18))
                .andExpect(jsonPath("$.type.documentCount").value(2));
        mvc.perform(get(url("/pz")).param("sort", "purchase").param("direction", "desc").cookie(owner))
                .andExpect(jsonPath("$.documents[0].number").value(b))
                .andExpect(jsonPath("$.hasMore").value(false));

        String docA = "$.documents[?(@.number == '" + a + "')]";
        mvc.perform(get(url("/pz")).cookie(owner))
                .andExpect(jsonPath("$.lastReportGeneratedAt").value("2026-10-24T16:10:50"))
                .andExpect(jsonPath("$.documents.length()").value(2))
                .andExpect(jsonPath(docA + ".lineCount").value(2))
                .andExpect(jsonPath(docA + ".purchaseValue").value(13.47))
                .andExpect(jsonPath(docA + ".supplierName").value("SCAPR POLSKA SP.Z.O.O."))
                .andExpect(jsonPath(docA + ".supplierDocumentNumber").value(org.hamcrest.Matchers.contains((Object) null)))
                .andExpect(jsonPath("$.documents[?(@.number == '" + b + "')].supplierDocumentNumber").value("F/016441/26"));

        // Kolejny raport z nakładającego się okresu: inna ilość w linii 1, nowy artykuł w linii 3, brak linii 2.
        // Przyjęcie jest faktem: dochodzi tylko nowy artykuł i brakujący numer dokumentu dostawcy.
        upload(owner, report(STORE_NUMBER,
                line("PZ", a, "09516048398", 1, "4", "4.49", "17.96"),
                withItm8(line("PZ", a, "09516048398", 3, "1", "10", "10"), "0000061515427"),
                line("PZ", b, "F/016441/26", 1, "12", "1.5", "18")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdCount").value(0))
                .andExpect(jsonPath("$.updatedCount").value(1));

        String idA = ((String) com.jayway.jsonpath.JsonPath.<List<Object>>read(
                mvc.perform(get(url("/pz")).cookie(owner)).andReturn().getResponse().getContentAsString(),
                docA + ".id").getFirst());
        mvc.perform(get(url("/pz/" + idA)).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(3))
                .andExpect(jsonPath("$.supplierDocumentNumber").value("09516048398"))
                .andExpect(jsonPath("$.lines[0].lineNumber").value(1))
                .andExpect(jsonPath("$.lines[0].quantity").value(3))
                .andExpect(jsonPath("$.lines[0].marginPercent").value(31.5))
                .andExpect(jsonPath("$.lines[2].lineNumber").value(3))
                .andExpect(jsonPath("$.purchaseValue").value(23.47));

        mvc.perform(get(importsUrl()).cookie(owner))
                .andExpect(jsonPath("$[0].updatedCount").value(1))
                .andExpect(jsonPath("$[0].importedBy").isNotEmpty());
    }

    /**
     * PZ 1103300 w 10023: nowszy raport przenumerował linie (artykuły z linii 9-10 dostały 8-9), a import dopisywał
     * je jako nowe linie obok starych, więc artykuły były na bonie dwa razy. Przyjęcie zostaje takie, jak w pierwszym
     * raporcie, także z numerem dokumentu dostawcy, a starszy raport wgrany później też niczego nie zmienia.
     */
    @Test
    void deliveryStaysAsInFirstReportWhenLaterOneRenumbersOrOmitsLines() throws Exception {
        Cookie owner = login();
        String number = docNumber();
        upload(owner, report(STORE_NUMBER, "16/11/2026 - 10:26:08",
                withDate(withItm8(line("PZ", number, "", 8, "3.38", "22.95", "77.57"), "0000099028362"), "16/11/2026"),
                withDate(withItm8(line("PZ", number, "", 9, "3.28", "22.95", "75.28"), "0000099033526"), "16/11/2026"),
                withDate(withItm8(line("PZ", number, "", 10, "2.4", "22.95", "55.08"), "0000099033858"), "16/11/2026")))
                .andExpect(status().isCreated());
        // Nowszy raport: pierwszy artykuł zniknął (na przyjęciu zostaje), pozostałe przesunięte o jeden numer w górę.
        upload(owner, report(STORE_NUMBER, "17/11/2026 - 07:20:59",
                withDate(withItm8(line("PZ", number, "", 8, "3.28", "22.95", "75.28"), "0000099033526"), "16/11/2026"),
                withDate(withItm8(line("PZ", number, "", 9, "2.4", "22.95", "55.08"), "0000099033858"), "16/11/2026")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.updatedCount").value(0));

        String id = id(storeId, "/pz", number);
        mvc.perform(get(url("/pz/" + id)).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(3))
                .andExpect(jsonPath("$.lines[*].itm8").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "0000099028362", "0000099033526", "0000099033858")))
                .andExpect(jsonPath("$.lines[*].lineNumber").value(org.hamcrest.Matchers.contains(8, 9, 10)))
                .andExpect(jsonPath("$.purchaseValue").value(207.93));

        // Starszy raport wgrany później tylko dopisuje swoje linie, niczego nie zdejmuje.
        upload(owner, report(STORE_NUMBER, "15/11/2026 - 08:00:00",
                withDate(withItm8(line("PZ", number, "", 8, "3.38", "22.95", "77.57"), "0000099028362"), "16/11/2026")))
                .andExpect(status().isCreated());
        mvc.perform(get(url("/pz/" + id)).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(3));
    }

    /**
     * Zbiorczy raport z 11.12.2026 (10023) nie miał części artykułów z przyjęć sprzed tygodni, a były na fakturze.
     * Artykuł zostaje więc na przyjęciu, a ten sam artykuł pod innym numerem nie dochodzi drugi raz.
     */
    @Test
    void articleMissingInMuchLaterReportStaysOnDelivery() throws Exception {
        Cookie owner = login();
        String number = docNumber();
        upload(owner, report(STORE_NUMBER, "18/11/2026 - 19:15:18",
                withDate(withItm8(line("PZ", number, "", 1, "50", "20.39", "1019.5"), "0000099027470"), "18/11/2026"),
                withDate(withItm8(line("PZ", number, "", 2, "40", "18.87", "754.8"), "0000099027471"), "18/11/2026")))
                .andExpect(status().isCreated());
        upload(owner, report(STORE_NUMBER, "11/12/2026 - 12:23:05",
                withDate(withItm8(line("PZ", number, "", 1, "40", "18.87", "754.8"), "0000099027471"), "18/11/2026")))
                .andExpect(status().isCreated());

        String id = id(storeId, "/pz", number);
        mvc.perform(get(url("/pz/" + id)).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(2))
                .andExpect(jsonPath("$.lines[*].itm8").value(
                        org.hamcrest.Matchers.containsInAnyOrder("0000099027470", "0000099027471")))
                .andExpect(jsonPath("$.purchaseValue").value(1774.3));
    }

    /** Likwidację można wygenerować ponownie, więc artykuł, którego już na niej nie ma, wypada; ze starej nie. */
    @Test
    void articleLeavesRegeneratedWriteOffOnlyInFirstDays() throws Exception {
        Cookie owner = login();
        for (String[] generated : new String[][] {{"20/11/2026 - 06:00:00", "1"}, {"11/12/2026 - 12:23:05", "2"}}) {
            String number = "PL" + docNumber();
            upload(owner, report(STORE_NUMBER, "18/11/2026 - 19:15:18",
                    withDate(withItm8(line("PL", number, "", 1, "1", "-2", "-2"), "0000099027470"), "18/11/2026"),
                    withDate(withItm8(line("PL", number, "", 2, "1", "-3", "-3"), "0000099027471"), "18/11/2026")))
                    .andExpect(status().isCreated());
            upload(owner, report(STORE_NUMBER, generated[0],
                    withDate(withItm8(line("PL", number, "", 1, "1", "-3", "-3"), "0000099027471"), "18/11/2026")))
                    .andExpect(status().isCreated());
            mvc.perform(get(url("/pl/" + id(storeId, "/pl", number))).cookie(owner))
                    .andExpect(jsonPath("$.lineCount").value(Integer.parseInt(generated[1])));
        }
    }

    /**
     * 10023, 31.12.2026: ręczny raport z poprzedniego dnia wgrany po porannym cofał ceny na likwidacjach i MM.
     * Starszy raport dopisuje tylko artykuł, którego dokument nie zna, i nie przywraca zdjętego nowszym raportem.
     */
    @Test
    void olderReportUploadedLaterOnlyAddsUnknownArticles() throws Exception {
        Cookie owner = login();
        String number = "PL" + docNumber();
        upload(owner, report(STORE_NUMBER, "18/11/2026 - 06:00:00",
                withDate(withItm8(line("PL", number, "", 1, "1", "-2", "-2"), "0000099027470"), "18/11/2026"),
                withDate(withItm8(line("PL", number, "", 2, "1", "-3", "-3"), "0000099027471"), "18/11/2026")))
                .andExpect(status().isCreated());
        // Nowszy raport: pierwszy artykuł wypadł, drugi ma nowy numer linii i ilość.
        upload(owner, report(STORE_NUMBER, "19/11/2026 - 06:00:00",
                withDate(withItm8(line("PL", number, "", 1, "2", "-3", "-6"), "0000099027471"), "18/11/2026")))
                .andExpect(status().isCreated());
        // Starszy, wgrany na końcu: ma też artykuł, którego na dokumencie nigdy nie było.
        byte[] older = report(STORE_NUMBER, "18/11/2026 - 17:24:50",
                withDate(withItm8(line("PL", number, "", 1, "1", "-2", "-2"), "0000099027470"), "17/11/2026"),
                withDate(withItm8(line("PL", number, "", 2, "1", "-3", "-3"), "0000099027471"), "17/11/2026"),
                withDate(withItm8(line("PL", number, "", 3, "1", "-5", "-5"), "0000099027472"), "17/11/2026"));
        upload(owner, older).andExpect(status().isCreated()).andExpect(jsonPath("$.updatedCount").value(1));
        upload(owner, older).andExpect(status().isCreated()).andExpect(jsonPath("$.updatedCount").value(0));

        String id = id(storeId, "/pl", number);
        mvc.perform(get(url("/pl/" + id)).cookie(owner))
                .andExpect(jsonPath("$.lines[*].itm8").value(
                        org.hamcrest.Matchers.containsInAnyOrder("0000099027471", "0000099027472")))
                .andExpect(jsonPath("$.documentDate").value(org.hamcrest.Matchers.startsWith("2026-11-18")))
                .andExpect(jsonPath("$.purchaseValue").value(-11));

        // Ostatni raport dokumentu to dalej ten z 19.11, więc raport z 18.11 wieczorem nadal jest starszy.
        assertThat(jdbc.queryForObject("select i.report_generated_at::text from documents d join document_imports i "
                + "on i.id = d.last_import_id where d.id = ?::uuid", String.class, id))
                .isEqualTo("2026-11-19 06:00:00");

        // Nowszy raport poprawia dalej.
        upload(owner, report(STORE_NUMBER, "20/11/2026 - 06:00:00",
                withDate(withItm8(line("PL", number, "", 1, "3", "-3", "-9"), "0000099027471"), "18/11/2026"),
                withDate(withItm8(line("PL", number, "", 3, "1", "-5", "-5"), "0000099027472"), "18/11/2026")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.updatedCount").value(1));
        mvc.perform(get(url("/pl/" + id)).cookie(owner)).andExpect(jsonPath("$.purchaseValue").value(-14));
    }

    /** V344 oddaje artykuły zdjęte z przyjęcia, a likwidacji wygenerowanej ponownie następnego dnia nie rusza. */
    @Test
    void migrationRestoresArticlesRemovedByMuchLaterReport() throws Exception {
        Cookie owner = login();
        String receipt = docNumber();
        String writeOff = "PL" + docNumber();
        for (String number : List.of(receipt, writeOff)) {
            String type = number.equals(receipt) ? "PZ" : "PL";
            upload(owner, report(STORE_NUMBER, "19/11/2026 - 06:00:00",
                    withDate(withItm8(line(type, number, "", 1, "50", "20.39", "1019.5"), "0000099027470"), "18/11/2026"),
                    withDate(withItm8(line(type, number, "", 2, "40", "18.87", "754.8"), "0000099027471"), "18/11/2026")))
                    .andExpect(status().isCreated());
            // Stan sprzed poprawki: pierwszy artykuł zdjęty z dokumentu, sumy bez niego.
            String columns = "id, document_id, line_number, nomenclature_code, nomenclature_name, itm8, ean, name, brand, "
                    + "unit, quantity, purchase_price, sale_price_current, sale_price_document, purchase_value, "
                    + "sale_value_gross, sale_value_net, vat_rate, vat_value, margin_value, margin_percent, "
                    + "supplier_code, supplier_name";
            String document = "(select id from documents where number = ? and store_id = ?::uuid)";
            jdbc.update("insert into document_lines_replaced (" + columns + ", replaced_import_id) select " + columns
                    + ", (select last_import_id from documents where id = document_id) from document_lines "
                    + "where line_number = 1 and document_id = " + document, number, storeId);
            jdbc.update("delete from document_lines where line_number = 1 and document_id = " + document, number, storeId);
            jdbc.update("update documents set line_count = 1, purchase_value = 754.8 where id = " + document,
                    number, storeId);
        }

        jdbc.execute(new org.springframework.core.io.ClassPathResource(
                "db/migration/V344__restore_document_lines.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));

        mvc.perform(get(url("/pz/" + id(storeId, "/pz", receipt))).cookie(owner))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lineCount").value(2))
                .andExpect(jsonPath("$.supplierName").value("SCAPR POLSKA SP.Z.O.O."))
                .andExpect(jsonPath("$.purchaseValue").value(1774.3));
        mvc.perform(get(url("/pl/" + id(storeId, "/pl", writeOff))).cookie(owner))
                .andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.purchaseValue").value(754.8));
    }

    @Test
    void listsDocumentsInPagesOfOneHundred() throws Exception {
        Cookie owner = login();
        String[][] lines = new String[101][];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = line("WZ", "WZ%04d".formatted(i), "0", 1, "1", "1", "1");
        }
        upload(owner, report(STORE_NUMBER, lines)).andExpect(status().isCreated());

        // Domyślnie od najwyższego numeru.
        mvc.perform(get(url("/wz")).cookie(owner))
                .andExpect(jsonPath("$.documents.length()").value(100))
                .andExpect(jsonPath("$.documents[0].number").value("WZ0100"))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.matchingCount").value(101))
                .andExpect(jsonPath("$.purchaseTotal").value(101));
        mvc.perform(get(url("/wz")).param("page", "1").cookie(owner))
                .andExpect(jsonPath("$.documents.length()").value(1))
                .andExpect(jsonPath("$.documents[0].number").value("WZ0000"))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    void rejectsReportOfAnotherStoreBrokenLinesAndIncompleteFile() throws Exception {
        Cookie owner = login();

        upload(owner, report("10023", line("PZ", docNumber(), "", 1, "1", "1", "1")))
                .andExpect(status().isConflict());

        upload(owner, report(STORE_NUMBER, line("PZ", docNumber(), "", 1, "1", "1", "1"),
                withItm8(line("PZ", docNumber(), "", 1, "1", "1", "1"), "ABC")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.rowErrorCount").value(1));

        // Ta sama linia drugi raz z innymi liczbami: to część tej linii, więc ilości i wartości się sumują.
        String number = docNumber();
        upload(owner, report(STORE_NUMBER, line("RWPO", number, "", 1, "1", "1", "1"), line("RWPO", number, "", 1, "2", "1", "2")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalLines").value(2))
                .andExpect(jsonPath("$.savedLines").value(1));
        String splitId = ((String) com.jayway.jsonpath.JsonPath.<List<Object>>read(
                mvc.perform(get(url("/rwpo")).cookie(owner)).andReturn().getResponse().getContentAsString(),
                "$.documents[?(@.number == '" + number + "')].id").getFirst());
        mvc.perform(get(url("/rwpo/" + splitId)).cookie(owner))
                .andExpect(jsonPath("$.lineCount").value(1))
                .andExpect(jsonPath("$.lines[0].quantity").value(3))
                .andExpect(jsonPath("$.lines[0].purchaseValue").value(3))
                .andExpect(jsonPath("$.lines[0].saleValueGross").value(9.98));

        // Kod dostawcy z dwiema nazwami: raport podwaja linię, różni się tylko nazwa, więc zostaje pierwsza.
        String doubled = docNumber();
        upload(owner, report(STORE_NUMBER, withSupplier(line("PPP", doubled, "", 1, "12", "0", "0"), "90", "NORIMPEX SP Z O.O."),
                withSupplier(line("PPP", doubled, "", 1, "12", "0", "0"), "90", "LACOSTA SP Z O.O.")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalLines").value(2))
                .andExpect(jsonPath("$.savedLines").value(1));

        List<String[]> rows = reportRows(STORE_NUMBER, 5, List.<String[]>of(line("PZ", docNumber(), "", 1, "1", "1", "1")));
        upload(owner, workbook(rows)).andExpect(status().isBadRequest());

        // Okres bez dokumentów: raport ma sam nagłówek (z tabelą albo bez), a import zapisuje jego okres.
        upload(owner, workbook(reportRows(STORE_NUMBER, 1, List.of())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalLines").value(0));
        List<String[]> withoutTable = new ArrayList<>(reportRows(STORE_NUMBER, 0, List.of()).subList(0, 5));
        upload(owner, workbook(withoutTable)).andExpect(status().isCreated());
        // Bez okresu nie wiadomo, co sprawdzono, więc pusty plik dalej jest błędem.
        upload(owner, workbook(List.<String[]>of(new String[] {"TRYTOMA  Sp. z o.o. - " + STORE_NUMBER}, HEADER)))
                .andExpect(status().isBadRequest());

        mvc.perform(multipart(importsUrl())
                        .file(new MockMultipartFile("file", "dokumenty.xlsx", "application/octet-stream", "nie excel".getBytes()))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void correctionsAttachedToDeliveryCorrectItsValuesAndDeliveryNote() throws Exception {
        Cookie owner = login();
        // Własny sklep: inne testy wgrywają korekty od tego samego dostawcy.
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String store = createStore(number, "Sklep korekt");
        String delivery = docNumber() + "00";
        String otherSupplierDelivery = docNumber() + "00";
        String storeError = "PK" + docNumber();
        String supplierCorrection = "WZ" + docNumber();
        String itemA = "0000099042772";
        String itemB = "0000099042773";
        String itemC = "0000099042774";

        upload(owner, store, report(number,
                withItm8(amounts(line("PZ", delivery, "F/1/26", 1, "960", "1.99", "1910.4")), itemA),
                withItm8(amounts(line("PZ", delivery, "F/1/26", 2, "1344", "1.99", "2674.56")), itemB),
                withSupplier(line("PZ", otherSupplierDelivery, "F/2/26", 1, "1", "1", "1"), "108", "RADIX-BIS"),
                // Korekta błędu sklepu: przyszło mniej B, za to więcej A i artykuł C, którego nie było w przyjęciu.
                withItm8(amounts(correction(line("PK", storeError, "", 1, "192", "1.99", "382.08"))), itemA),
                withItm8(amounts(correction(line("PK", storeError, "", 2, "-576", "1.99", "-1146.24"))), itemB),
                withItm8(amounts(correction(line("PK", storeError, "", 3, "384", "1.99", "764.16"))), itemC),
                // Korekta od dostawcy: obniżka ceny B, bez zmiany ilości.
                withItm8(amounts(correction(line("WZ", supplierCorrection, "FK/7/26", 1, "0", "1.5", "-100"))), itemB)))
                .andExpect(status().isCreated());

        String deliveryId = id(store, "/pz", delivery);
        String otherId = id(store, "/pz", otherSupplierDelivery);
        String storeErrorId = id(store, "/pk", storeError);
        String supplierCorrectionId = id(store, "/wz", supplierCorrection);

        // Podpowiedzi: tylko korekty tego dostawcy, najpierw ta z największą liczbą wspólnych artykułów.
        mvc.perform(get(url(store, "/pz/" + deliveryId + "/corrections/candidates")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].number").value(storeError))
                .andExpect(jsonPath("$[0].commonItems").value(2))
                .andExpect(jsonPath("$[0].commonArticles.length()").value(2))
                .andExpect(jsonPath("$[0].commonArticles[0].itm8").isNotEmpty())
                .andExpect(jsonPath("$[0].commonArticles[0].candidateQuantity").isNumber())
                .andExpect(jsonPath("$[0].commonArticles[0].documentQuantity").isNumber())
                .andExpect(jsonPath("$[1].number").value(supplierCorrection));
        mvc.perform(get(url(store, "/wz/" + supplierCorrectionId + "/corrections/candidates")).cookie(owner))
                .andExpect(jsonPath("$[0].number").value(delivery))
                .andExpect(jsonPath("$[?(@.number == '" + otherSupplierDelivery + "')]").isEmpty());

        // Przypięcie z obu stron: korekta błędu sklepu z przyjęcia, korekta od dostawcy z korekty.
        mvc.perform(post(url(store, "/pz/" + deliveryId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + storeErrorId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.corrections.length()").value(1));
        mvc.perform(post(url(store, "/wz/" + supplierCorrectionId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + deliveryId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correctionOf.number").value(delivery));

        // Korekta poprawia jedno przyjęcie, a przyjęcie innego dostawcy odpada.
        mvc.perform(post(url(store, "/pz/" + otherId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + storeErrorId + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(url(store, "/pk/" + storeErrorId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + otherId + "\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(get(url(store, "/pz/" + deliveryId)).cookie(owner))
                .andExpect(jsonPath("$.purchaseValue").value(4584.96))
                .andExpect(jsonPath("$.correctionTotals.count").value(2))
                .andExpect(jsonPath("$.correctionTotals.purchaseValue").value(4484.96))
                .andExpect(jsonPath("$.corrected.purchaseValue").value(4484.96))
                .andExpect(jsonPath("$.corrected.lines.length()").value(3))
                .andExpect(jsonPath("$.corrected.lines[0].quantity").value(1152))
                .andExpect(jsonPath("$.corrected.lines[0].originalQuantity").value(960))
                .andExpect(jsonPath("$.corrected.lines[1].quantity").value(768))
                .andExpect(jsonPath("$.corrected.lines[1].purchaseValue").value(1428.32))
                .andExpect(jsonPath("$.corrected.lines[1].purchasePrice").value(1.8598))
                .andExpect(jsonPath("$.corrected.lines[1].corrected").value(true))
                .andExpect(jsonPath("$.corrected.lines[2].itm8").value(itemC))
                .andExpect(jsonPath("$.corrected.lines[2].lineNumber").value(3))
                .andExpect(jsonPath("$.corrected.lines[2].originalQuantity").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get(url(store, "/pz")).param("query", delivery).cookie(owner))
                .andExpect(jsonPath("$.documents[0].correctionTotals.count").value(2))
                .andExpect(jsonPath("$.documents[0].correctionTotals.purchaseValue").value(4484.96));
        mvc.perform(get(url(store, "/pk")).param("query", storeError).cookie(owner))
                .andExpect(jsonPath("$.documents[0].correctionOf.number").value(delivery));

        byte[] pdf = mvc.perform(get(url(store, "/pz/" + deliveryId + "/delivery-note")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentType("application/pdf"))
                .andReturn().getResponse().getContentAsByteArray();
        org.assertj.core.api.Assertions.assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        mvc.perform(get(url(store, "/pk/" + storeErrorId + "/delivery-note")).cookie(owner))
                .andExpect(status().isBadRequest());

        // Filtry listy: przypięte korekty, faktura (sklep bez KSeF i bez przypiętych), artykuł w liniach.
        mvc.perform(get(url(store, "/pz")).param("corrections", "with").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].number").value(delivery));
        mvc.perform(get(url(store, "/pz")).param("corrections", "without").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].number").value(otherSupplierDelivery));
        mvc.perform(get(url(store, "/pz")).param("invoice", "with").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(0));
        mvc.perform(get(url(store, "/pz")).param("invoice", "without").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(2));
        mvc.perform(get(url(store, "/pz")).param("product", "kanapka sonko").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(2));
        mvc.perform(get(url(store, "/pz")).param("product", itemB).cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].number").value(delivery));
        mvc.perform(get(url(store, "/pz")).param("product", "kanapka rogal").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(0));

        // Raport przyjęć za okres: wiersz przyjęcia z korektami (opisanymi numerem faktury korygującej), pod nim zakup
        // po korektach według rejonów.
        byte[] report = mvc.perform(get(url(store, "/pz/period-report")).param("from", "2026-10-21")
                        .param("to", "2026-10-21").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("przyjecia-2026-10-21-2026-10-21.xlsx")))
                .andReturn().getResponse().getContentAsByteArray();
        // Grupy rejonów otwierają się zwinięte.
        org.assertj.core.api.Assertions.assertThat(sheet(report)).contains(
                ">21.10.2026<", ">" + delivery.substring(0, delivery.length() - 2) + "<", ">F/1/26<", ">F/2/26<",
                "brak nr faktury (Korekta błędu sklepu " + storeError, "; FK/7/26<",
                "<v>4584.96</v>", "<v>4484.96</v>", "<v>-100</v>", "outlineLevel=\"1\" hidden=\"1\"",
                "collapsed=\"1\"", ">01<", ">2 przyjęcia<", "Podgląd wygenerowany")
                .doesNotContain("Korekta od dostawcy " + supplierCorrection, "Pominięci dostawcy");

        // Pomijani dostawcy: ich przyjęć nie ma w raporcie, a lista trafia do stopki i do zamknięcia.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url(store, "/pz/report-excluded-suppliers")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"supplierCodes\":[\"999\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url(store, "/pz/report-excluded-suppliers")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"supplierCodes\":[\"108\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.excludedSuppliers.length()").value(1))
                .andExpect(jsonPath("$.excludedSuppliers[0].code").value("108"))
                .andExpect(jsonPath("$.excludedSuppliers[0].name").value("RADIX-BIS"));
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(get(url(store, "/pz/period-report"))
                        .param("from", "2026-10-21").param("to", "2026-10-21").cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains(">1 przyjęcie<", "Pominięci dostawcy: 108 RADIX-BIS").doesNotContain(">F/2/26<");

        // Zamknięcie okresu: nie może nachodzić na inne ani sięgać w przyszłość.
        String closing = com.jayway.jsonpath.JsonPath.read(mvc.perform(post(url(store, "/pz/report-closings"))
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":\"2026-10-21\",\"to\":\"2026-10-21\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(url(store, "/pz/report-closings")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"from\":\"2026-10-01\",\"to\":\"2026-10-21\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post(url(store, "/pz/report-closings")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"from\":\"2099-01-01\",\"to\":\"2099-01-02\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.closings.length()").value(1))
                .andExpect(jsonPath("$.closings[0].cancellable").value(true))
                .andExpect(jsonPath("$.pendingChanges").value(0));

        // Lista przyjęć: zamknięte w raporcie (z okresem) i jeszcze nie; ukryci dostawcy znikają z listy i sum.
        mvc.perform(get(url(store, "/pz")).param("closed", "with").cookie(owner))
                .andExpect(jsonPath("$.documents.length()").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(deliveryId))
                .andExpect(jsonPath("$.documents[0].reportClosing.id").value(closing))
                .andExpect(jsonPath("$.documents[0].reportClosing.periodFrom").value("2026-10-21"));
        mvc.perform(get(url(store, "/pz")).param("closed", "without").cookie(owner))
                .andExpect(jsonPath("$.documents.length()").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(otherId))
                .andExpect(jsonPath("$.documents[0].reportClosing").isEmpty());
        mvc.perform(get(url(store, "/pz")).param("hiddenSuppliers", "108").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(deliveryId));
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/report-closings/" + closing + "/xlsx")).cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()))
                .contains("<v>4484.96</v>", "Korekta błędu sklepu " + storeError, "Raport zamknięty",
                        "Pominięci dostawcy: 108 RADIX-BIS")
                .doesNotContain(">F/2/26<");
        mvc.perform(get(url(store, "/pz/period-report")).param("from", "2026-10-21").param("to", "2026-10-20")
                        .cookie(owner))
                .andExpect(status().isBadRequest());
        mvc.perform(get(url(store, "/pz/period-report")).param("from", "2020-01-01").param("to", "2026-10-21")
                        .cookie(owner))
                .andExpect(status().isBadRequest());

        // Odpięcie to znacznik; ponowne przypięcie przywraca korektę.
        mvc.perform(delete(url(store, "/pz/" + deliveryId + "/corrections/" + storeErrorId)).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correctionTotals.count").value(1))
                .andExpect(jsonPath("$.corrected.lines.length()").value(2));
        mvc.perform(get(url(store, "/pz/" + deliveryId + "/corrections/candidates")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].number").value(storeError));

        // Odpięcie korekty po zamknięciu nie zmienia zamkniętego raportu, tylko czeka na następny.
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.pendingChanges").value(1))
                .andExpect(jsonPath("$.closings[0].pendingChanges").value(1));
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/report-closings/" + closing + "/xlsx")).cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains("Korekta błędu sklepu " + storeError).doesNotContain("Zmiany w zamkniętych okresach");
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/period-report/changes")).cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()))
                .contains("Zmiany w zamkniętych okresach", "odpięte: brak nr faktury (Korekta błędu sklepu " + storeError,
                        "Okres 21.10.2026 - 21.10.2026");
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(get(url(store, "/pz/period-report"))
                        .param("from", "2026-10-22").param("to", "2026-10-22").cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains("Brak przyjęć towaru w okresie 22.10.2026", "Zmiany w zamkniętych okresach");

        // Następne zamknięcie przejmuje zmianę; cofnąć można tylko ostatnie, a przywrócić - gdy nic po nim nie zamknięto.
        String next = com.jayway.jsonpath.JsonPath.read(mvc.perform(post(url(store, "/pz/report-closings"))
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":\"2026-10-22\",\"to\":\"2026-10-22\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.pendingChanges").value(0));
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/report-closings/" + next + "/xlsx")).cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains("Zmiany w zamkniętych okresach", "odpięte: brak nr faktury (Korekta błędu sklepu " + storeError);
        mvc.perform(delete(url(store, "/pz/report-closings/" + closing)).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(delete(url(store, "/pz/report-closings/" + next)).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.closings.length()").value(1))
                .andExpect(jsonPath("$.pendingChanges").value(1));
        mvc.perform(post(url(store, "/pz/report-closings/" + next + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.pendingChanges").value(0));

        // Faktura spoza KSeF: dostawca z listy i numer wpisany ręcznie; raport opisuje nią korektę.
        String supplier = com.jayway.jsonpath.JsonPath.read(mvc.perform(post("/api/stores/" + store + "/suppliers")
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Piekarnia bez KSeF\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String manualInvoice = com.jayway.jsonpath.JsonPath.read(mvc.perform(
                        post(url(store, "/pk/" + storeErrorId + "/manual-invoices")).cookie(owner).with(csrf())
                                .contentType(MediaType.APPLICATION_JSON).content("{\"supplierId\":\"" + supplier
                                        + "\",\"invoiceNumber\":\" KP/5/26 \",\"issueDate\":\"2026-10-23\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.manualInvoiceAllowed").value(true))
                .andExpect(jsonPath("$.manualInvoices[0].invoiceNumber").value("KP/5/26"))
                .andExpect(jsonPath("$.manualInvoices[0].supplierName").value("Piekarnia bez KSeF"))
                .andReturn().getResponse().getContentAsString(), "$.manualInvoices[0].id");
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/report-closings/" + next + "/xlsx")).cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains("odpięte: KP/5/26 z 23.10.2026");
        // Przyjęcie ma jedną fakturę; z ręczną liczy się jako przyjęcie z fakturą.
        String invoiceJson = "{\"supplierId\":\"" + supplier + "\",\"invoiceNumber\":\"F/9/26\"}";
        mvc.perform(post(url(store, "/pz/" + otherId + "/manual-invoices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(invoiceJson))
                .andExpect(status().isOk());
        mvc.perform(post(url(store, "/pz/" + otherId + "/manual-invoices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"" + supplier + "\",\"invoiceNumber\":\"F/10/26\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get(url(store, "/pz")).param("invoice", "with").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].manualInvoices[0].invoiceNumber").value("F/9/26"));
        // Do innych dokumentów niż przyjęcia i ich korekty faktury się nie wpisuje; usunięcie to znacznik.
        mvc.perform(post(url(store, "/ppp/" + otherId + "/manual-invoices")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(invoiceJson))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(url(store, "/pk/" + storeErrorId + "/manual-invoices/" + manualInvoice)).cookie(owner)
                        .with(csrf()))
                .andExpect(jsonPath("$.manualInvoices.length()").value(0));
        mvc.perform(post(url(store, "/pk/" + storeErrorId + "/manual-invoices/" + manualInvoice + "/restore"))
                        .cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.manualInvoices.length()").value(1));

        // Plik faktury: PDF rozpoznany po treści, nie po nazwie; wymiana i usunięcie to znacznik.
        String fileUrl = url(store, "/pk/" + storeErrorId + "/manual-invoices/" + manualInvoice + "/file");
        byte[] invoicePdf = "%PDF-1.4\n% faktura\n".getBytes(StandardCharsets.US_ASCII);
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, fileUrl)
                        .file(new MockMultipartFile("file", "C:\\skany\\faktura.txt", "text/plain", invoicePdf))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.manualInvoices[0].file.fileName").value("faktura.txt"))
                .andExpect(jsonPath("$.manualInvoices[0].file.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.manualInvoices[0].file.sizeBytes").value(invoicePdf.length));
        mvc.perform(get(fileUrl).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        org.assertj.core.api.Assertions.assertThat(mvc.perform(get(fileUrl).cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()).isEqualTo(invoicePdf);
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, fileUrl)
                        .file(new MockMultipartFile("file", "faktura.pdf", "application/pdf",
                                "<html>".getBytes(StandardCharsets.US_ASCII)))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isBadRequest());
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0};
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, fileUrl)
                        .file(new MockMultipartFile("file", "", "image/png", png)).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.manualInvoices[0].file.fileName").value("faktura.png"));
        mvc.perform(delete(fileUrl).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.manualInvoices[0].file").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get(fileUrl).cookie(owner)).andExpect(status().isNotFound());
        mvc.perform(post(fileUrl + "/restore").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.manualInvoices[0].file.contentType").value("image/png"));
    }

    /** Arkusz z pliku .xlsx (XML pierwszego arkusza). */
    private static String sheet(byte[] xlsx) throws java.io.IOException {
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(xlsx))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }

    @Test
    void deliveryMarkedAsErrorLeavesListsAndReportsAndCanBeRestored() throws Exception {
        Cookie owner = login();
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String store = createStore(number, "Sklep błędnych przyjęć");
        String kept = docNumber() + "00";
        String wrong = docNumber() + "00";
        String supplierCorrection = "WZ" + docNumber();
        upload(owner, store, report(number,
                amounts(line("PZ", kept, "F/10/26", 1, "10", "2", "20")),
                amounts(line("PZ", wrong, "F/11/26", 1, "10", "3", "30")),
                amounts(correction(line("WZ", supplierCorrection, "FK/1/26", 1, "0", "1", "-5")))))
                .andExpect(status().isCreated());
        String keptId = id(store, "/pz", kept);
        String wrongId = id(store, "/pz", wrong);
        String correctionId = id(store, "/wz", supplierCorrection);

        String closing = com.jayway.jsonpath.JsonPath.read(mvc.perform(post(url(store, "/pz/report-closings"))
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":\"2026-10-21\",\"to\":\"2026-10-21\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");

        // Tylko przyjęcie można oznaczyć jako błąd.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put(url(store, "/wz/" + correctionId + "/error")).cookie(owner).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put(url(store, "/pz/" + wrongId + "/error")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorMarkable").value(true))
                .andExpect(jsonPath("$.errorMarkedAt").isNotEmpty())
                .andExpect(jsonPath("$.errorMarkedBy").isNotEmpty());

        // Znika z listy, licznika i podpowiedzi korekt; filtr pokazuje tylko oznaczone, a adres dokumentu działa.
        mvc.perform(get(url(store, "/pz")).cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.type.documentCount").value(1))
                .andExpect(jsonPath("$.purchaseTotal").value(20))
                .andExpect(jsonPath("$.documents[0].id").value(keptId));
        mvc.perform(get(url(store, "/pz")).param("markedAsError", "true").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(wrongId))
                .andExpect(jsonPath("$.documents[0].errorMarkedAt").isNotEmpty());
        mvc.perform(get(url(store, "")).cookie(owner))
                .andExpect(jsonPath("$.types[?(@.code == 'PZ')].documentCount").value(1));
        mvc.perform(get(url(store, "/wz/" + correctionId + "/corrections/candidates")).cookie(owner))
                .andExpect(jsonPath("$[?(@.number == '" + wrong + "')]").isEmpty())
                .andExpect(jsonPath("$[?(@.number == '" + kept + "')]").isNotEmpty());
        mvc.perform(get(url(store, "/pz/" + wrongId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorMarkedAt").isNotEmpty());

        // Raport przyjęć: nie ma go w okresie, a zamknięty raport dostaje zmianę, która go zdejmuje.
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(get(url(store, "/pz/period-report"))
                        .param("from", "2026-10-21").param("to", "2026-10-21").cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains(">1 przyjęcie<", ">F/10/26<").doesNotContain(">F/11/26<");
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.pendingChanges").value(1));
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/period-report/changes")).cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains("przyjęcie oznaczone jako błąd", "<v>-30</v>");
        String next = com.jayway.jsonpath.JsonPath.read(mvc.perform(post(url(store, "/pz/report-closings"))
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":\"2026-10-22\",\"to\":\"2026-10-22\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        org.assertj.core.api.Assertions.assertThat(sheet(mvc.perform(
                        get(url(store, "/pz/report-closings/" + next + "/xlsx")).cookie(owner))
                .andReturn().getResponse().getContentAsByteArray()))
                .contains("przyjęcie oznaczone jako błąd", "<v>-30</v>");
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.pendingChanges").value(0));

        // Cofnięcie: przyjęcie wraca na listę, a raporty dostają je z powrotem jako zmianę.
        mvc.perform(delete(url(store, "/pz/" + wrongId + "/error")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorMarkedAt").isEmpty());
        mvc.perform(get(url(store, "/pz")).cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(2))
                .andExpect(jsonPath("$.type.documentCount").value(2));
        mvc.perform(get(url(store, "/pz/report-closings")).cookie(owner))
                .andExpect(jsonPath("$.pendingChanges").value(1));
        org.assertj.core.api.Assertions.assertThat(closing).isNotBlank();
    }

    @Test
    void transferCorrectedByTransferWithPlusValues() throws Exception {
        Cookie owner = login();
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String store = createStore(number, "Sklep poprawek MM");
        String wrong = "MM" + docNumber();
        String other = "MM" + docNumber();
        String fix = "MM" + docNumber();
        String secondFix = "MM" + docNumber();
        String itemA = "0000099042775";
        String itemB = "0000099042776";

        // Zwykły MM ma ilość na plus i zakup na minus; poprawa odwrotnie, często w podwójnej ilości (zła strona).
        upload(owner, store, report(number,
                withItm8(amounts(line("MM", wrong, "", 1, "48", "-24", "-1152")), itemA),
                withItm8(amounts(line("MM", other, "", 1, "1", "-5", "-5")), itemB),
                withItm8(amounts(correction(line("MM", fix, "", 1, "-96", "-24", "2304"))), itemA),
                withSupplier(withItm8(amounts(correction(line("MM", secondFix, "", 1, "-2", "-5", "10"))), itemB),
                        "108", "RADIX-BIS")))
                .andExpect(status().isCreated());
        String wrongId = id(store, "/mm", wrong);
        String otherId = id(store, "/mm", other);
        String fixId = id(store, "/mm", fix);
        String secondFixId = id(store, "/mm", secondFix);

        mvc.perform(get(url(store, "/mm/" + wrongId)).cookie(owner))
                .andExpect(jsonPath("$.correctable").value(true))
                .andExpect(jsonPath("$.attachableToDelivery").value(false));
        mvc.perform(get(url(store, "/mm/" + fixId)).cookie(owner))
                .andExpect(jsonPath("$.correctable").value(false))
                .andExpect(jsonPath("$.attachableToDelivery").value(true));

        // Podpowiedzi: same dokumenty na plus, najpierw ze wspólnymi artykułami, także od innego dostawcy.
        mvc.perform(get(url(store, "/mm/" + wrongId + "/corrections/candidates")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].number").value(fix))
                .andExpect(jsonPath("$[0].commonItems").value(1));
        mvc.perform(get(url(store, "/mm/" + fixId + "/corrections/candidates")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].number").value(wrong));

        // Dwa dokumenty na minus nie tworzą pary, inny dostawca nie przeszkadza.
        mvc.perform(post(url(store, "/mm/" + wrongId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + otherId + "\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(url(store, "/mm/" + wrongId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + fixId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correctionTotals.purchaseValue").value(1152))
                .andExpect(jsonPath("$.corrected.lines[0].quantity").value(-48))
                .andExpect(jsonPath("$.corrected.lines[0].originalQuantity").value(48));
        mvc.perform(post(url(store, "/mm/" + secondFixId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + wrongId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correctionOf.number").value(wrong));
        mvc.perform(get(url(store, "/mm/" + wrongId)).cookie(owner))
                .andExpect(jsonPath("$.corrections.length()").value(2))
                .andExpect(jsonPath("$.corrected.lines.length()").value(2));

        // Poprawa należy do jednego ruchu; wolne podpowiedzi nie pokazują już przypiętych.
        mvc.perform(post(url(store, "/mm/" + otherId + "/corrections")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"documentId\":\"" + fixId + "\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get(url(store, "/mm/" + otherId + "/corrections/candidates")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(0));

        // Lista pokazuje wartości po korektach i poprawiany dokument; odpięcie wraca do stanu z raportu.
        mvc.perform(get(url(store, "/mm")).cookie(owner))
                .andExpect(jsonPath("$.documents[?(@.number == '" + wrong + "')].correctionTotals.count").value(2))
                .andExpect(jsonPath("$.documents[?(@.number == '" + fix + "')].correctionOf.number").value(wrong));
        mvc.perform(delete(url(store, "/mm/" + wrongId + "/corrections/" + fixId)).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.corrections.length()").value(1));
    }

    /**
     * Raport zgodności z Mercalys: dwa sklepy w jednym pliku. Pierwszy ma linię, której Mercalys już nie podaje,
     * linię z inną ilością i dokument spoza aplikacji, drugi jest taki sam mimo przenumerowanej linii.
     */
    @Test
    void comparesMercalysReportsOfSeveralStoresInOneWorkbook() throws Exception {
        Cookie owner = login();
        String firstNumber = String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 4_999_999));
        String secondNumber = String.valueOf(ThreadLocalRandom.current().nextInt(5_000_000, 9_999_999));
        String first = createStore(firstNumber, "Sklep porównania 1");
        String second = createStore(secondNumber, "Sklep porównania 2");
        String delivery = docNumber();
        String appOnly = docNumber();
        String unknown = docNumber();
        String same = docNumber();
        upload(owner, first, report(firstNumber,
                line("PZ", delivery, "F/1/26", 1, "3", "4", "12"),
                withItm8(line("PZ", delivery, "F/1/26", 2, "2", "5", "10"), "0000061515427"),
                withItm8(line("PZ", delivery, "F/1/26", 3, "1", "7", "7"), "0000061515428"),
                line("PL", "PL" + appOnly, "", 1, "1", "-3", "-3"))).andExpect(status().isCreated());
        upload(owner, second, report(secondNumber,
                line("PZ", same, "F/2/26", 1, "3", "4", "12"),
                withItm8(line("PZ", same, "F/2/26", 2, "2", "5", "10"), "0000061515427"))).andExpect(status().isCreated());

        byte[] workbook = compare(owner, first,
                report(firstNumber, "24/10/2026 - 18:00:00",
                        line("PZ", delivery, "F/1/26", 1, "3", "4", "12"),
                        withItm8(line("PZ", delivery, "F/1/26", 2, "3", "5", "15"), "0000061515427"),
                        line("PZ", unknown, "F/3/26", 1, "1", "9", "9")),
                report(secondNumber, "24/10/2026 - 18:00:00",
                        withItm8(line("PZ", same, "F/2/26", 1, "2", "5", "10"), "0000061515427"),
                        line("PZ", same, "F/2/26", 5, "3", "4", "12")));

        // Zestawienie: 27 zł w Mercalys + 9 zł dokumentu, którego nie mamy, u nas 29 zł i likwidacja -3 zł.
        List<List<String>> summary = sheet(workbook, 1);
        assertThat(summary.get(1)).containsExactly(firstNumber, "Razem", "Do sprawdzenia", "2", "2", "3", "4", "36",
                "26", "-10", "1", "2", "2");
        assertThat(summary).anySatisfy(row -> assertThat(row).containsExactly(secondNumber, "Razem", "Taki sam", "1",
                "1", "2", "2", "22", "22", "0", "2", "0", "0"));
        assertThat(sheet(workbook, 2)).extracting(row -> row.get(2)).containsExactlyInAnyOrder("Nr dokumentu",
                delivery, unknown, "PL" + appOnly);
        assertThat(sheet(workbook, 3)).extracting(row -> row.get(1) + "|" + row.get(2)).containsExactlyInAnyOrder(
                "Wynik|Uwagi", "Do sprawdzenia|inne: ilość, zakup netto",
                "Tylko w aplikacji|nie ma w raporcie z Mercalys", "Do sprawdzenia|brak dokumentu w aplikacji",
                "Tylko w aplikacji|nie ma dokumentu w raporcie z Mercalys");
        assertThat(sheet(workbook, 4)).hasSize(6);
        assertThat(sheet(workbook, 5)).extracting(row -> row.get(1))
                .containsExactly("Uwagi", "w aplikacji linia 2", "w aplikacji linia 1");

        // Porównanie niczego nie zapisuje, a raport nieznanego sklepu jest odrzucany.
        mvc.perform(get(url(first, "/pz")).cookie(owner)).andExpect(jsonPath("$.documents.length()").value(1));
        mvc.perform(comparison(owner, first, report("99999999", line("PZ", unknown, "", 1, "1", "9", "9"))))
                .andExpect(status().isBadRequest());
    }

    private byte[] compare(Cookie owner, String store, byte[]... files) throws Exception {
        return mvc.perform(comparison(owner, store, files)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

    private MockHttpServletRequestBuilder comparison(Cookie owner, String store, byte[]... files) throws Exception {
        List<String> ids = new ArrayList<>();
        String uploads = "/api/stores/" + store + "/imports/uploads";
        for (byte[] file : files) {
            String id = com.jayway.jsonpath.JsonPath.read(mvc.perform(post(uploads).cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"fileName\":\"raport.xlsx\",\"size\":" + file.length + "}"))
                    .andReturn().getResponse().getContentAsString(), "$.id");
            mvc.perform(MockMvcRequestBuilders.put(uploads + "/" + id + "/chunks/0").cookie(owner).with(csrf())
                    .contentType(MediaType.APPLICATION_OCTET_STREAM).content(file)).andExpect(status().isNoContent());
            ids.add("\"" + id + "\"");
        }
        return post(url(store, "/mercalys-comparison")).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"uploadIds\":" + ids + "}");
    }

    /** Wiersze arkusza o numerze od 1 (kolejność w skoroszycie); puste komórki to pusty tekst. */
    private static List<List<String>> sheet(byte[] workbook, int number) throws Exception {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(workbook))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.getName().equals("xl/worksheets/sheet" + number + ".xml")) {
                    continue;
                }
                List<List<String>> rows = new ArrayList<>();
                NodeList xmlRows = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(new ByteArrayInputStream(zip.readAllBytes())).getElementsByTagName("row");
                for (int r = 0; r < xmlRows.getLength(); r++) {
                    List<String> cells = new ArrayList<>();
                    NodeList xmlCells = xmlRows.item(r).getChildNodes();
                    for (int c = 0; c < xmlCells.getLength(); c++) {
                        int column = xmlCells.item(c).getAttributes().getNamedItem("r").getNodeValue().charAt(0) - 'A';
                        while (cells.size() < column) {
                            cells.add("");
                        }
                        cells.add(xmlCells.item(c).getTextContent());
                    }
                    rows.add(cells);
                }
                return rows;
            }
        }
        throw new AssertionError("Brak arkusza " + number);
    }

    /** Id dokumentu o numerze z listy typu. */
    private String id(String store, String typePath, String number) throws Exception {
        String json = mvc.perform(get(url(store, typePath)).param("query", number).cookie(login()))
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.<List<String>>read(json,
                "$.documents[?(@.number == '" + number + "')].id").getFirst();
    }

    /** Korekta z dnia po przyjęciu. */
    private static String[] correction(String[] line) {
        line[4] = "22/10/2026 11:31:54";
        return line;
    }

    /** Sprzedaż i marża zerowe, żeby sumy zależały tylko od zakupu. */
    private static String[] amounts(String[] line) {
        line[19] = "0";
        line[20] = "0";
        line[22] = "0";
        line[23] = "0";
        line[24] = "0%";
        return line;
    }

    private ResultActions upload(Cookie owner, byte[] file) throws Exception {
        return upload(owner, storeId, file);
    }

    private ResultActions upload(Cookie owner, String store, byte[] file) throws Exception {
        return mvc.perform(multipart("/api/stores/" + store + "/imports/documents")
                .file(new MockMultipartFile("file", "Zeszyt2.xlsx", "application/octet-stream", file))
                .cookie(owner).with(csrf()));
    }

    private String url(String path) {
        return url(storeId, path);
    }

    private static String url(String store, String path) {
        return "/api/stores/" + store + "/documents" + path;
    }

    private String importsUrl() {
        return "/api/stores/" + storeId + "/imports/documents";
    }

    @BeforeEach
    void createStore() throws Exception {
        if (storeId != null) {
            return;
        }
        storeId = createStore(STORE_NUMBER, "Sklep dokumentów");
    }

    private String createStore(String number, String name) throws Exception {
        String json = mvc.perform(post("/api/settings/stores").cookie(login()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"" + name + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(json, "$.id");
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private static String docNumber() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999));
    }

    /** Linia raportu w układzie z prawdziwego pliku (teksty z dopełnieniem spacjami jak w systemie sklepu). */
    private static String[] line(String type, String number, String supplierDocument, int lineNumber, String quantity,
            String price, String value) {
        return new String[] {"010102", "PIECZYWO LEKKIE               ", "538",
                "SCAPR POLSKA SP.Z.O.O.                                      ", "21/10/2026 00:00:00", type, number,
                supplierDocument, String.valueOf(lineNumber), "0000061515426", "5902180810132",
                "LEKKA KANAPKA CZEKOLADA 30G   ", "SONKO     ", "Sztuka", quantity, price, "4.99", "4.99", value,
                "4.99", "4.75", "5", "0.24", "8.6", "31,5%"};
    }

    private static String[] withoutSale(String[] line) {
        line[19] = "0";
        line[20] = "0";
        line[22] = "0";
        return line;
    }

    private static String[] withItm8(String[] line, String itm8) {
        line[9] = itm8;
        return line;
    }

    private static String[] withDate(String[] line, String day) {
        line[4] = day + " 00:00:00";
        return line;
    }

    private static String[] withSupplier(String[] line, String code, String name) {
        line[2] = code;
        line[3] = name;
        return line;
    }

    private static byte[] report(String storeNumber, String[]... lines) throws IOException {
        return workbook(reportRows(storeNumber, lines.length, List.of(lines)));
    }

    /** Raport wygenerowany w podanej chwili ({@code dd/MM/yyyy - HH:mm:ss}). */
    private static byte[] report(String storeNumber, String generated, String[]... lines) throws IOException {
        return workbook(reportRows(storeNumber, generated, lines.length, List.of(lines)));
    }

    private static List<String[]> reportRows(String storeNumber, int declaredLines, List<String[]> lines) {
        return reportRows(storeNumber, "24/10/2026 - 16:10:50", declaredLines, lines);
    }

    private static List<String[]> reportRows(String storeNumber, String generated, int declaredLines,
            List<String[]> lines) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"sam. " + generated + "                    " + declaredLines + " linie"});
        rows.add(new String[] {"TRYTOMA  Sp. z o.o. - " + storeNumber});
        rows.add(new String[] {"Statystyka: Wejścia /Wyjścia : Poziom szczegółu :Non détaillée"});
        rows.add(new String[] {"Wybór danych : OD 20/10/2026 do 24/10/2026"});
        rows.add(new String[] {"Kryteria wyboru : Nomenklatura od 00 do 999999"});
        rows.add(new String[] {});
        rows.add(HEADER);
        rows.addAll(lines);
        rows.add(new String[] {"Razem:  ", "", "", "", "", "", "", "", "", "", "", "", "", "", "103420.32"});
        return rows;
    }

    /** Minimalny skoroszyt .xlsx: wszystkie teksty przez tabelę współdzieloną (jak w raporcie), liczby jako liczby. */
    private static byte[] workbook(List<String[]> rows) throws IOException {
        List<String> shared = new ArrayList<>();
        StringBuilder sheet = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            String[] cells = rows.get(r);
            for (int c = 0; c < cells.length; c++) {
                String ref = columnName(c) + (r + 1);
                String value = cells[c];
                boolean number = r > 6 && c >= 14 && c != 21 && c != 24 && value.matches("-?\\d+(\\.\\d+)?");
                if (number) {
                    sheet.append("<c r=\"").append(ref).append("\"><v>").append(value).append("</v></c>");
                } else {
                    sheet.append("<c r=\"").append(ref).append("\" t=\"s\"><v>").append(shared.size()).append("</v></c>");
                    shared.add(value);
                }
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");

        StringBuilder strings = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        shared.forEach(s -> strings.append("<si><t xml:space=\"preserve\">").append(escape(s)).append("</t></si>"));
        strings.append("</sst>");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            put(zip, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Arkusz1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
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

    private static String columnName(int index) {
        return index < 26 ? String.valueOf((char) ('A' + index))
                : String.valueOf((char) ('A' + index / 26 - 1)) + (char) ('A' + index % 26);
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
