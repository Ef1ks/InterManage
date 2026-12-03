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

        String json = mvc.perform(multipart("/api/stores/" + store + "/reports/supplier-turnover/file").file(file())
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-11"))
                .andExpect(jsonPath("$.fileName").value("im_obroty_2026-11.csv"))
                .andExpect(jsonPath("$.suppliers").value(4))
                .andExpect(jsonPath("$.filledSuppliers").value(2))
                .andExpect(jsonPath("$.missingSuppliers[0]").value("(W)_YOCLUB (NIP 7312082709)"))
                .andExpect(jsonPath("$.duplicateSuppliers[0]").value("(W)_NITOR druga gama (NIP 9271003771)"))
                .andExpect(jsonPath("$.unmappedColumns.length()").value(2))
                .andExpect(jsonPath("$.total").value(120.00))
                .andExpect(jsonPath("$.uncategorized").value(7.00))
                .andReturn().getResponse().getContentAsString();
        String csv = new String(Base64.getDecoder().decode((String) JsonPath.read(json, "$.content")), CP1250);
        assertThat(csv.split("\r\n")).containsExactly(
                "55e562bfee2bde4f9e71b8885eb5e303,,,,,,",
                "lis.26,TRYTOMA,,,,,",
                ",,,5965d44bad8e69223ab36138,590a03d31f27cc28f42d61a5,590a20ec1f27cc28f42d6c42,59f067580646251221ccf6e4",
                ",,,Mięso czerwone,Tradycja - drób,\"Artykuły Przemysłowe, różne\",Świeże OiW",
                "5cffaa323cf0df2f5595e4b3,(W)_Waldi Zakłady mięsne,7880012512,90.00,50.00,,",
                "58df6f92944dc13f8a3272e5,NITOR,9271003771,-20.00,,,",
                "595a14513f4dda21220d009a,(W)_NITOR druga gama,9271003771,,,,",
                "68ff84dd7a1fa82224910f7a,(W)_YOCLUB,7312082709,,,,");
        assertThat(csv).endsWith("\r\n");

        // Miesiąc z formularza wygrywa z plikiem; plik oddany przez nas (przecinki) da się wgrać ponownie.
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

        // Ten sam kod w dwóch kategoriach z kolumną: kwota czeka na decyzję użytkownika, potem idzie tylko tam,
        // gdzie wybrał.
        String industrial = JsonPath.<java.util.List<String>>read(mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(CATEGORIES).cookie(owner))
                .andReturn().getResponse().getContentAsString(),
                "$[?(@.name == 'Artykuły Przemysłowe, różne')].id").getFirst();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(CATEGORIES + "/" + industrial)
                        .cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Artykuły Przemysłowe, różne\",\"nomenclatureCodes\":[\"4012\"]}"))
                .andExpect(status().isOk());
        String waiting = mvc.perform(multipart("/api/stores/" + store + "/reports/supplier-turnover/file")
                        .file(file()).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsChoice").value(true))
                .andExpect(jsonPath("$.repeated.length()").value(1))
                .andExpect(jsonPath("$.repeated[0].code").value("4012"))
                .andExpect(jsonPath("$.repeated[0].amount").value(50.00))
                .andExpect(jsonPath("$.repeated[0].categories.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        String key = JsonPath.read(waiting, "$.repeated[0].key");
        String chosen = mvc.perform(multipart("/api/stores/" + store + "/reports/supplier-turnover/file")
                        .file(file()).param("choice", key + "=" + industrial).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsChoice").value(false))
                .andExpect(jsonPath("$.repeated[0].chosen[0]").value(industrial))
                .andExpect(jsonPath("$.total").value(120.00))
                .andReturn().getResponse().getContentAsString();
        assertThat(new String(Base64.getDecoder().decode((String) JsonPath.read(chosen, "$.content")), CP1250))
                .contains("(W)_Waldi Zakłady mięsne,7880012512,90.00,,50.00,");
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
