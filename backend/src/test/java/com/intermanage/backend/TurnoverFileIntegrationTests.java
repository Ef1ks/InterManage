package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class TurnoverFileIntegrationTests {

    private static final Charset CP1250 = Charset.forName("windows-1250");
    private static final String CATEGORIES = "/api/settings/supplier-turnover/categories";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    /** Szablon z portalu: Windows-1250, średniki, CRLF, dwa wiersze tego samego NIP-u i dostawca spoza sklepu. */
    private static byte[] template() {
        String text = String.join("\r\n",
                "55e562bfee2bde4f9e71b8885eb5e303;;;;;;",
                "lis.26;TRYTOMA;;;;;",
                ";;;5965d44bad8e69223ab36138;590a03d31f27cc28f42d61a5;590a20ec1f27cc28f42d6c42;59f067580646251221ccf6e4",
                ";;;Mięso czerwone;Tradycja - drób;Artykuły Przemysłowe, różne;Świeże OiW",
                "5cffaa323cf0df2f5595e4b3;(W)_Waldi Zakłady mięsne;7880012512;;;;",
                "58df6f92944dc13f8a3272e5;NITOR;9271003771;;;;",
                "595a14513f4dda21220d009a;(W)_NITOR druga gama;9271003771;;;;",
                "68ff84dd7a1fa82224910f7a;(W)_YOCLUB;7312082709;;;;") + "\r\n";
        return text.getBytes(CP1250);
    }

    @Test
    void fillsTemplateWithMonthPurchasesAfterCorrectionsByNomenclatureCategory() throws Exception {
        Cookie owner = login();
        UUID store = createStore(owner);
        UUID importId = UUID.randomUUID();
        jdbc.update("insert into document_imports (id, store_id, file_name, total_lines, saved_lines, created_count, "
                + "updated_count, skipped_lines) values (?, ?, 'test.xlsx', 0, 0, 0, 0, 0)", importId, store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '501', 'WALDI', '788-001-25-12')",
                store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '502', 'NITOR', 'PL9271003771')",
                store);

        // Waldi: przyjęcie z listopada (czerwone 100, drób 50), korekta z listopada -10 do czerwonego.
        document(store, importId, "PZ", "501", LocalDateTime.of(2026, 11, 5, 0, 0), null,
                line("400101", "100.00"), line("401201", "50.00"), line("990101", "7.00"));
        document(store, importId, "WZ", "501", LocalDateTime.of(2026, 11, 20, 0, 0), null, line("400105", "-10.00"));
        // Poza listopadem albo oznaczone jako błąd: nie liczą się.
        document(store, importId, "PZ", "501", LocalDateTime.of(2026, 10, 31, 23, 0), null, line("400101", "999"));
        document(store, importId, "WZ", "501", LocalDateTime.of(2026, 12, 1, 0, 0), null, line("400101", "-999"));
        document(store, importId, "PZ", "501", LocalDateTime.of(2026, 11, 7, 0, 0), java.time.Instant.now(),
                line("400101", "500"));
        // Nitor: w listopadzie sama korekta przyjęcia z października, więc miesiąc wychodzi na minus.
        document(store, importId, "WZ", "502", LocalDateTime.of(2026, 11, 3, 0, 0), null, line("400202", "-20.004"));

        mvc.perform(post(CATEGORIES).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Mięso  czerwone\",\"nomenclatureCodes\":[\"40\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Mięso czerwone"));
        mvc.perform(post(CATEGORIES).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"tradycja - DRÓB\",\"nomenclatureCodes\":[\"4012\"]}"))
                .andExpect(status().isOk());
        // Ten sam kod może być w drugiej kategorii (dostawca w dwóch kolumnach portalu). Ta kategoria nie ma kolumny
        // w pliku, więc kwoty zostają w „tradycja - DRÓB” i nic nie wypada „poza plik”.
        mvc.perform(post(CATEGORIES).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Inna\",\"nomenclatureCodes\":[\"4012\"]}"))
                .andExpect(status().isOk());
        // Szablon dopisuje brakujące kolumny bez nomenklatury.
        mvc.perform(multipart(CATEGORIES + "/from-template").file(file()).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].name").value("Artykuły Przemysłowe, różne"))
                .andExpect(jsonPath("$[0].nomenclatureCodes.length()").value(0));

        String fileUrl = "/api/stores/" + store + "/reports/supplier-turnover/file";
        String categories = mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(CATEGORIES).cookie(owner))
                .andReturn().getResponse().getContentAsString();
        String red = JsonPath.<java.util.List<String>>read(categories, "$[?(@.name == 'Mięso czerwone')].id").getFirst();
        String poultry = JsonPath.<java.util.List<String>>read(categories, "$[?(@.name == 'tradycja - DRÓB')].id")
                .getFirst();
        // Waldi kupuje w dwóch kolumnach: o każdą jego nomenklaturę pytamy (podpowiedź z Ustawień, bez kategorii =
        // nie liczyć). Nitor kupuje w jednej, więc liczy się bez pytania.
        String waiting = mvc.perform(multipart(fileUrl).file(file()).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsChoice").value(true))
                .andExpect(jsonPath("$.columns.length()").value(4))
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andExpect(jsonPath("$.questions[0].key").value("7880012512|40"))
                .andExpect(jsonPath("$.questions[0].amount").value(90.00))
                .andExpect(jsonPath("$.questions[0].suggestion").value(red))
                .andExpect(jsonPath("$.questions[0].usual.length()").value(2))
                .andExpect(jsonPath("$.questions[1].code").value("4012"))
                .andExpect(jsonPath("$.questions[1].suggestion").value(poultry))
                .andExpect(jsonPath("$.questions[2].code").value("99"))
                .andExpect(jsonPath("$.questions[2].amount").value(7.00))
                .andExpect(jsonPath("$.questions[2].suggestion").value("skip"))
                .andReturn().getResponse().getContentAsString();
        assertThat(waiting).isNotEmpty();
        mvc.perform(post("/api/stores/" + store + "/reports/supplier-turnover/rules").param("month", "2026-11")
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[{\"nip\":\"7880012512\",\"supplierName\":\"(W)_Waldi\",\"code\":\"40\","
                                + "\"categoryId\":\"" + red + "\"},{\"nip\":\"7880012512\",\"supplierName\":\"(W)_Waldi\","
                                + "\"code\":\"4012\",\"categoryId\":\"" + poultry + "\"},{\"nip\":\"7880012512\","
                                + "\"supplierName\":\"(W)_Waldi\",\"code\":\"99\",\"categoryId\":null}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        String json = mvc.perform(multipart(fileUrl).file(file()).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-11"))
                .andExpect(jsonPath("$.fileName").value("im_obroty_2026-11.csv"))
                .andExpect(jsonPath("$.needsChoice").value(false))
                .andExpect(jsonPath("$.questions.length()").value(0))
                .andExpect(jsonPath("$.suppliers").value(4))
                .andExpect(jsonPath("$.filledSuppliers").value(2))
                .andExpect(jsonPath("$.missingSuppliers[0]").value("(W)_YOCLUB (NIP 7312082709)"))
                .andExpect(jsonPath("$.duplicateSuppliers[0]").value("(W)_NITOR druga gama (NIP 9271003771)"))
                .andExpect(jsonPath("$.unmappedColumns.length()").value(2))
                .andExpect(jsonPath("$.total").value(120.00))
                .andExpect(jsonPath("$.uncategorized").value(0.00))
                .andReturn().getResponse().getContentAsString();
        String csv = new String(Base64.getDecoder().decode((String) JsonPath.read(json, "$.content")), CP1250);
        assertThat(csv.split("\r\n")).containsExactly(
                "55e562bfee2bde4f9e71b8885eb5e303;;;;;;",
                "lis.26;TRYTOMA;;;;;",
                ";;;5965d44bad8e69223ab36138;590a03d31f27cc28f42d61a5;590a20ec1f27cc28f42d6c42;59f067580646251221ccf6e4",
                ";;;Mięso czerwone;Tradycja - drób;Artykuły Przemysłowe, różne;Świeże OiW",
                "5cffaa323cf0df2f5595e4b3;(W)_Waldi Zakłady mięsne;7880012512;90,00;50,00;;",
                "58df6f92944dc13f8a3272e5;NITOR;9271003771;-20,00;;;",
                "595a14513f4dda21220d009a;(W)_NITOR druga gama;9271003771;;;;",
                "68ff84dd7a1fa82224910f7a;(W)_YOCLUB;7312082709;;;;");
        assertThat(csv).endsWith("\r\n");

        // Miesiąc z formularza wygrywa z plikiem; plik oddany przez nas da się wgrać ponownie.
        mvc.perform(multipart("/api/stores/" + store + "/reports/supplier-turnover/file")
                        .file(new MockMultipartFile("file", "im.csv", "text/csv", csv.getBytes(CP1250)))
                        .param("month", "2026-10").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-10"))
                .andExpect(jsonPath("$.total").value(999.00));

        // Usunięcie to znacznik z przywróceniem.
        String drob = JsonPath.<java.util.List<String>>read(mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(CATEGORIES).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$[?(@.name == 'tradycja - DRÓB')].id").getFirst();
        mvc.perform(delete(CATEGORIES + "/" + drob).cookie(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(post(CATEGORIES + "/" + drob + "/restore").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nomenclatureCodes[0]").value("4012"));

        // Ten sam kod w dwóch kategoriach z kolumną: zapisana odpowiedź Waldiego dalej działa, a odpowiedź z okna
        // (niezapisana) ma pierwszeństwo.
        String industrial = JsonPath.<java.util.List<String>>read(mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(CATEGORIES).cookie(owner))
                .andReturn().getResponse().getContentAsString(),
                "$[?(@.name == 'Artykuły Przemysłowe, różne')].id").getFirst();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(CATEGORIES + "/" + industrial)
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Artykuły Przemysłowe, różne\",\"nomenclatureCodes\":[\"4012\"]}"))
                .andExpect(status().isOk());
        mvc.perform(multipart(fileUrl).file(file()).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsChoice").value(false))
                .andExpect(jsonPath("$.total").value(120.00));
        String chosen = mvc.perform(multipart(fileUrl).file(file()).param("answer", "7880012512|4012=" + industrial)
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsChoice").value(false))
                .andExpect(jsonPath("$.total").value(120.00))
                .andReturn().getResponse().getContentAsString();
        assertThat(new String(Base64.getDecoder().decode((String) JsonPath.read(chosen, "$.content")), CP1250))
                .contains("(W)_Waldi Zakłady mięsne;7880012512;90,00;;50,00;");
    }

    /**
     * Dostawca zmienił NIP (spółdzielnia → sp. z o.o., nowy kod): Dostawcy proponują połączenie, a po nim zakup nowego
     * kodu trafia do wiersza starego NIP-u w szablonie. Refaktura bazy (NIP ITM) nie trafia do wiersza z tym NIP-em.
     */
    @Test
    void linkedNipChangeFillsOldTemplateRowAndBaseNipStaysEmpty() throws Exception {
        Cookie owner = login();
        UUID store = createStore(owner);
        UUID importId = UUID.randomUUID();
        jdbc.update("insert into document_imports (id, store_id, file_name, total_lines, saved_lines, created_count, "
                + "updated_count, skipped_lines) values (?, ?, 'test.xlsx', 0, 0, 0, 0, 0)", importId, store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '83', "
                + "'OKRĘGOWA SPÓŁDZIELNIA MLECZARSKA TOP-NOWY TOMYŚL', '7880007847')", store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '503', "
                + "'TOP-TOMYŚL SPÓŁKA Z OGRANICZON Ą ODPOWIEDZIALNOŚCIĄ', '7882042635')", store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '16538', "
                + "'SCAPR DDD16538 BAZA REFAKTURA', '7821977018')", store);
        // Inna spółdzielnia mleczarska, dalej dostarcza: wspólne są tylko słowa ogólne, więc to nie propozycja.
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '667', "
                + "'WRZESNIA SPOLDZIELNIA MLECZARSKA', '7890000166')", store);

        document(store, importId, "PZ", "83", LocalDateTime.of(2026, 1, 10, 0, 0), null, line("250101", "40.00"));
        document(store, importId, "PZ", "667", LocalDateTime.of(2026, 1, 12, 0, 0), null, line("250101", "1.00"));
        document(store, importId, "PZ", "667", LocalDateTime.now().minusDays(3), null, line("250101", "1.00"));
        document(store, importId, "PZ", "503", LocalDateTime.of(2026, 11, 5, 0, 0), null, line("250101", "100.00"));
        document(store, importId, "PZ", "503", LocalDateTime.now().minusDays(5), null, line("250101", "1.00"));
        document(store, importId, "PZ", "16538", LocalDateTime.of(2026, 11, 6, 0, 0), null, line("250101", "999"));

        mvc.perform(post(CATEGORIES).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nabiał zmiana NIP\",\"nomenclatureCodes\":[\"25\"]}"))
                .andExpect(status().isOk());
        byte[] template = (String.join("\r\n",
                "55e562bfee2bde4f9e71b8885eb5e303;;;",
                "lis.26;TRYTOMA;;",
                ";;;58e3e4082726168015aeda78",
                ";;;Nabiał zmiana NIP",
                "58df6f92944dc13f8a327271;(W)_OSM TOP-TOMYŚL (DDD);7880007847;",
                "6960f2672901f922835706ea;(W)_MISIORNY;7821977018;") + "\r\n").getBytes(CP1250);
        MockMultipartFile file = new MockMultipartFile("file", "im_obroty.csv", "text/csv", template);
        String fileUrl = "/api/stores/" + store + "/reports/supplier-turnover/file";
        String changes = "/api/stores/" + store + "/suppliers/nip-changes";

        // Przed połączeniem: stary NIP bez zakupu, NIP bazy pusty i nie jako „spoza listy”.
        String before = mvc.perform(multipart(fileUrl).file(file).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filledSuppliers").value(0))
                .andExpect(jsonPath("$.missingSuppliers.length()").value(0))
                .andReturn().getResponse().getContentAsString();
        assertThat(new String(Base64.getDecoder().decode((String) JsonPath.read(before, "$.content")), CP1250))
                .contains("(W)_MISIORNY;7821977018;\r\n");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(changes).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestions.length()").value(1))
                .andExpect(jsonPath("$.suggestions[0].oldSupplier.code").value("83"))
                .andExpect(jsonPath("$.suggestions[0].oldSupplier.lastDelivery").value("2026-01-10"))
                .andExpect(jsonPath("$.suggestions[0].newSupplier.code").value("503"))
                .andExpect(jsonPath("$.suggestions[0].commonWords[0]").value("TOP"))
                .andExpect(jsonPath("$.decisions.length()").value(0));

        String linked = mvc.perform(post(changes).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldNip\":\"7880007847\",\"newNip\":\"788-204-26-35\",\"sameSupplier\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestions.length()").value(0))
                .andExpect(jsonPath("$.decisions[0].sameSupplier").value(true))
                .andExpect(jsonPath("$.decisions[0].newName").value("TOP-TOMYŚL SPÓŁKA Z OGRANICZON Ą ODPOWIEDZIALNOŚCIĄ"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(post(changes).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldNip\":\"7882042635\",\"newNip\":\"7880007847\",\"sameSupplier\":false}"))
                .andExpect(status().isConflict());

        String after = mvc.perform(multipart(fileUrl).file(file).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filledSuppliers").value(1))
                .andExpect(jsonPath("$.total").value(100.00))
                .andReturn().getResponse().getContentAsString();
        assertThat(new String(Base64.getDecoder().decode((String) JsonPath.read(after, "$.content")), CP1250))
                .contains("(W)_OSM TOP-TOMYŚL (DDD);7880007847;100,00\r\n")
                .contains("(W)_MISIORNY;7821977018;\r\n");

        // Cofnięcie decyzji to znacznik: propozycja wraca, przywrócenie znów łączy.
        String id = JsonPath.read(linked, "$.decisions[0].id");
        mvc.perform(delete(changes + "/" + id).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestions.length()").value(1))
                .andExpect(jsonPath("$.decisions.length()").value(0));
        mvc.perform(post(changes + "/" + id + "/restore").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestions.length()").value(0))
                .andExpect(jsonPath("$.decisions.length()").value(1));
    }

    /**
     * Odpowiedzi z poprawnego pliku z portalu: Merkury ma cały zakup w „zdrowej żywności” (też rejony bez kategorii),
     * Sokołów w mięsie tylko kod 24, bez garmażu; kwot Eko nie da się złożyć z jego zakupu. Nowa nomenklatura
     * dostawcy w następnym miesiącu to jedno pytanie.
     */
    @Test
    void portalFileAnswersCountSuppliersLikePortal() throws Exception {
        Cookie owner = login();
        UUID store = createStore(owner);
        UUID importId = UUID.randomUUID();
        jdbc.update("insert into document_imports (id, store_id, file_name, total_lines, saved_lines, created_count, "
                + "updated_count, skipped_lines) values (?, ?, 'test.xlsx', 0, 0, 0, 0, 0)", importId, store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '10', 'MERKURY', '5423228109')", store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '402', 'SOKOLOW', '8230001444')",
                store);
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, '20', 'EKO', '1230950438')", store);
        LocalDateTime november = LocalDateTime.of(2026, 11, 10, 0, 0);
        document(store, importId, "PZ", "10", november, null, line("010101", "100.00"), line("030101", "50.00"),
                line("550101", "20.00"));
        document(store, importId, "PZ", "402", november, null, line("240101", "30.00"), line("200101", "40.00"));
        document(store, importId, "PZ", "20", november, null, line("010101", "5.00"), line("200101", "2.00"));

        String[] names = {"Zdrowa odpowiedzi", "Mięso odpowiedzi", "Garmaż odpowiedzi"};
        String[] codes = {"01", "24", "20"};
        for (int i = 0; i < names.length; i++) {
            mvc.perform(post(CATEGORIES).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"" + names[i] + "\",\"nomenclatureCodes\":[\"" + codes[i] + "\"]}"))
                    .andExpect(status().isOk());
        }
        String header = String.join("\r\n", "55e562bfee2bde4f9e71b8885eb5e303;;;;;",
                "Listopad / 2026;RABIANA;;;;", ";;;a;b;c", ";;;Zdrowa odpowiedzi;Mięso odpowiedzi;Garmaż odpowiedzi;");
        byte[] portal = (header + "\r\n" + String.join("\r\n",
                "x1;(W)_Merkury;\"5423228109\";170,00;;;",
                "x2;(W)_Sokołów;\"8230001444\";;30,00;;",
                "x3;(W)_Eko;\"1230950438\";100,00;;;") + "\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String rules = "/api/stores/" + store + "/reports/supplier-turnover/rules";
        mvc.perform(multipart(rules + "/from-file")
                        .file(new MockMultipartFile("file", "im_obroty.csv", "text/csv", portal)).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suppliers").value(2))
                .andExpect(jsonPath("$.rules").value(5))
                .andExpect(jsonPath("$.unmatched.length()").value(1))
                .andExpect(jsonPath("$.unmatched[0]").value("(W)_Eko (NIP 1230950438): portal 100,00, zakup 7,00"));
        // Uzupełniony plik z portalu też zapamiętuje dostawców DDD do wierności.
        assertThat(jdbc.queryForList("select nip from ddd_supplier_nips where store_id = ? order by nip", String.class,
                store)).containsExactly("1230950438", "5423228109", "8230001444");

        byte[] empty = (header + "\r\n" + String.join("\r\n", "x1;(W)_Merkury;5423228109;;;",
                "x2;(W)_Sokołów;8230001444;;;", "x3;(W)_Eko;1230950438;;;") + "\r\n").getBytes(CP1250);
        String fileUrl = "/api/stores/" + store + "/reports/supplier-turnover/file";
        String json = mvc.perform(multipart(fileUrl)
                        .file(new MockMultipartFile("file", "im.csv", "text/csv", empty)).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsChoice").value(true))
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andExpect(jsonPath("$.questions[0].key").value("1230950438|01"))
                .andExpect(jsonPath("$.questions[1].key").value("1230950438|20"))
                .andReturn().getResponse().getContentAsString();
        assertThat(new String(Base64.getDecoder().decode((String) JsonPath.read(json, "$.content")), CP1250))
                .contains("x1;(W)_Merkury;5423228109;170,00;;\r\n")
                .contains("x2;(W)_Sokołów;8230001444;;30,00;\r\n")
                .contains("x3;(W)_Eko;1230950438;5,00;;2,00\r\n");

        // Grudzień: Merkury przywozi nową nomenklaturę (rejon 25 bez kategorii), pytanie tylko o nią, z podpowiedzią
        // jego jedynej kolumny.
        document(store, importId, "PZ", "10", LocalDateTime.of(2026, 12, 2, 0, 0), null, line("010101", "10.00"),
                line("250101", "3.00"));
        mvc.perform(multipart(fileUrl).file(new MockMultipartFile("file", "im.csv", "text/csv", empty))
                        .param("month", "2026-12").cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(1))
                .andExpect(jsonPath("$.questions[0].key").value("5423228109|25"))
                .andExpect(jsonPath("$.questions[0].usual[0]").value("Zdrowa odpowiedzi"))
                .andExpect(jsonPath("$.questions[0].suggestion").value(
                        JsonPath.<java.util.List<String>>read(json, "$.columns[?(@.name == 'Zdrowa odpowiedzi')].id")
                                .getFirst()));
    }

    private static MockMultipartFile file() {
        return new MockMultipartFile("file", "im_obroty.csv", "text/csv", template());
    }

    private record Line(String nomenclature, String purchase) {
    }

    private static Line line(String nomenclature, String purchase) {
        return new Line(nomenclature, purchase);
    }

    private void document(UUID store, UUID importId, String type, String supplier, LocalDateTime date,
            java.time.Instant errorMarkedAt, Line... lines) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into documents (id, store_id, type, number, document_date, supplier_code, line_count, "
                        + "purchase_value, sale_value_gross, first_import_id, last_import_id, error_marked_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, 0, 0, ?, ?, ?)",
                id, store, type, String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999)), date,
                supplier, lines.length, importId, importId,
                errorMarkedAt == null ? null : java.sql.Timestamp.from(errorMarkedAt));
        for (int i = 0; i < lines.length; i++) {
            jdbc.update("insert into document_lines (document_id, line_number, itm8, supplier_code, nomenclature_code, "
                            + "quantity, purchase_value) values (?, ?, '0000000000001', ?, ?, 1, ?)",
                    id, i + 1, supplier, lines[i].nomenclature(), new BigDecimal(lines[i].purchase()));
        }
    }

    private UUID createStore(Cookie owner) throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep obrotów\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(json, "$.id"));
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
