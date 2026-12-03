package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Historia zamówień z eMEA: zamówienia odczytane z mea.db przez przeglądarkę stają się zapisanymi zamówieniami MEA
 * (plik V…, chwila wysyłki z eMEA), drugie wczytanie ich nie dubluje, a karta artykułu pokazuje kartony na poprzednie
 * gazetki.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class MeaEmeaImportIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void importsEmeaOrdersOnceAndShowsThemAsArticleHistory() throws Exception {
        Cookie owner = login();
        String storeNumber = String.valueOf(ThreadLocalRandom.current().nextInt(12_000, 19_999));
        String storeId = createStore(owner, storeNumber);
        String itm8 = String.valueOf(ThreadLocalRandom.current().nextInt(63_000_000, 63_999_999));
        String other = String.valueOf(Integer.parseInt(itm8) + 1);
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(50_000, 59_999));
        String document = jdbc.queryForObject("""
                insert into mea_documents (number, title, promo_from, promo_to, reservation_to, dispatch_1,
                    dispatch_2, file_path, line_count, fetched_at, attempts)
                values (?, 'MEA Z EMEA', current_date - 40, current_date - 30, current_date - 50, current_date - 42,
                    current_date - 41, 'x.xls', 2, now(), 1) returning id""", String.class, number);
        jdbc.update("""
                insert into mea_document_lines (document_id, lp, mea_itm8, name) values
                    (?::uuid, 1, ?, 'SER'), (?::uuid, 2, ?, 'CIASTO')""", document, itm8, document, other);
        String base = "/api/stores/" + storeId + "/mea/emea-imports";

        String started = mvc.perform(post(base).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"mea.db\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String importId = JsonPath.read(started, "$.id");
        // eMEA zapisuje -1 przy rozrzucie bez daty; drugie zamówienie ma kod spoza ITM8 6… i nie wchodzi.
        String orders = """
                {"orders":[
                  {"number":"%s","sentAt":"2026-10-01T12:15:03.5870674","lines":[
                    {"itm8":"%s","colis":[3,2,-1,-1]},{"itm8":"%s","colis":[0,0,-1,-1]}]},
                  {"number":"%s","sentAt":"2026-10-02T08:00:00","lines":[{"itm8":"12345678","colis":[1,-1,-1,-1]}]}
                ]}""".formatted(number, itm8, other, String.valueOf(Integer.parseInt(number) + 1));
        mvc.perform(post(base + "/" + importId + "/orders").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(orders))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders").value(1))
                .andExpect(jsonPath("$.invalid").value(1))
                .andExpect(jsonPath("$.colis").value(5));
        assertThat(jdbc.queryForObject("select content from mea_orders where store_id = ?::uuid and number = ?",
                String.class, storeId, number))
                .isEqualTo(number + itm8 + "00030002" + "0".repeat(24) + number + other + "0".repeat(32));

        // Drugie wczytanie tego samego pliku niczego nie dubluje (ta sama chwila wysyłki co do mikrosekundy).
        String again = JsonPath.read(mvc.perform(post(base).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fileName\":\"mea.db\"}"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(base + "/" + again + "/orders").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(orders))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders").value(0))
                .andExpect(jsonPath("$.skipped").value(1));
        mvc.perform(get(base).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mvc.perform(get("/api/stores/" + storeId + "/mea/documents/" + number).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders.length()").value(1))
                .andExpect(jsonPath("$.orders[0].createdBy").value("eMEA"))
                .andExpect(jsonPath("$.orders[0].positions").value(1))
                .andExpect(jsonPath("$.orders[0].colis").value(5));

        mvc.perform(get("/api/stores/" + storeId + "/reports/articles/" + itm8 + "/mea/history").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].number").value(number))
                .andExpect(jsonPath("$[0].status").value("ORDERED"))
                .andExpect(jsonPath("$[0].orderedBy").value("eMEA"))
                .andExpect(jsonPath("$[0].dispatches[0].colis").value(3))
                .andExpect(jsonPath("$[0].dispatches[1].colis").value(2));
        // Trwające i nadchodzące gazetki to dalej osobna lista.
        mvc.perform(get("/api/stores/" + storeId + "/reports/articles/" + itm8 + "/mea").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    private String createStore(Cookie owner, String number) throws Exception {
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep eMEA " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
