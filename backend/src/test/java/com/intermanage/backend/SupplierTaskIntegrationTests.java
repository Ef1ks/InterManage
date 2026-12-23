package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipInputStream;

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
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.component.XlsxWriter;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class SupplierTaskIntegrationTests {

    private static final Charset CP1250 = Charset.forName("windows-1250");
    private static final String SETTINGS = "/api/settings/supplier-tasks";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    /** Wiersze jak na liście od właściciela: nagłówek dopiero w piątym wierszu. */
    private static MockMultipartFile list(Object[]... tasks) {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(List.of(""));
        rows.add(List.of(""));
        rows.add(List.of(""));
        rows.add(List.of("REJON", "Nazwa zadania", "Numer dostawcy", "Dostawca", "NIP"));
        for (Object[] task : tasks) {
            rows.add(List.of(task));
        }
        byte[] bytes = new XlsxWriter().write("Arkusz1", List.of(new XlsxWriter.Column("", 10)), rows);
        return new MockMultipartFile("file", "Zadanie_dostawca_2025.xlsx", "application/octet-stream", bytes);
    }

    private static final Object[] RED = {"24", "Mięso czerwone", "D0000126", "(W)_BRUNO TASSI - OBROTY", "5272359947"};
    private static final Object[] POULTRY = {"46", "Tradycja - drób", "D0000126", "(W)_BRUNO TASSI - OBROTY", "5272359947"};
    private static final Object[] HEALTHY = {"01", "zdrowa żywność", "D0000060", "(W)_Eko-Wital", "1230950438"};
    private static final Object[] SCHOOL = {"54", "Artykuły Przemysłowe do IM", "D0000271", "INDEKS szkolna", "8842716157"};
    private static final Object[] LAMPS = {"54", "Artykuły Przemysłowe do IM", "D0000272", "INDEKS baterie", "8842716157"};
    private static final Object[] BASE = {"46", "Tradycja - drób", "D0000525", "KACZKA", "7821977018"};

    @Test
    void asksAboutRegionsOutsideListAndWritesFilePerSupplier() throws Exception {
        Cookie owner = login();
        mvc.perform(multipart(SETTINGS).file(list(RED, POULTRY, HEALTHY, SCHOOL, LAMPS, BASE,
                        new Object[] {"24", "Mięso czerwone", "D0000999", "Zły NIP", "1234567890"}))
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(6))
                .andExpect(jsonPath("$.skipped.length()").value(1));

        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        UUID store = createStore(owner, number);
        UUID importId = UUID.randomUUID();
        jdbc.update("insert into document_imports (id, store_id, file_name, total_lines, saved_lines, created_count, "
                + "updated_count, skipped_lines) values (?, ?, 'test.xlsx', 0, 0, 0, 0, 0)", importId, store);
        supplier(store, "1", "BRUNO", "527-235-99-47");
        supplier(store, "2", "EKO", "1230950438");
        supplier(store, "3", "INDEKS", "8842716157");
        supplier(store, "16538", "SCAPR BAZA REFAKTURA", "7821977018");
        supplier(store, "9", "SPOZA LISTY", "7880012512");

        document(store, importId, "PZ", "1", LocalDateTime.of(2025, 1, 5, 8, 0), "240101", "100.00");
        document(store, importId, "PZ", "1", LocalDateTime.of(2025, 1, 31, 23, 59), "460101", "3879.125");
        // Korekta obniża miesiąc, w którym ją wystawiono, nawet na minus.
        document(store, importId, "WZ", "1", LocalDateTime.of(2025, 2, 1, 0, 0), "240101", "-10.00");
        // Garmaż spoza listy: dostawca ma dwa zadania, więc bez podpowiedzi.
        document(store, importId, "PZ", "1", LocalDateTime.of(2025, 3, 2, 0, 0), "200101", "40.00");
        // Jedno zadanie: podpowiadamy je.
        document(store, importId, "PZ", "2", LocalDateTime.of(2025, 3, 2, 0, 0), "030101", "7.50");
        // Ten sam rejon pod dwoma numerami: pytamy po rodzinach.
        document(store, importId, "PZ", "3", LocalDateTime.of(2025, 12, 31, 0, 0), "540101", "11.00");
        document(store, importId, "PZ", "3", LocalDateTime.of(2025, 12, 31, 0, 0), "540201", "22.00");
        document(store, importId, "PZ", "16538", LocalDateTime.of(2025, 3, 2, 0, 0), "460101", "9999.00");
        document(store, importId, "PZ", "9", LocalDateTime.of(2025, 3, 2, 0, 0), "240101", "9999.00");
        document(store, importId, "PZ", "1", LocalDateTime.of(2024, 12, 31, 0, 0), "240101", "9999.00");

        files(owner, store, "{\"year\":2025}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.files.length()").value(0))
                .andExpect(jsonPath("$.questions.length()").value(4))
                .andExpect(jsonPath("$.questions[0].code").value("20"))
                .andExpect(jsonPath("$.questions[0].amount").value(40.00))
                .andExpect(jsonPath("$.questions[0].targets.length()").value(2))
                .andExpect(jsonPath("$.questions[0].suggestion").isEmpty())
                .andExpect(jsonPath("$.questions[1].code").value("03"))
                .andExpect(jsonPath("$.questions[1].suggestion.taskName").value("zdrowa żywność"))
                .andExpect(jsonPath("$.questions[2].code").value("5401"))
                .andExpect(jsonPath("$.questions[3].code").value("5402"));

        String answers = "[" + String.join(",",
                answer("5272359947", "20", "\"D0000126\"", "\"Mięso czerwone\""),
                answer("1230950438", "03", "null", "null"),
                answer("8842716157", "5401", "\"D0000271\"", "\"Artykuły Przemysłowe do IM\""),
                answer("8842716157", "5402", "\"D0000272\"", "\"Artykuły Przemysłowe do IM\"")) + "]";
        // Bez zapamiętania odpowiedzi działają tylko dla tych plików.
        files(owner, store, "{\"year\":2025,\"answers\":" + answers + "}")
                .andExpect(jsonPath("$.questions.length()").value(0));
        files(owner, store, "{\"year\":2025}").andExpect(jsonPath("$.questions.length()").value(4));
        mvc.perform(post(url(store, "answers")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"answers\":" + answers + "}")).andExpect(status().isOk());

        String json = files(owner, store, "{\"year\":2025}")
                .andExpect(jsonPath("$.questions.length()").value(0))
                .andExpect(jsonPath("$.files.length()").value(3))
                .andExpect(jsonPath("$.files[0].fileName").value("D0000126_2025.csv"))
                .andExpect(jsonPath("$.files[1].supplierNumber").value("D0000271"))
                .andExpect(jsonPath("$.files[1].total").value(11.00))
                .andExpect(jsonPath("$.files[2].total").value(22.00))
                .andExpect(jsonPath("$.excluded.length()").value(1))
                .andExpect(jsonPath("$.excluded[0].amount").value(7.50))
                .andReturn().getResponse().getContentAsString();
        assertThat(csv(json)).isEqualTo(String.join("\r\n",
                "D0000126;;;;;;;;;;;;;",
                "PDV;;;;;;;;;;;;;",
                "2025;;;;;;;;;;;;;",
                ";;1;2;3;4;5;6;7;8;9;10;11;12",
                number + ";Mięso czerwone;100.00;-10.00;40.00;;;;;;;;;",
                number + ";Tradycja - drób;3879.13;;;;;;;;;;;") + "\r\n");
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode((String) JsonPath.read(json, "$.archive"))))) {
            assertThat(zip.getNextEntry().getName()).isEqualTo("D0000126_2025.csv");
        }

        // Jeden miesiąc: tylko dostawcy z zakupem w tym miesiącu i tylko jego kolumna.
        json = files(owner, store, "{\"year\":2025,\"month\":2}")
                .andExpect(jsonPath("$.files.length()").value(1))
                .andExpect(jsonPath("$.files[0].fileName").value("D0000126_2025-02.csv"))
                .andReturn().getResponse().getContentAsString();
        assertThat(csv(json)).endsWith(number + ";Mięso czerwone;;-10.00;;;;;;;;;;\r\n");

        // Trwający miesiąc nie wchodzi do pliku i nie da się go wybrać.
        YearMonth now = YearMonth.now(StoreTime.ZONE);
        files(owner, store, "{\"year\":" + now.getYear() + ",\"month\":" + now.getMonthValue() + "}")
                .andExpect(status().isBadRequest());
        if (now.getMonthValue() > 1) {
            document(store, importId, "PZ", "1", now.atDay(1).atStartOfDay(), "240101", "5.00");
            files(owner, store, "{\"year\":" + now.getYear() + "}").andExpect(jsonPath("$.files.length()").value(0));
        }

        // Usunięta odpowiedź wraca jako pytanie, a przywrócona znowu działa.
        String saved = mvc.perform(get(SETTINGS + "/answers").cookie(owner)).andReturn().getResponse()
                .getContentAsString();
        String id = JsonPath.<List<String>>read(saved, "$[?(@.code == '20')].id").getFirst();
        mvc.perform(delete(SETTINGS + "/answers/" + id).cookie(owner).with(csrf())).andExpect(status().isOk());
        files(owner, store, "{\"year\":2025}").andExpect(jsonPath("$.questions.length()").value(1));
        mvc.perform(post(SETTINGS + "/answers/" + id + "/restore").cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        files(owner, store, "{\"year\":2025}").andExpect(jsonPath("$.questions.length()").value(0));

        // Nowa lista zastępuje poprzednią, a po jej usunięciu wraca poprzednia.
        String newer = mvc.perform(multipart(SETTINGS).file(list(HEALTHY)).cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(get(SETTINGS).cookie(owner)).andExpect(jsonPath("$.rows.length()").value(1));
        mvc.perform(delete(SETTINGS + "/" + JsonPath.read(newer, "$.id")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get(SETTINGS).cookie(owner)).andExpect(jsonPath("$.rows.length()").value(6));

        mvc.perform(multipart(SETTINGS).file(new MockMultipartFile("file", "a.xlsx", "x", new byte[] {1, 2}))
                .cookie(owner).with(csrf())).andExpect(status().isBadRequest());
    }

    private static String answer(String nip, String code, String number, String task) {
        return "{\"nip\":\"" + nip + "\",\"supplierName\":\"X\",\"code\":\"" + code + "\",\"supplierNumber\":" + number
                + ",\"taskName\":" + task + "}";
    }

    private static String csv(String json) {
        return new String(Base64.getDecoder().decode((String) JsonPath.read(json, "$.files[0].content")), CP1250);
    }

    private static String url(UUID store, String path) {
        return "/api/stores/" + store + "/reports/supplier-tasks/" + path;
    }

    private ResultActions files(Cookie owner, UUID store, String body) throws Exception {
        return mvc.perform(post(url(store, "files")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void supplier(UUID store, String code, String name, String nip) {
        jdbc.update("insert into suppliers (store_id, code, name, nip) values (?, ?, ?, ?)", store, code, name, nip);
    }

    private void document(UUID store, UUID importId, String type, String supplier, LocalDateTime date,
            String nomenclature, String purchase) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into documents (id, store_id, type, number, document_date, supplier_code, line_count, "
                        + "purchase_value, sale_value_gross, first_import_id, last_import_id) "
                        + "values (?, ?, ?, ?, ?, ?, 1, 0, 0, ?, ?)",
                id, store, type, String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999)), date,
                supplier, importId, importId);
        jdbc.update("insert into document_lines (document_id, line_number, itm8, supplier_code, nomenclature_code, "
                        + "quantity, purchase_value) values (?, 1, '0000000000001', ?, ?, 1, ?)",
                id, supplier, nomenclature, new BigDecimal(purchase));
    }

    private UUID createStore(Cookie owner, String number) throws Exception {
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep zadań\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(json, "$.id"));
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
