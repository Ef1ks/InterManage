package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.market.service.MarketReportService;
import com.intermanage.backend.staff.component.ScheduleCalendar;
import com.jayway.jsonpath.JsonPath;
import com.lowagie.text.Document;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;

import jakarta.servlet.http.Cookie;

/**
 * Raporty z programu kasowego Market: logowanie tylko w treści wysłanej na komputer, sprzedaż godzinowa o minucie
 * sklepu, poprzednie dni paczkami, dni bez danych i nieudane, a na końcu oba raporty.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.secret-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "app.agent.market-reports.enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class MarketReportIntegrationTests {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final LocalDate TODAY = LocalDate.now(StoreTime.ZONE);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MarketReportService reports;

    private Cookie owner;
    private String storeId;
    private String agent;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("AUTH_TOKEN");
        storeId = JsonPath.read(send(post("/api/settings/stores"), "{\"number\":\""
                + ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L)
                + "\",\"name\":\"Sklep Market\",\"active\":true}").andReturn().getResponse().getContentAsString(), "$.id");
        send(put(api("/agents/settings")), "{\"enabled\":true}").andExpect(status().isOk());
        List<String> keys = JsonPath.read(send(post(api("/agents")), "{\"name\":\"Biuro\"}").andReturn().getResponse()
                .getContentAsString(), "$.agents[?(@.key)].key");
        agent = keys.getFirst();
        jdbc.update("update store_agents set last_version = '1.22.0' where store_id = ?::uuid", storeId);
        send(put(api("/market/account")), "{\"login\":\"7\",\"password\":\"taj|ne$1\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(content().string(not(containsString("taj|ne"))));
    }

    @Test
    void hourlySalesComeOncePerHourAndReplaceEarlierHours() throws Exception {
        // Dzień zwykły w południe: pora sprzedaży godzinowej.
        org.junit.jupiter.api.Assumptions.assumeFalse(ScheduleCalendar.isClosed(TODAY), "święto");
        Instant noon = TODAY.atTime(LocalTime.of(12, 30)).atZone(StoreTime.ZONE).toInstant();
        poll("1.49");
        send(put(api("/agents/features/MARKET_REPORTS_MACRO")), "{\"enabled\":true}").andExpect(status().isOk());

        // Za stary agent albo odtwarzacz nie dostaje makra.
        poll("1.48");
        dispatch(noon);
        jdbc.update("update store_agents set last_version = '1.21.0' where store_id = ?::uuid", storeId);
        poll("1.49");
        dispatch(noon);
        assertThat(jobs()).isEmpty();
        jdbc.update("update store_agents set last_version = '1.22.0' where store_id = ?::uuid", storeId);
        dispatch(noon);
        assertThat(jobs()).hasSize(1);
        String job = jobs().getFirst();

        // W bazie makro bez hasła, na komputer idzie z hasłem.
        assertThat(jdbc.queryForObject("select macro from agent_macro_jobs where id = ?::uuid", String.class, job))
                .contains("\r\nMARKETOPEN\r\nMARKETREPORT|521|" + DATE.format(TODAY) + "|").doesNotContain("taj|ne");
        String start = start(job);
        assertThat((String) JsonPath.read(start, "$.macro")).contains("\r\nMARKETOPEN|7|taj|ne$1\r\nMARKETREPORT|521|");
        String key = "521-" + TODAY;
        assertThat((String) JsonPath.read(start, "$.uploads[0].key")).isEqualTo(key);

        file(job, key, hours(TODAY.minusDays(1), "8;10;100.00")).andExpect(status().isBadRequest());
        file(job, key, hours(TODAY, "8;10;100.00", "9;5;25.00")).andExpect(status().isNoContent());
        finish(job, true, "[]");
        poll("1.49");
        String second = JsonPath.read(send(post(api("/market/run")), "").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(), "$.id");
        start(second);
        file(second, key, hours(TODAY, "8;10;100.00", "9;8;40.00")).andExpect(status().isNoContent());
        finish(second, true, "[]");

        mvc.perform(get(api("/reports/hourly-sales?day=" + TODAY)).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.complete").value(false))
                .andExpect(jsonPath("$.previousAvailable").value(false))
                .andExpect(jsonPath("$.hours.length()").value(2))
                .andExpect(jsonPath("$.hours[1].customers").value(8))
                .andExpect(jsonPath("$.hours[1].basket").value(5.0))
                .andExpect(jsonPath("$.total.gross").value(140.0));
    }

    @Test
    void pastDaysGoInBatchesAndFailedDaysComeBack() throws Exception {
        send(put(api("/agents/features/MARKET_REPORTS_MACRO")), "{\"enabled\":true}").andExpect(status().isOk());
        poll("1.49");
        // 6:30 rano: sprzedaż godzinowa jeszcze nie rusza, idą poprzednie dni.
        Instant morning = TODAY.atTime(LocalTime.of(6, 30)).atZone(StoreTime.ZONE).toInstant();
        dispatch(morning);
        assertThat(jobs()).hasSize(1);
        String job = jobs().getFirst();
        long open = TODAY.minusDays(28).datesUntil(TODAY).filter(day -> !ScheduleCalendar.isClosed(day)).count();
        mvc.perform(get(api("/market")).cookie(owner)).andExpect(jsonPath("$.reports[0].waiting").value(open))
                .andExpect(jsonPath("$.minute").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.greaterThanOrEqualTo(1), org.hamcrest.Matchers.lessThanOrEqualTo(15))));
        List<String> keys = JsonPath.read(start(job), "$.uploads[*].key");
        assertThat(keys).hasSize(8);
        String hourly = keys.stream().filter(key -> key.startsWith("521")).findFirst().orElseThrow();
        String changes = keys.stream().filter(key -> key.startsWith("517")).findFirst().orElseThrow();
        String empty = keys.stream().filter(key -> key.startsWith("521") && !key.equals(hourly)).findFirst().orElseThrow();
        LocalDate day = LocalDate.parse(changes.substring(4));

        file(job, hourly, hours(LocalDate.parse(hourly.substring(4)), "8;2;10.00")).andExpect(status().isNoContent());
        file(job, changes, changes(day)).andExpect(status().isNoContent());
        finish(job, false, "[\"" + empty + "=EMPTY\"]");
        eventually(() -> assertThat(jdbc.queryForObject("select count(*) from market_report_days "
                + "where store_id = ?::uuid and job_id is not null", Integer.class, storeId)).isZero());
        assertThat(jdbc.queryForObject("select count(*) from market_report_days where store_id = ?::uuid and complete",
                Integer.class, storeId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from market_report_days where store_id = ?::uuid "
                + "and attempts = 1 and last_error is not null", Integer.class, storeId)).isEqualTo(5);

        // Papierosy z multikodów znikają, pomidor z dwóch paragonów jest do poprawy, a sztuki z paragonu są razem.
        mvc.perform(get(api("/reports/till-price-changes?from=" + day + "&to=" + day)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashiersVisible").value(true))
                .andExpect(jsonPath("$.missingDays.length()").value(0))
                .andExpect(jsonPath("$.manualChanges").value(3))
                .andExpect(jsonPath("$.manualValue").value(-35.0))
                .andExpect(jsonPath("$.fixes.length()").value(1))
                .andExpect(jsonPath("$.fixes[0].name").value("POMIDOR; MALINOWY"))
                .andExpect(jsonPath("$.fixes[0].receipts").value(2))
                .andExpect(jsonPath("$.fixes[0].cashiers").value(2))
                .andExpect(jsonPath("$.lines[*].value", contains(-20.0, -10.0, -5.0)))
                .andExpect(jsonPath("$.lines[0].cashier").value("ANNA ŁĄCZNA"))
                .andExpect(jsonPath("$.promoChanges").value(2))
                .andExpect(jsonPath("$.promos[0].quantity").value(2.0));

        // W bazie zostają wszystkie ręczne zmiany, także papierosy.
        assertThat(jdbc.queryForObject("select count(*) from market_price_changes where store_id = ?::uuid",
                Integer.class, storeId)).isEqualTo(4);
    }

    @Test
    void macrosWithoutAnyReportPauseUntilTomorrow() throws Exception {
        for (int i = 0; i < 3; i++) {
            poll("1.49");
            String job = JsonPath.read(send(post(api("/market/run")), "").andExpect(status().isOk()).andReturn()
                    .getResponse().getContentAsString(), "$.id");
            start(job);
            int failures = i + 1;
            finish(job, false, "[]");
            eventually(() -> assertThat(jdbc.queryForObject("select failures from market_accounts "
                    + "where store_id = ?::uuid", Integer.class, storeId)).isEqualTo(failures));
        }
        mvc.perform(get(api("/market")).cookie(owner)).andExpect(jsonPath("$.pausedToday").value(true));
        // Nowe logowanie zdejmuje wstrzymanie.
        send(put(api("/market/account")), "{\"login\":\"8\",\"password\":\"\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.pausedToday").value(false)).andExpect(jsonPath("$.login").value("8"));
    }

    @Test
    void olderDaysAreOrderedByPerson() throws Exception {
        String body = "{\"reports\":[\"PRICE_CHANGES\"],\"from\":\"2026-03-02\",\"to\":\"2026-03-06\",\"again\":false}";
        send(post(api("/market/days")), body).andExpect(status().isConflict());
        send(put(api("/agents/features/MARKET_REPORTS_MACRO")), "{\"enabled\":true}").andExpect(status().isOk());
        send(post(api("/market/days")), body).andExpect(status().isOk())
                .andExpect(jsonPath("$.reports[1].report").value("PRICE_CHANGES"))
                .andExpect(jsonPath("$.reports[1].waiting").value(5))
                .andExpect(jsonPath("$.reports[0].waiting").value(0));
        send(post(api("/market/days")), body).andExpect(jsonPath("$.reports[1].waiting").value(5));
        send(post(api("/market/days")), body.replace("2026-03-06", TODAY.toString())).andExpect(status().isBadRequest());
    }

    // --- pomocnicze ---

    private void dispatch(Instant at) {
        reports.tryDispatch(UUID.fromString(storeId), at);
    }

    private String api(String path) {
        return "/api/stores/" + storeId + path;
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            String body) throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions agentPost(String path, String body) throws Exception {
        return mvc.perform(post("/api/store-agent" + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + agent)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void poll(String player) throws Exception {
        agentPost("/macro-jobs/poll", "{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,\"busy\":false,"
                + "\"playerVersion\":\"" + player + "\"}").andExpect(status().isOk());
    }

    private String start(String job) throws Exception {
        return agentPost("/macro-jobs/" + job + "/start", "").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
    }

    private void finish(String job, boolean ok, String codes) throws Exception {
        agentPost("/macro-jobs/" + job + "/finish", "{\"ok\":" + ok + ",\"message\":\"wynik\",\"codes\":" + codes + "}")
                .andExpect(status().isNoContent());
    }

    private ResultActions file(String job, String key, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/store-agent/macro-jobs/" + job + "/files")
                .file(new MockMultipartFile("file", key, "application/octet-stream", content)).param("key", key)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + agent));
    }

    private List<String> jobs() {
        return jdbc.queryForList("select id::text from agent_macro_jobs where store_id = ?::uuid "
                + "and kind = 'MARKET_REPORTS' order by created_at", String.class, storeId);
    }

    /** Wydruk 521: „godzina;klienci;brutto”. */
    private static byte[] hours(LocalDate day, String... rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document();
        PdfWriter.getInstance(document, out);
        document.open();
        document.add(new Paragraph("Data pocztkowa: " + DATE.format(day) + ", Data kocowa: " + DATE.format(day)
                + ", Kasy: '1'"));
        int customers = 0;
        BigDecimal gross = BigDecimal.ZERO;
        for (String row : rows) {
            String[] parts = row.split(";");
            int hour = Integer.parseInt(parts[0]);
            customers += Integer.parseInt(parts[1]);
            gross = gross.add(new BigDecimal(parts[2]));
            for (String cell : List.of(hour + " - " + (hour + 1), parts[1] + " (0)", "4.00", "6.00", "9.43", parts[2])) {
                document.add(new Paragraph(cell));
            }
        }
        for (String cell : List.of(String.valueOf(customers), "Sprzeda netto: " + gross, "Razem VAT: 0.00")) {
            document.add(new Paragraph(cell));
        }
        document.close();
        return out.toByteArray();
    }

    /** CSV 517: papieros, pomidor na dwóch paragonach (na drugim dwie sztuki), piwo i promocja. */
    private byte[] changes(LocalDate day) {
        product("5900000000017", "PAPIEROSY", "39 01 01");
        String date = DATE.format(day) + ", 08:45";
        return String.join("\r\n", "Raport zmian cen na kasie",
                "Przedział datowy: " + DATE.format(day) + " - " + DATE.format(day), "", "",
                "Nr. kasjera;Kasjer;PLU;Nazwa produktu;Nr parag.;Nr kasy;Data;Ilość;Cena przed zmianą;Cena po zmianie;"
                        + "Wart. zm. ceny;% zmiany ceny;Metoda obniżki",
                "1;ANNA ŁĄCZNA;5900000000017;PAPIEROSY;1;1;" + date + ";1,000;25,99;24,99;-1,00;3,85;ZC",
                "1;ANNA ŁĄCZNA;2300000000000;POMIDOR; MALINOWY;2;1;" + date + ";1,000;19,99;9,99;-10,00;50,03;ZC",
                "2;JAN;2300000000000;POMIDOR; MALINOWY;3;2;" + date + ";0,500;19,99;9,99;-5,00;50,03;ZC",
                "1;ANNA ŁĄCZNA;5900000000024;PIWO;4;1;" + date + ";1 000,000;0,03;0,01;-20,00;66,67;ZC",
                "1;ANNA ŁĄCZNA;5900000000031;SER;4;1;" + date + ";1,000;6,19;3,99;-2,20;35,54;PRO",
                "1;ANNA ŁĄCZNA;5900000000031;SER;4;1;" + date + ";1,000;6,19;3,99;-2,20;35,54;PRO", "")
                .getBytes(Charset.forName("windows-1250"));
    }

    private void product(String ean, String name, String nomenclature) {
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count, unchanged_count, missing_count)
                values (?::uuid, 'kartoteka.pdf', 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, '0000000000017', ?, ?, ?, 'szt', true, ?::uuid, ?::uuid)""", storeId, ean, name,
                nomenclature, imported, imported);
    }

    /** Koniec makra rozlicza się w tle: czekamy najwyżej 5 s. */
    private static void eventually(Runnable check) throws InterruptedException {
        for (int attempt = 0; ; attempt++) {
            try {
                check.run();
                return;
            } catch (AssertionError e) {
                if (attempt >= 50) {
                    throw e;
                }
                Thread.sleep(100);
            }
        }
    }
}
