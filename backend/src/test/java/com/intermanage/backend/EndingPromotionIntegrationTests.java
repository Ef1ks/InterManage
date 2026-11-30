package com.intermanage.backend;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Kończące się promocje: lista z listy promocji i kasy, przedłużone pominięte, oznaczenie „zdjęte” i cofnięcie. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class EndingPromotionIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private Cookie owner;
    private String store;
    private String promotionImport;
    private final LocalDate today = LocalDate.now(StoreTime.ZONE);

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        store = createStore();
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'baza.xlsx', 4, 4, 0, 0, 0) returning id""",
                String.class, store);
        for (String[] product : new String[][] {
                {"0000000000001", "5900000000001", "KAWA 250G"},
                {"0000000000002", "5900000000002", "HERBATA 100G"},
                {"0000000000003", "5900000000003", "CUKIER 1KG"},
                {"0000000000004", "5900000000004", "MAKARON 500G"}}) {
            jdbc.update("""
                    insert into products (store_id, itm8, ean, name, brand, unit, net_content, sale_price,
                        stock, active, first_seen_import_id, last_seen_import_id)
                    values (?::uuid, ?, ?, ?, 'MARKA', 'szt.', 1, 9.99, 5, true, ?::uuid, ?::uuid)""",
                    store, product[0], product[1], product[2], productImport, productImport);
        }
        promotionImport = jdbc.queryForObject("""
                insert into promotion_imports (store_id, file_name, report_generated_at, end_from, end_to, total_rows)
                values (?::uuid, 'Taryfy.pdf', now(), ?, ?, 1) returning id""", String.class, store, today,
                today.plusDays(30));
    }

    @Test
    void listsEndingPromotionsAndMarksThemRemoved() throws Exception {
        // Skończyła się wczoraj.
        listPromotion("0000000000001", today.minusDays(10), today.minusDays(1), "6.99");
        // Kończy się dziś, ale od jutra trwa dalej w tej samej cenie: oznaczenia zostają.
        listPromotion("0000000000002", today.minusDays(10), today, "5.99");
        listPromotion("0000000000002", today.plusDays(1), today.plusDays(8), "5.99");
        // Z kasy, kończy się jutro, a od pojutrza kolejna promocja w innej cenie.
        jdbc.update("""
                insert into till_promotions (store_id, itm8, promo_from, promo_to, promo_price, regular_price, file_time)
                values (?::uuid, '0000000000003', ?, ?, 3.99, 4.99, now())""",
                store, today.minusDays(5), today.plusDays(1));
        listPromotion("0000000000003", today.plusDays(2), today.plusDays(9), "3.49");
        // Skończyła się dawno: poza listą.
        listPromotion("0000000000004", today.minusDays(30), today.minusDays(20), "1.99");

        mvc.perform(get(path()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].itm8").value("0000000000001"))
                .andExpect(jsonPath("$.items[0].name").value("KAWA 250G"))
                .andExpect(jsonPath("$.items[0].promoPrice").value(6.99))
                .andExpect(jsonPath("$.items[0].regularPrice").value(9.99))
                .andExpect(jsonPath("$.items[0].next").value(nullValue()))
                .andExpect(jsonPath("$.items[0].removal").value(nullValue()))
                .andExpect(jsonPath("$.items[1].itm8").value("0000000000003"))
                .andExpect(jsonPath("$.items[1].source").value("TILL"))
                .andExpect(jsonPath("$.items[1].next.promoPrice").value(3.49));

        String body = "{\"itm8\":\"0000000000001\",\"endDate\":\"" + today.minusDays(1) + "\"}";
        String removal = mvc.perform(post(path() + "/removals").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(removal, "$.id");
        // Drugie dotknięcie zostawia pierwsze oznaczenie.
        mvc.perform(post(path() + "/removals").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));

        mvc.perform(get(path()).cookie(owner))
                .andExpect(jsonPath("$.items[0].removal.id").value(id))
                .andExpect(jsonPath("$.items[0].removal.removedBy").isNotEmpty());

        mvc.perform(delete(path() + "/removals/" + id).with(csrf()).cookie(owner))
                .andExpect(status().isNoContent());
        mvc.perform(get(path()).cookie(owner))
                .andExpect(jsonPath("$.items[0].removal").value(nullValue()));
        mvc.perform(delete(path() + "/removals/" + id).with(csrf()).cookie(owner))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsPromotionOutsideList() throws Exception {
        mvc.perform(post(path() + "/removals").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8\":\"0000000000001\",\"endDate\":\"" + today.minusDays(30) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    private void listPromotion(String itm8, LocalDate from, LocalDate to, String price) {
        jdbc.update("""
                insert into promotions (store_id, itm8, name, start_date, end_date, regular_sale_price, promo_price,
                    margin_percent, first_import_id, last_import_id)
                values (?::uuid, ?, 'PROMO', ?, ?, null, ?::numeric, 10, ?::uuid, ?::uuid)""",
                store, itm8, from, to, price, promotionImport, promotionImport);
    }

    private String path() {
        return "/api/stores/" + store + "/ending-promotions";
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String response = mvc.perform(post("/api/settings/stores").with(csrf()).cookie(owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }
}
