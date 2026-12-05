package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.admin.component.AdminLogBuffer;
import com.intermanage.backend.admin.component.AdminLogWriter;
import com.intermanage.backend.admin.entity.LoginChannel;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.auth.security.BackgroundAccounts;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Wykrywanie nieprawidłowości: reguły na logach, jeden otwarty alert na przedmiot, sprawdzenie i przywrócenie. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=alert-szef",
        "app.bootstrap.owner-password=haslo-szefa-123"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminAlertIntegrationTests {

    private static final String OWNER = "alert-szef";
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
    JdbcTemplate jdbc;

    @Test
    void passwordGuessingRaisesOneAlertUntilChecked() throws Exception {
        Cookie admin = admin();
        String target = "ofiara-" + UUID.randomUUID().toString().substring(0, 8);
        for (int i = 0; i < 10; i++) {
            mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"" + target + "\",\"password\":\"zle-" + i + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        buffer.flush();

        mvc.perform(post("/api/admin/alerts/check").cookie(admin).with(csrf())).andExpect(status().isOk());
        String open = mvc.perform(get("/api/admin/alerts/open").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].rule", hasItem("LOGIN_FAILURES_IP")))
                .andExpect(jsonPath("$[?(@.rule == 'LOGIN_FAILURES_ACCOUNT')].subject", hasItem(target)))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.<List<String>>read(open, "$[?(@.rule == 'LOGIN_FAILURES_ACCOUNT' && @.subject == '"
                + target + "')].id").getFirst();
        // Poważny alert od razu idzie mailem do właścicieli (z adresem e-mail), średni nie.
        assertThat(JsonPath.<List<Object>>read(open, "$[?(@.rule == 'LOGIN_FAILURES_IP')].notifiedAt").getFirst())
                .isNotNull();
        assertThat(JsonPath.<List<Object>>read(open, "$[?(@.rule == 'LOGIN_FAILURES_ACCOUNT' && @.subject == '"
                + target + "')].notifiedAt").getFirst()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from outgoing_mails where kind = 'ADMIN_ALERT' "
                + "and recipient_email = 'szef@sklep.test'", Long.class)).isPositive();
        assertThat(JsonPath.<List<String>>read(open, "$[?(@.rule == 'LOGIN_FAILURES_ACCOUNT' && @.subject == '"
                + target + "')].detail").getFirst()).contains("adresów IP: 1");
        assertThat(JsonPath.<List<String>>read(open, "$[?(@.rule == 'LOGIN_FAILURES_ACCOUNT')].link"))
                .contains("/logowania?szukaj=" + target);

        // Kolejne sprawdzenie odświeża ten sam alert, nie dokłada drugiego.
        mvc.perform(post("/api/admin/alerts/check").cookie(admin).with(csrf()));
        String again = mvc.perform(get("/api/admin/alerts/open").cookie(admin)).andReturn().getResponse()
                .getContentAsString();
        assertThat(JsonPath.<List<Integer>>read(again, "$[?(@.subject == '" + target + "')].occurrences"))
                .containsExactly(2);

        // Sprawdzony nie wraca od razu z tych samych zdarzeń, ale da się go przywrócić.
        mvc.perform(post("/api/admin/alerts/" + id + "/resolve").cookie(admin).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolvedByName").isNotEmpty());
        mvc.perform(post("/api/admin/alerts/check").cookie(admin).with(csrf()));
        mvc.perform(get("/api/admin/alerts/open").cookie(admin))
                .andExpect(jsonPath("$[*].subject", not(hasItem(target))));
        mvc.perform(get("/api/admin/alerts/resolved").cookie(admin))
                .andExpect(jsonPath("$.items[*].id", hasItem(id)));
        mvc.perform(post("/api/admin/alerts/" + id + "/reopen").cookie(admin).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolvedAt").doesNotExist());
        mvc.perform(get("/api/admin/alerts/summary").cookie(admin))
                .andExpect(jsonPath("$.open").value(org.hamcrest.Matchers.greaterThan(0)));
    }

    @Test
    void ownerFromNewAddressIsFlaggedButNotOnFirstEverLogin() throws Exception {
        Cookie shop = shopLogin();
        Cookie admin = AdminCookies.of(shop, jwtService, backgroundAccounts);
        UUID ownerId = UUID.fromString(JsonPath.read(mvc.perform(get("/api/auth/me").cookie(shop))
                .andReturn().getResponse().getContentAsString(), "$.id"));
        Instant now = Instant.now();
        writer.save(List.of(), List.of(
                new LoginLogEntry(now.minus(Duration.ofDays(3)), LoginChannel.WEB, LoginResult.SUCCESS, OWNER,
                        ownerId, "10.1.1.1", null),
                new LoginLogEntry(now, LoginChannel.WEB, LoginResult.SUCCESS, OWNER, ownerId, "10.1.1.1", null),
                new LoginLogEntry(now, LoginChannel.WEB, LoginResult.SUCCESS, OWNER, ownerId, "203.0.113.7",
                        null)));

        mvc.perform(post("/api/admin/alerts/check").cookie(admin).with(csrf()));
        mvc.perform(get("/api/admin/alerts/open").cookie(admin))
                .andExpect(jsonPath("$[?(@.rule == 'OWNER_NEW_ADDRESS')].subject", hasItem(OWNER + "@203.0.113.7")))
                .andExpect(jsonPath("$[?(@.rule == 'OWNER_NEW_ADDRESS')].subject",
                        not(hasItem(OWNER + "@10.1.1.1"))));
    }

    @Test
    void alertsAreOnlyInPanel() throws Exception {
        Cookie shop = shopLogin();
        mvc.perform(get("/api/admin/alerts/open").cookie(shop)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/alerts/rules").cookie(AdminCookies.of(shop, jwtService, backgroundAccounts)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].rule", hasItem("ADMIN_PANEL_ATTEMPT")));
    }

    private Cookie admin() throws Exception {
        return AdminCookies.of(shopLogin(), jwtService, backgroundAccounts);
    }

    /** Właściciel z adresem e-mail, żeby poważne alerty miały do kogo iść (przed każdym sprawdzeniem w tej klasie). */
    private Cookie shopLogin() throws Exception {
        jdbc.update("update users set email = 'szef@sklep.test' where username = ?", OWNER);
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + OWNER + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
