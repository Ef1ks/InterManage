package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.intermanage.backend.common.component.Totp;
import com.intermanage.backend.auth.security.AdminSession;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Panel administratora: hasło właściciela, potem kod z aplikacji uwierzytelniającej, osobna sesja. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=szef",
        "app.bootstrap.owner-password=haslo-szefa-123",
        "app.secret-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.rate-limit.enabled=true"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminPanelIntegrationTests {

    private static final String OWNER = "szef";
    private static final String PASSWORD = "haslo-szefa-123";

    @Autowired
    MockMvc mvc;

    @Test
    void ownerConnectsAuthenticatorAndEntersPanelOnlyWithCode() throws Exception {
        mvc.perform(get("/api/admin/session")).andExpect(status().isUnauthorized());

        // Pierwsze logowanie: po haśle najpierw połączenie aplikacji.
        MvcResult first = adminLogin(PASSWORD);
        assertThat(JsonPath.<String>read(first.getResponse().getContentAsString(), "$.next")).isEqualTo("ENROLL");
        Cookie pending = cookie(first, AdminSession.PENDING_COOKIE);

        // Samo hasło nie otwiera panelu.
        mvc.perform(get("/api/admin/session").cookie(pending)).andExpect(status().isUnauthorized());

        String secret = JsonPath.read(mvc.perform(post("/api/admin/auth/enrollment").cookie(pending).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrSvg").value(org.hamcrest.Matchers.startsWith("<svg")))
                .andExpect(jsonPath("$.uri").value(org.hamcrest.Matchers.startsWith("otpauth://totp/")))
                .andReturn().getResponse().getContentAsString(), "$.secret");
        // Odświeżenie strony pokazuje ten sam kod QR, dopóki aplikacja nie jest potwierdzona.
        mvc.perform(post("/api/admin/auth/enrollment").cookie(pending).with(csrf()))
                .andExpect(jsonPath("$.secret").value(secret));

        mvc.perform(code(pending, "000000")).andExpect(status().isUnauthorized());
        Instant now = Instant.now();
        MvcResult opened = mvc.perform(code(pending, Totp.codeAt(secret, now))).andExpect(status().isNoContent())
                .andReturn();
        Cookie admin = cookie(opened, AdminSession.COOKIE);
        assertThat(admin.getMaxAge()).isEqualTo(-1);

        mvc.perform(get("/api/admin/session").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(OWNER));
        // Sesja panelu daje też narzędzia właściciela, z których korzysta panel (konta, sklepy).
        mvc.perform(get("/api/settings/users").cookie(admin)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(admin)).andExpect(status().isOk());

        // Aplikacja jest połączona: kolejne logowanie prosi o kod, a połączyć jej drugi raz się nie da.
        MvcResult second = adminLogin(PASSWORD);
        assertThat(JsonPath.<String>read(second.getResponse().getContentAsString(), "$.next")).isEqualTo("CODE");
        Cookie pendingAgain = cookie(second, AdminSession.PENDING_COOKIE);
        mvc.perform(post("/api/admin/auth/enrollment").cookie(pendingAgain).with(csrf()))
                .andExpect(status().isConflict());
        // Ten sam kod drugi raz nie przechodzi (podsłuchany kod nic nie da), następny tak.
        mvc.perform(code(pendingAgain, Totp.codeAt(secret, now))).andExpect(status().isUnauthorized());
        mvc.perform(code(pendingAgain, Totp.codeAt(secret, now.plusSeconds(30)))).andExpect(status().isNoContent());

        // Wylogowanie czyści sesję panelu.
        Cookie cleared = mvc.perform(post("/api/admin/auth/logout").cookie(admin).with(csrf()))
                .andExpect(status().isNoContent())
                .andReturn().getResponse().getCookie(AdminSession.COOKIE);
        assertThat(cleared.getMaxAge()).isZero();

        // Po serii błędnych kodów konto czeka, także z dobrym kodem i po ponownym haśle.
        Cookie guessing = cookie(adminLogin(PASSWORD), AdminSession.PENDING_COOKIE);
        for (int i = 0; i < 4; i++) {
            mvc.perform(code(guessing, "123456")).andExpect(status().isUnauthorized());
        }
        Cookie guessingAgain = cookie(adminLogin(PASSWORD), AdminSession.PENDING_COOKIE);
        mvc.perform(code(guessingAgain, "123456")).andExpect(status().isUnauthorized());
        mvc.perform(code(guessingAgain, Totp.codeAt(secret, now.plus(Duration.ofSeconds(60)))))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void shopLoginDoesNotOpenPanel() throws Exception {
        Cookie shop = cookie(mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + OWNER + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn(), JwtService.COOKIE_NAME);
        mvc.perform(get("/api/admin/session").cookie(shop)).andExpect(status().isForbidden());
        // Konta firmy są tylko w panelu: logowanie właściciela w sklepie ich nie otwiera.
        mvc.perform(get("/api/settings/users").cookie(shop)).andExpect(status().isForbidden());
        mvc.perform(get("/api/settings/stores").cookie(shop)).andExpect(status().isOk());
        // Token sklepu podłożony pod ciasteczko panelu też nie przechodzi (inne przeznaczenie tokenu).
        mvc.perform(get("/api/admin/session").cookie(new Cookie(AdminSession.COOKIE, shop.getValue())))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + OWNER + "\",\"password\":\"zle-haslo\"}"))
                .andExpect(status().isUnauthorized());
    }

    private MvcResult adminLogin(String password) throws Exception {
        return mvc.perform(post("/api/admin/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + OWNER + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
    }

    private static org.springframework.test.web.servlet.RequestBuilder code(Cookie pending, String code) {
        return post("/api/admin/auth/code").cookie(pending).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}");
    }

    private static Cookie cookie(MvcResult result, String name) {
        Cookie cookie = result.getResponse().getCookie(name);
        assertThat(cookie).as(name).isNotNull();
        return cookie;
    }
}
