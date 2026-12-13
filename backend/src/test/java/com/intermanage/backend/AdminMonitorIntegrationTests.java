package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.admin.component.AdminLogBuffer;
import com.intermanage.backend.admin.component.AdminLogWriter;
import com.intermanage.backend.admin.component.RequestLogFilter;
import com.intermanage.backend.admin.entity.LoginChannel;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.admin.entity.RequestLogEntry;
import com.intermanage.backend.admin.repository.RequestLogRepository;
import com.intermanage.backend.admin.service.AdminLogService;
import com.intermanage.backend.auth.security.BackgroundAccounts;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Logi w panelu administratora: żądania, logowania, log backendu na żywo, zadania w tle, serwer i baza. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=monitor-szef",
        "app.bootstrap.owner-password=haslo-szefa-123"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminMonitorIntegrationTests {

    private static final String OWNER = "monitor-szef";
    private static final String PASSWORD = "haslo-szefa-123";

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @Autowired
    BackgroundAccounts backgroundAccounts;

    @Autowired
    AdminLogBuffer buffer;

    @Autowired
    AdminLogWriter writer;

    @Autowired
    AdminLogService logService;

    @Autowired
    RequestLogRepository requests;

    @Test
    void requestsAndLoginsAreLoggedWithAddressAndResult() throws Exception {
        mvc.perform(login("zle-haslo")).andExpect(status().isUnauthorized());
        Cookie shop = mvc.perform(login(PASSWORD)).andExpect(status().isOk()).andReturn().getResponse()
                .getCookie(JwtService.COOKIE_NAME);
        mvc.perform(get("/api/auth/me").cookie(shop).header("User-Agent", "Test/1.0")).andExpect(status().isOk());
        // Logi są tylko w panelu: logowanie właściciela w sklepie ich nie otwiera.
        mvc.perform(get("/api/admin/requests").cookie(shop)).andExpect(status().isForbidden());
        buffer.flush();

        Cookie admin = AdminCookies.of(shop, jwtService, backgroundAccounts);
        mvc.perform(get("/api/admin/logins").cookie(admin).param("query", OWNER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].result").value("SUCCESS"))
                .andExpect(jsonPath("$.items[0].channel").value("WEB"))
                .andExpect(jsonPath("$.items[0].ip").value("127.0.0.1"))
                .andExpect(jsonPath("$.items[1].result").value("BAD_CREDENTIALS"));
        mvc.perform(get("/api/admin/logins").cookie(admin).param("query", OWNER).param("result", "FAILED"))
                .andExpect(jsonPath("$.items.length()").value(1));

        String json = mvc.perform(get("/api/admin/requests").cookie(admin).param("query", "/api/auth/me " + OWNER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(json, "$.items[0].path")).isEqualTo("/api/auth/me");
        assertThat(JsonPath.<String>read(json, "$.items[0].userAgent")).isEqualTo("Test/1.0");
        assertThat(JsonPath.<Integer>read(json, "$.items[0].status")).isEqualTo(200);
        // Odmowa (403) też jest w logu, a odczyty samego panelu nie.
        mvc.perform(get("/api/admin/requests").cookie(admin).param("status", "DENIED").param("query", "admin"))
                .andExpect(jsonPath("$.items[*].path", hasItem("/api/admin/requests")));
        buffer.flush();
        List<String> adminReads = JsonPath.read(mvc.perform(get("/api/admin/requests").cookie(admin)
                        .param("status", "ALL").param("query", "/api/admin/logins"))
                .andReturn().getResponse().getContentAsString(), "$.items[*].status");
        assertThat(adminReads).isEmpty();
    }

    @Test
    void requestsHaveDescriptionAndOrigin() throws Exception {
        Cookie shop = mvc.perform(login(PASSWORD)).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String tag = "opis" + System.nanoTime();
        java.net.URI me = java.net.URI.create("/api/auth/me?znak=" + tag);
        mvc.perform(get(me).cookie(shop)
                .header(RequestLogFilter.ORIGIN_HEADER, "user")).andExpect(status().isOk());
        mvc.perform(get(me).cookie(shop)
                .header(RequestLogFilter.ORIGIN_HEADER, "auto")).andExpect(status().isOk());
        // Obecność w czacie jest zawsze automatyczna, bez względu na nagłówek.
        mvc.perform(post(java.net.URI.create("/api/chat/presence?znak=" + tag)).with(csrf()).cookie(shop)
                .header(RequestLogFilter.ORIGIN_HEADER, "user"));
        mvc.perform(get(me).cookie(shop)).andExpect(status().isOk());
        buffer.flush();

        Cookie admin = AdminCookies.of(shop, jwtService, backgroundAccounts);
        String json = mvc.perform(get("/api/admin/requests").cookie(admin).param("query", tag))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> origins = JsonPath.read(json, "$.items[*].origin");
        assertThat(origins).containsExactly(null, "AUTO", "AUTO", "USER");
        assertThat(JsonPath.<String>read(json, "$.items[0].description.area")).isEqualTo("Konto");
        assertThat(JsonPath.<String>read(json, "$.items[0].description.action")).isEqualTo("Zalogowane konto");
        assertThat(JsonPath.<String>read(json, "$.items[1].description.action")).isEqualTo("Obecność (co minutę)");

        mvc.perform(get("/api/admin/requests").cookie(admin).param("query", tag).param("origin", "USER"))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/admin/requests").cookie(admin).param("query", tag).param("origin", "UNKNOWN"))
                .andExpect(jsonPath("$.items.length()").value(1));
        // Wyszukiwarka szuka też w opisach: „obecność” znajduje ścieżkę /api/chat/presence.
        mvc.perform(get("/api/admin/requests").cookie(admin).param("query", tag + " obecność"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].path").value("/api/chat/presence"));
    }

    @Test
    void requestContentIsLoggedWithoutSecrets() throws Exception {
        String user = "tresc-" + System.nanoTime();
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"Tajne-Haslo-99\",\"pin\":\"4321\","
                        + "\"photo\":\"" + "A".repeat(500) + "\"}"));
        Cookie shop = mvc.perform(login(PASSWORD)).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        mvc.perform(get(java.net.URI.create("/api/auth/me?szukaj=mleko%202%25&token=sekret-123")).cookie(shop));
        buffer.flush();

        Cookie admin = AdminCookies.of(shop, jwtService, backgroundAccounts);
        String json = mvc.perform(get("/api/admin/requests").cookie(admin).param("query", user))
                .andReturn().getResponse().getContentAsString();
        String body = JsonPath.<String>read(json, "$.items[0].body");
        assertThat(body).contains(user, "\"password\":\"***\"", "\"pin\":\"***\"", "[500 znaków]")
                .doesNotContain("Tajne-Haslo-99", "4321");
        String query = JsonPath.read(mvc.perform(get("/api/admin/requests").cookie(admin).param("query", "mleko"))
                .andReturn().getResponse().getContentAsString(), "$.items[0].query");
        assertThat(query).isEqualTo("szukaj=mleko 2%&token=***");
    }

    @Test
    void oldEntriesAreRemovedAfterRetention() {
        Instant old = Instant.now().minus(Duration.ofDays(400));
        RequestLogEntry oldRequest = new RequestLogEntry(old, "GET", "/api/stary", 200, 5, "10.0.0.1", null, null,
                null, null, null, null);
        RequestLogEntry fresh = new RequestLogEntry(Instant.now(), "GET", "/api/nowy", 200, 5, "10.0.0.1", null,
                null, null, null, null, null);
        writer.save(List.of(oldRequest, fresh), List.of(new LoginLogEntry(old, LoginChannel.WEB,
                LoginResult.BAD_CREDENTIALS, "ktos", null, "10.0.0.1", null)));

        logService.cleanUp();

        assertThat(requests.existsById(oldRequest.getId())).isFalse();
        assertThat(requests.existsById(fresh.getId())).isTrue();
    }

    @Test
    void panelShowsBackendLogJobsAndServer() throws Exception {
        Cookie shop = mvc.perform(login(PASSWORD)).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        Cookie admin = AdminCookies.of(shop, jwtService, backgroundAccounts);

        long start = ((Number) JsonPath.read(mvc.perform(get("/api/admin/logs").cookie(admin))
                .andReturn().getResponse().getContentAsString(), "$.nextId")).longValue();
        LoggerFactory.getLogger("com.intermanage.backend.test").warn("Wpis testowy do ogona logu");
        mvc.perform(get("/api/admin/logs").cookie(admin).param("after", String.valueOf(start - 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[*].message", hasItem("Wpis testowy do ogona logu")));
        // Id większe niż ogon (backend po restarcie): od początku ogona.
        mvc.perform(get("/api/admin/logs").cookie(admin).param("after", "999999999"))
                .andExpect(jsonPath("$.entries.length()").value(greaterThan(0)));

        mvc.perform(get("/api/admin/jobs").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.method == 'cleanUp')].schedule").value(hasItem("cron 0 40 3 * * *")))
                .andExpect(jsonPath("$[?(@.method == 'cleanUp')].module").value(hasItem("Panel administratora")));

        mvc.perform(get("/api/admin/server").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.database.sizeBytes").value(greaterThan(0L), Long.class))
                .andExpect(jsonPath("$.database.tables.length()").value(greaterThan(0)))
                .andExpect(jsonPath("$.jvm.heapUsed").value(greaterThan(0L), Long.class))
                .andExpect(jsonPath("$.app.version").value("dev"));
    }

    private static org.springframework.test.web.servlet.RequestBuilder login(String password) {
        return post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + OWNER + "\",\"password\":\"" + password + "\"}");
    }
}
