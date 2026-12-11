package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        // Hasło portalu (i sekret TOTP) jest szyfrowane; w CI nie ma APP_SECRET_KEY (lokalnie bywa w backend/.env).
        "app.secret-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class AuthAndRolesIntegrationTests {

    private static final String OWNER = "wlasciciel";
    private static final String OWNER_PASSWORD = "haslo-wlasciciela";
    private static String defaultStoreId;

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @Autowired
    com.intermanage.backend.auth.security.BackgroundAccounts backgroundAccounts;

    /** Sesja panelu administratora właściciela (konta firmy są tylko w panelu). */
    private Cookie admin(Cookie owner) {
        return AdminCookies.of(owner, jwtService, backgroundAccounts);
    }

    @Autowired
    RecordingAccountMailer mailer;

    @Test
    void meRequiresLogin() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void invitedUserActivatesAccountAndMustSetPasswordFirst() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{\"SALES\":\"VIEW\"}");
        String username = inviteUser(owner, roleId);

        // Przed aktywacją konto nie ma hasła - nie da się zalogować.
        mvc.perform(loginRequest(username, "")).andExpect(status().isBadRequest());
        mvc.perform(loginRequest(username, "cokolwiek-123")).andExpect(status().isUnauthorized());

        String token = mailer.lastTokenFor(emailOf(username));
        mvc.perform(activateRequest(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordChangeRequired").value(true));

        // Dopóki hasło nie jest ustawione, link działa dalej (strona zamknięta przed hasłem, skaner poczty).
        Cookie invited = tokenCookie(mvc.perform(activateRequest(token)).andExpect(status().isOk()).andReturn());

        // Dopóki hasło nie jest ustawione, reszta API jest zablokowana.
        mvc.perform(get("/api/auth/me").cookie(invited)).andExpect(status().isOk());
        mvc.perform(get("/api/permission-categories").cookie(invited)).andExpect(status().isForbidden());
        mvc.perform(put("/api/auth/password").cookie(invited).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"x\",\"newPassword\":\"nowe-haslo-123\"}"))
                .andExpect(status().isForbidden());

        MvcResult setUp = mvc.perform(setUpPasswordRequest("haslo-pracownika").cookie(invited))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordChangeRequired").value(false))
                .andExpect(jsonPath("$.permissions.SALES").value("VIEW"))
                .andReturn();
        mvc.perform(get("/api/permission-categories").cookie(tokenCookie(setUp))).andExpect(status().isOk());
        mvc.perform(setUpPasswordRequest("inne-haslo-123").cookie(tokenCookie(setUp))).andExpect(status().isConflict());
        // Ustawienie hasła kończy aktywację: link już nie loguje.
        mvc.perform(activateRequest(token)).andExpect(status().isBadRequest());
        login(username, "haslo-pracownika");
    }

    @Test
    void resendingActivationLinkInvalidatesThePreviousOne() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = inviteUser(owner, roleId);
        String firstToken = mailer.lastTokenFor(emailOf(username));

        mvc.perform(post("/api/settings/users/" + userId(owner, username) + "/activation-link").cookie(admin(owner)).with(csrf()))
                .andExpect(status().isNoContent());

        mvc.perform(activateRequest(firstToken)).andExpect(status().isBadRequest());
        mvc.perform(activateRequest(mailer.lastTokenFor(emailOf(username)))).andExpect(status().isOk());
    }

    @Test
    void temporaryPasswordFromOwnerMustBeChanged() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = createUser(owner, roleId);
        String userId = userId(owner, username);

        mvc.perform(put("/api/settings/users/" + userId).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Jan\",\"email\":\"" + emailOf(username) + "\",\"owner\":false,"
                                + "\"enabled\":true,\"newPassword\":\"tymczasowe-123\"}"))
                .andExpect(status().isOk());

        Cookie employee = login(username, "tymczasowe-123");
        mvc.perform(get("/api/auth/me").cookie(employee))
                .andExpect(jsonPath("$.passwordChangeRequired").value(true));
        mvc.perform(get("/api/permission-categories").cookie(employee)).andExpect(status().isForbidden());
    }

    @Test
    void userCanLogInWithEmailInsteadOfLogin() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = createUser(owner, roleId);
        mvc.perform(put("/api/settings/users/" + userId(owner, username)).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Jan\",\"email\":\"" + emailOf(username) + "\",\"owner\":false,"
                                + "\"enabled\":true,\"newPassword\":\"haslo-z-maila-1\"}"))
                .andExpect(status().isOk());

        Cookie byEmail = login(" " + emailOf(username).toUpperCase() + " ", "haslo-z-maila-1");
        mvc.perform(get("/api/auth/me").cookie(byEmail))
                .andExpect(jsonPath("$.username").value(username));
        mvc.perform(loginRequest(emailOf(username), "zle-haslo")).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest("nikt-" + emailOf(username), "haslo-z-maila-1")).andExpect(status().isUnauthorized());
    }

    @Test
    void duplicateEmailIsRejected() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = inviteUser(owner, roleId);

        mvc.perform(post("/api/settings/users").cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"inny" + username + "\",\"displayName\":\"Jan\","
                                + "\"email\":\"" + emailOf(username).toUpperCase() + "\",\"owner\":false}"))
                .andExpect(status().isConflict());
    }

    @Test
    void logoutClearsTokenCookie() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);

        MvcResult result = mvc.perform(post("/api/auth/logout").cookie(owner).with(csrf()))
                .andExpect(status().isNoContent())
                .andReturn();
        Cookie cleared = result.getResponse().getCookie(JwtService.COOKIE_NAME);
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();
    }

    @Test
    void rememberMeGivesPersistentCookieAndPlainLoginSessionCookie() throws Exception {
        assertThat(login(OWNER, OWNER_PASSWORD).getMaxAge()).isEqualTo(-1);

        MvcResult remembered = mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + OWNER + "\",\"password\":\"" + OWNER_PASSWORD
                                + "\",\"rememberMe\":true}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = tokenCookie(remembered);
        assertThat(cookie.getMaxAge()).isEqualTo((int) java.time.Duration.ofDays(30).toSeconds());
        mvc.perform(get("/api/auth/me").cookie(cookie)).andExpect(status().isOk());
    }

    @Test
    void invalidTokenIsRejectedButDoesNotBlockLogin() throws Exception {
        Cookie forged = new Cookie(JwtService.COOKIE_NAME, "nie-jest-to-jwt");

        mvc.perform(get("/api/auth/me").cookie(forged)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(OWNER, OWNER_PASSWORD).cookie(forged)).andExpect(status().isOk());
    }

    @Test
    void ownerLogsInAndHasAllPermissions() throws Exception {
        Cookie session = login(OWNER, OWNER_PASSWORD);

        mvc.perform(get("/api/auth/me").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value(true))
                .andExpect(jsonPath("$.permissions.SALES").value("EDIT"))
                .andExpect(jsonPath("$.permissions.IMPORTS").value("EDIT"));
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        mvc.perform(loginRequest(OWNER, "zle-haslo"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Nieprawidłowy login lub hasło"));
    }

    @Test
    void mutatingRequestWithoutCsrfIsRejected() throws Exception {
        Cookie session = login(OWNER, OWNER_PASSWORD);

        mvc.perform(post("/api/settings/users").cookie(admin(session))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bezcsrf\",\"displayName\":\"Bez CSRF\",\"email\":\"b@sklep.test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void dynamicRoleGrantsOnlyAssignedCategories() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{\"SALES\":\"VIEW\",\"INVENTORY\":\"EDIT\"}");
        String username = createUser(owner, roleId);

        Cookie employee = login(username, "haslo-pracownika");
        mvc.perform(get("/api/auth/me").cookie(employee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value(false))
                .andExpect(jsonPath("$.permissions.SALES").value("VIEW"))
                .andExpect(jsonPath("$.permissions.INVENTORY").value("EDIT"))
                .andExpect(jsonPath("$.permissions.STAFF").doesNotExist())
                .andExpect(jsonPath("$.storePermissions['" + defaultStore(owner) + "'].SALES").value("VIEW"));

        mvc.perform(get("/api/settings/users").cookie(employee)).andExpect(status().isForbidden());
    }

    @Test
    void roleChangeAppliesToExistingSession() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{\"SALES\":\"VIEW\"}");
        String username = createUser(owner, roleId);
        Cookie employee = login(username, "haslo-pracownika");

        mvc.perform(put("/api/stores/" + defaultStore(owner) + "/roles/" + roleId).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zmieniona " + UUID.randomUUID() + "\",\"permissions\":{\"STAFF\":\"EDIT\"}}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/auth/me").cookie(employee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions.SALES").doesNotExist())
                .andExpect(jsonPath("$.permissions.STAFF").value("EDIT"));
    }

    @Test
    void disablingUserEndsTheirSession() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = createUser(owner, roleId);
        String userId = userId(owner, username);
        Cookie employee = login(username, "haslo-pracownika");

        mvc.perform(put("/api/settings/users/" + userId).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Jan\",\"email\":\"" + emailOf(username) + "\",\"owner\":false,"
                                + "\"enabled\":false}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(username, "haslo-pracownika"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerDeletesUserAndRestoresIt() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = createUser(owner, roleId);
        String userId = userId(owner, username);
        Cookie employee = login(username, "haslo-pracownika");

        mvc.perform(delete("/api/settings/users/" + userId).cookie(admin(owner)).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(username, "haslo-pracownika")).andExpect(status().isUnauthorized());
        String list = mvc.perform(get("/api/settings/users").cookie(admin(owner))).andReturn().getResponse()
                .getContentAsString();
        assertThat(list).doesNotContain(username);

        // Adres usuniętego konta jest wolny, ale wtedy przywrócenie się nie uda, dopóki go nie zwolnimy.
        mvc.perform(post("/api/settings/users").cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "x\",\"displayName\":\"Jan\",\"email\":\""
                                + emailOf(username) + "\",\"owner\":false,\"storeIds\":[\""
                                + defaultStore(owner) + "\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/settings/users/" + userId + "/restore").cookie(admin(owner)).with(csrf()))
                .andExpect(status().isConflict());
        String otherId = userId(owner, username + "x");
        mvc.perform(delete("/api/settings/users/" + otherId).cookie(admin(owner)).with(csrf()))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/settings/users/" + userId + "/restore").cookie(admin(owner)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
        login(username, "haslo-pracownika");

        // Siebie właściciel nie usunie.
        String ownerId = userId(owner, OWNER);
        mvc.perform(delete("/api/settings/users/" + ownerId).cookie(admin(owner)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void passwordResetByOwnerEndsOldSessions() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = createUser(owner, roleId);
        String userId = userId(owner, username);
        Cookie employee = login(username, "haslo-pracownika");

        mvc.perform(put("/api/settings/users/" + userId).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Jan\",\"email\":\"" + emailOf(username) + "\",\"owner\":false,"
                                + "\"enabled\":true,\"newPassword\":\"nowe-haslo-123\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(status().isUnauthorized());
        login(username, "nowe-haslo-123");
    }

    @Test
    void ownChangePasswordKeepsCurrentDevice() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = createUser(owner, roleId);
        Cookie employee = login(username, "haslo-pracownika");

        mvc.perform(put("/api/auth/password").cookie(employee).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"zle\",\"newPassword\":\"nowe-haslo-123\"}"))
                .andExpect(status().isBadRequest());

        MvcResult changed = mvc.perform(put("/api/auth/password").cookie(employee).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"haslo-pracownika\",\"newPassword\":\"nowe-haslo-123\"}"))
                .andExpect(status().isNoContent())
                .andReturn();

        // Bieżące urządzenie dostaje nowy token, stary (np. z innego urządzenia) przestaje działać.
        mvc.perform(get("/api/auth/me").cookie(tokenCookie(changed))).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(status().isUnauthorized());
        login(username, "nowe-haslo-123");
    }

    @Test
    void ownerRoleIsProtected() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        MvcResult me = mvc.perform(get("/api/auth/me").cookie(owner)).andReturn();
        String ownerId = ((String) JsonPath.read(me.getResponse().getContentAsString(), "$.id"));
        // Jedyny właściciel nie może odebrać sobie roli ani się zablokować.
        mvc.perform(put("/api/settings/users/" + ownerId).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Właściciel\",\"owner\":false,\"enabled\":true}"))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/settings/users/" + ownerId).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Właściciel\",\"owner\":true,\"enabled\":false}"))
                .andExpect(status().isConflict());
    }

    @Test
    void roleInUseCannotBeDeleted() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        createUser(owner, roleId);

        mvc.perform(delete("/api/stores/" + defaultStore(owner) + "/roles/" + roleId).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void validationErrorsAreReturnedPerField() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);

        mvc.perform(post("/api/settings/users").cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"a\",\"displayName\":\"\",\"email\":\"to-nie-mail\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists())
                .andExpect(jsonPath("$.errors.email").exists());
    }

    @Test
    void employeeWorksOnlyInAssignedStores() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String assigned = createStore(owner);
        String other = createStore(owner);
        String roleId = createRole(owner, "{\"IMPORTS\":\"VIEW\"}");
        String username = createUser(owner, roleId);
        String assignedRank = createRank(owner, assigned, "{\"IMPORTS\":\"VIEW\"}");

        mvc.perform(put("/api/settings/users/" + userId(owner, username)).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Jan\",\"email\":\"" + emailOf(username) + "\",\"owner\":false,"
                                + "\"enabled\":true,\"storeIds\":[\"" + assigned + "\"],\"storeRoles\":{\"" + assigned
                                + "\":\"" + assignedRank + "\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storeIds[0]").value(assigned));

        Cookie employee = login(username, "haslo-pracownika");
        mvc.perform(get("/api/auth/me").cookie(employee))
                .andExpect(jsonPath("$.stores.length()").value(1))
                .andExpect(jsonPath("$.stores[0].id").value(assigned));
        mvc.perform(get("/api/stores/" + assigned + "/imports/products").cookie(employee)).andExpect(status().isOk());
        mvc.perform(get("/api/stores/" + other + "/imports/products").cookie(employee)).andExpect(status().isForbidden());
        mvc.perform(get("/api/settings/stores").cookie(employee)).andExpect(status().isForbidden());

        // Wyłączony sklep znika pracownikowi z wyboru i z dostępu.
        mvc.perform(put("/api/settings/stores/" + assigned).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber(owner, assigned) + "\",\"name\":\"Zamkniety\",\"active\":false}"))
                .andExpect(status().isOk());
        // Bez żadnego aktywnego sklepu sesja się kończy, a ponowne logowanie jest blokowane.
        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(username, "haslo-pracownika"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("sklepu")));
    }

    @Test
    void employeeWithoutStoreCannotActivateUntilStoreIsAssigned() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String roleId = createRole(owner, "{}");
        String username = inviteUser(owner, roleId, "[]");
        String token = mailer.lastTokenFor(emailOf(username));

        mvc.perform(activateRequest(token)).andExpect(status().isForbidden());

        // Odrzucony link nie został zużyty: po przypisaniu sklepu ten sam link działa.
        mvc.perform(put("/api/settings/users/" + userId(owner, username)).cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Jan\",\"email\":\"" + emailOf(username) + "\",\"owner\":false,"
                                + "\"enabled\":true,\"storeIds\":[\"" + defaultStore(owner) + "\"]}"))
                .andExpect(status().isOk());
        mvc.perform(activateRequest(token)).andExpect(status().isOk());
    }

    @Test
    void ownerLogsInWithoutAnyStore() throws Exception {
        mvc.perform(get("/api/auth/me").cookie(login(OWNER, OWNER_PASSWORD))).andExpect(status().isOk());
    }

    @Test
    void storeNumbersAreUnique() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String storeId = createStore(owner);
        mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber(owner, storeId) + "\",\"name\":\"Drugi\",\"active\":true}"))
                .andExpect(status().isConflict());
    }

    @Test
    void forgottenPasswordLinkSetsNewPasswordOnce() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String username = createUser(owner, createRole(owner, "{}"));
        Cookie before = login(username, "haslo-pracownika");

        // Odpowiedź ta sama dla nieznanego konta, nic nie idzie.
        mvc.perform(resetRequest("nie-ma-takiego@sklep.test")).andExpect(status().isNoContent());
        mvc.perform(resetRequest(emailOf(username))).andExpect(status().isNoContent());
        String token = mailer.lastTokenFor(emailOf(username));

        mvc.perform(get("/api/auth/password/reset").param("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(username));
        mvc.perform(resetConfirm(token, "nowe-haslo-123")).andExpect(status().isNoContent());

        // Nowe hasło wylogowuje wszędzie, stare przestaje działać, link drugi raz nie działa.
        mvc.perform(get("/api/auth/me").cookie(before)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(username, "haslo-pracownika")).andExpect(status().isUnauthorized());
        login(username, "nowe-haslo-123");
        mvc.perform(resetConfirm(token, "inne-haslo-123")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/auth/password/reset").param("token", token)).andExpect(status().isBadRequest());
    }

    @Test
    void twoFactorCodeIsRequiredAtLoginAfterEnabling() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        String username = createUser(owner, createRole(owner, "{}"));
        String email = emailOf(username);
        Cookie employee = login(username, "haslo-pracownika");

        // Kody na e-mail: obowiązują dopiero po wpisaniu kodu z maila.
        mvc.perform(twoFactorPost(employee, "/email", "{\"currentPassword\":\"zle-haslo\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(twoFactorPost(employee, "/email", "{\"currentPassword\":\"haslo-pracownika\"}"))
                .andExpect(status().isNoContent());
        login(username, "haslo-pracownika");
        mvc.perform(twoFactorPost(employee, "/email/confirm", "{\"code\":\"" + otherCode(mailer.lastCodeFor(email)) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(twoFactorPost(employee, "/email/confirm", "{\"code\":\"" + mailer.lastCodeFor(email) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.method").value("EMAIL"));

        // Hasło już nie loguje: 202 z krokiem kodu, bez ciasteczka.
        MvcResult step = mvc.perform(loginRequest(username, "haslo-pracownika"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.method").value("EMAIL"))
                .andReturn();
        assertThat(step.getResponse().getCookie(JwtService.COOKIE_NAME)).isNull();
        String challenge = JsonPath.read(step.getResponse().getContentAsString(), "$.challenge");
        String code = mailer.lastCodeFor(email);
        mvc.perform(secondStep("/api/auth/login/two-factor", challenge, otherCode(code)))
                .andExpect(status().isUnauthorized());
        tokenCookie(mvc.perform(secondStep("/api/auth/login/two-factor", challenge, code))
                .andExpect(status().isOk()).andReturn());
        // Krok zużyty: ten sam kod drugi raz nie loguje.
        mvc.perform(secondStep("/api/auth/login/two-factor", challenge, code)).andExpect(status().isUnauthorized());

        // Aplikacja mobilna: też kod, token dopiero po nim.
        String mobileStep = JsonPath.read(mvc.perform(post("/api/auth/mobile/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString(), "$.challenge");
        mvc.perform(post("/api/auth/mobile/login/two-factor").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challenge\":\"" + mobileStep + "\",\"code\":\"" + mailer.lastCodeFor(email) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        // Zmiana na aplikację uwierzytelniającą: kod QR, potwierdzenie kodem z aplikacji.
        String secret = JsonPath.read(mvc.perform(twoFactorPost(employee, "/totp",
                        "{\"currentPassword\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrSvg").isNotEmpty())
                .andReturn().getResponse().getContentAsString(), "$.secret");
        java.time.Instant now = java.time.Instant.now();
        mvc.perform(twoFactorPost(employee, "/totp/confirm",
                        "{\"code\":\"" + com.intermanage.backend.common.component.Totp.codeAt(secret, now) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.method").value("TOTP"));
        String appStep = JsonPath.read(mvc.perform(loginRequest(username, "haslo-pracownika"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.method").value("TOTP"))
                .andReturn().getResponse().getContentAsString(), "$.challenge");
        mvc.perform(secondStep("/api/auth/login/two-factor", appStep,
                        com.intermanage.backend.common.component.Totp.codeAt(secret, now.plusSeconds(30))))
                .andExpect(status().isOk());

        // Zgubiony telefon: administrator wyłącza weryfikację, hasło znowu wystarcza.
        String userId = userId(owner, username);
        mvc.perform(get("/api/settings/users").cookie(admin(owner)))
                .andExpect(jsonPath("$[?(@.username == '" + username + "')].twoFactorMethod").value("TOTP"));
        mvc.perform(post("/api/settings/users/" + userId + "/two-factor/disable").cookie(admin(owner)).with(csrf()))
                .andExpect(status().isNoContent());
        login(username, "haslo-pracownika");
    }

    @Test
    void downloadNotificationsAreOffUntilTheAccountTurnsThemOn() throws Exception {
        Cookie owner = login(OWNER, OWNER_PASSWORD);
        Cookie employee = login(createUser(owner, createRole(owner, "{}")), "haslo-pracownika");
        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(jsonPath("$.downloadNotifications").value(false));
        mvc.perform(put("/api/auth/download-notifications").cookie(employee).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.downloadNotifications").value(true));
    }

    private MockHttpServletRequestBuilder resetRequest(String login) {
        return post("/api/auth/password/reset-request").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"login\":\"" + login + "\"}");
    }

    private MockHttpServletRequestBuilder resetConfirm(String token, String password) {
        return post("/api/auth/password/reset").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}");
    }

    private MockHttpServletRequestBuilder twoFactorPost(Cookie cookie, String path, String json) {
        return post("/api/auth/two-factor" + path).cookie(cookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json);
    }

    private MockHttpServletRequestBuilder secondStep(String path, String challenge, String code) {
        return post(path).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"challenge\":\"" + challenge + "\",\"code\":\"" + code + "\"}");
    }

    private static String otherCode(String code) {
        return code.equals("123456") ? "654321" : "123456";
    }

    private String defaultStore(Cookie owner) throws Exception {
        if (defaultStoreId == null) {
            defaultStoreId = createStore(owner);
        }
        return defaultStoreId;
    }

    private String createStore(Cookie owner) throws Exception {
        String number = String.valueOf(java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        MvcResult result = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn();
        return ((String) JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private String storeNumber(Cookie owner, String storeId) throws Exception {
        String json = mvc.perform(get("/api/settings/stores").cookie(owner)).andReturn().getResponse().getContentAsString();
        return JsonPath.<java.util.List<String>>read(json, "$[?(@.id == '" + storeId + "')].number").get(0);
    }

    private Cookie login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(loginRequest(username, password))
                .andExpect(status().isOk())
                .andReturn();
        return tokenCookie(result);
    }

    private MockHttpServletRequestBuilder loginRequest(String username, String password) {
        return post("/api/auth/login").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
    }

    private static Cookie tokenCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(JwtService.COOKIE_NAME);
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        return cookie;
    }

    /** Ranga we wspólnym sklepie testowym; zwraca jej id. */
    private String createRole(Cookie owner, String permissionsJson) throws Exception {
        return createRank(owner, defaultStore(owner), permissionsJson);
    }

    private String createRank(Cookie owner, String storeId, String permissionsJson) throws Exception {
        String name = "Ranga " + UUID.randomUUID();
        MvcResult result = mvc.perform(post("/api/stores/" + storeId + "/roles").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"permissions\":" + permissionsJson + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.<java.util.List<String>>read(result.getResponse().getContentAsString(),
                "$.roles[?(@.name == '" + name + "')].id").get(0);
    }

    /** Zaprasza pracownika (konto bez hasła, link aktywacyjny na {@link #emailOf}). */
    private String inviteUser(Cookie owner, String roleId) throws Exception {
        return inviteUser(owner, roleId, "[\"" + defaultStore(owner) + "\"]");
    }

    /** Pracownik bez sklepu nie może się zalogować, więc zwykle zapraszamy go do wspólnego sklepu testowego. */
    private String inviteUser(Cookie owner, String roleId, String storeIdsJson) throws Exception {
        String username = "user" + UUID.randomUUID().toString().substring(0, 8);
        mvc.perform(post("/api/settings/users").cookie(admin(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"displayName\":\"Jan\","
                                + "\"email\":\"" + emailOf(username) + "\",\"owner\":false"
                                + ",\"storeIds\":" + storeIdsJson + ",\"storeRoles\":"
                                + (storeIdsJson.contains(defaultStore(owner))
                                        ? "{\"" + defaultStore(owner) + "\":\"" + roleId + "\"}" : "{}") + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pendingActivation").value(true));
        return username;
    }

    /** Zaprasza pracownika, aktywuje konto linkiem i ustawia hasło {@code haslo-pracownika}. */
    private String createUser(Cookie owner, String roleId) throws Exception {
        String username = inviteUser(owner, roleId);
        MvcResult activated = mvc.perform(activateRequest(mailer.lastTokenFor(emailOf(username))))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(setUpPasswordRequest("haslo-pracownika").cookie(tokenCookie(activated)))
                .andExpect(status().isOk());
        return username;
    }

    private static String emailOf(String username) {
        return username + "@sklep.test";
    }

    private MockHttpServletRequestBuilder activateRequest(String token) {
        return post("/api/auth/activate").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}");
    }

    private MockHttpServletRequestBuilder setUpPasswordRequest(String password) {
        return post("/api/auth/password/setup").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"" + password + "\"}");
    }

    private String userId(Cookie owner, String username) throws Exception {
        String json = mvc.perform(get("/api/settings/users").cookie(admin(owner))).andReturn().getResponse().getContentAsString();
        return ((String) JsonPath.<java.util.List<Object>>read(json, "$[?(@.username == '" + username + "')].id").get(0));
    }

}
