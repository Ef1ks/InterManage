package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.agent.component.AgentHours;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Wieczór w kolejce makr ({@link AgentHours}): korekta czeka do rana i nie wstrzymuje raportu sprzedaży. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AgentHoursIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    AgentHours hours;

    @Autowired
    AgentMacroService macros;

    private Cookie owner;
    private String store;
    private String key;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        store = JsonPath.read(send(post("/api/settings/stores"), "{\"number\":\""
                + ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L)
                + "\",\"name\":\"Sklep nocny\",\"active\":true}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        send(put("/api/stores/" + store + "/agents/settings"), "{\"enabled\":true}").andExpect(status().isOk());
        List<String> keys = JsonPath.read(send(post("/api/stores/" + store + "/agents"), "{\"name\":\"Biuro\"}")
                .andReturn().getResponse().getContentAsString(), "$.agents[?(@.key)].key");
        key = keys.getFirst();
        poll();
    }

    @AfterEach
    void restoreHours() {
        ReflectionTestUtils.setField(hours, "enabled", false);
    }

    @Test
    void correctionWaitsForMorningAndSalesReportStillRuns() throws Exception {
        // „Po 20:00”: makra zamknięte, raporty sprzedaży jeszcze idą.
        until(LocalTime.MIN, LocalTime.MAX);
        String correction = JsonPath.read(send(post("/api/stores/" + store + "/agent-macros/correction"),
                "{\"protocolType\":\"8\",\"print\":false,\"confirmed\":true,\"items\":[{\"bonNumber\":\"1144000\","
                        + "\"code\":\"99018313\",\"quantity\":3,\"price\":13.21,\"waitForPrice\":true}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.waitReason").value(containsString("to ruszy rano")))
                .andReturn().getResponse().getContentAsString(), "$.id");
        poll().andExpect(jsonPath("$.offer").doesNotExist());

        // Raport automatu rusza, choć w kolejce stoi korekta.
        assertThat(macros.salesToday(UUID.fromString(store), "SLEEP|1", null).status()).isEqualTo("OFFERED");
        String report = JsonPath.read(poll().andExpect(jsonPath("$.offer.id").exists())
                .andReturn().getResponse().getContentAsString(), "$.offer.id");
        agent("/macro-jobs/" + report + "/start", "").andExpect(status().isOk());
        agent("/macro-jobs/" + report + "/finish", "{\"ok\":true,\"message\":\"\",\"codes\":[]}")
                .andExpect(status().is2xxSuccessful());
        poll().andExpect(jsonPath("$.offer").doesNotExist());

        // Rano korekta idzie sama, przy pierwszym zgłoszeniu komputera.
        until(LocalTime.MAX, LocalTime.MAX);
        poll().andExpect(jsonPath("$.offer.id").value(correction));
    }

    @Test
    void afterLastReportFoldersStayWithBrowser() throws Exception {
        String url = "/api/stores/" + store + "/agents/status";
        agent("/hello", "{\"version\":\"1.23.0\"}").andExpect(status().isOk());
        mvc.perform(get(url).cookie(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        until(LocalTime.MIN, LocalTime.MIN);
        mvc.perform(get(url).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.online").value(true)).andExpect(jsonPath("$.active").value(false));
        agent("/report-macro", "{\"kinds\":[\"SALES\"],\"automatic\":false}").andExpect(status().isConflict());
    }

    private void until(LocalTime macrosUntil, LocalTime salesUntil) {
        ReflectionTestUtils.setField(hours, "opens", LocalTime.MIN);
        ReflectionTestUtils.setField(hours, "macrosUntil", macrosUntil);
        ReflectionTestUtils.setField(hours, "salesUntil", salesUntil);
        ReflectionTestUtils.setField(hours, "enabled", true);
    }

    private ResultActions poll() throws Exception {
        return agent("/macro-jobs/poll", "{\"idleSeconds\":900,\"locked\":false,\"playerRunning\":true,"
                + "\"busy\":false,\"playerVersion\":\"1.57\"}").andExpect(status().isOk());
    }

    private ResultActions agent(String path, String body) throws Exception {
        var request = post("/api/store-agent" + path).header("Authorization", "Bearer " + key);
        return mvc.perform(body.isEmpty() ? request : request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
