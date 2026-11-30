package com.intermanage.backend;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Karta HACCP rzeźni: numery partii z przyjęć (data/numer dostawcy, kolejna dostawa dnia z /2), nowsza partia
 * zastępuje starszą do dnia produkcji, przeliczenie mięsa i przypraw z receptury na wyprodukowaną ilość, partia
 * wyrobu i termin, wydruki i osobne uprawnienie od garmażu.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ButcherIntegrationTests {

    private static final DateTimeFormatter BATCH = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        storeId = createStore();
    }

    @Test
    void cardTakesRawBatchesFromNewestDeliveryAndScalesRecipe() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        String meat = product(productImport, "0000000003001", "MIESO WIEPRZOWE KL II", "24 02 01");
        String salt = product(productImport, "0000000003002", "PEKLOSOL", "24 01 01");
        String papaj = supplier("101", "PAPAJ");
        String gobarto = supplier("102", "GOBARTO");

        String recipe = send(post("/api/stores/" + storeId + "/deli-recipes"), """
                {"name":"KIEŁBASA BYDGOSKA SUROWA","batchYield":100,"chamberTemperature":35,"coreTemperature":0,
                 "trialDays":3,"items":[
                  {"name":"MIĘSO WIEPRZOWE","quantity":100,"unit":"kg"},
                  {"name":"PEKLOSOL","quantity":2,"unit":"kg"},
                  {"name":"PIEPRZ","quantity":500,"unit":"g"}]}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.onForm").value(true))
                .andReturn().getResponse().getContentAsString();
        String recipeId = JsonPath.read(recipe, "$.id");
        int cardCode = JsonPath.read(recipe, "$.cardCode");
        send(put("/api/stores/" + storeId + "/deli-recipes/links"), "{\"name\":\"MIĘSO WIEPRZOWE\",\"itm8\":\"3001\"}")
                .andExpect(status().isOk());
        send(put("/api/stores/" + storeId + "/deli-recipes/links"), "{\"name\":\"PEKLOSOL\",\"itm8\":\"3002\"}")
                .andExpect(status().isOk());

        // Własny numer dostawcy w partii; dostawca bez numeru dostaje kolejny wolny.
        send(put(meatUrl("/supplier-numbers/" + papaj)), "{\"number\":5}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].number").value(5));
        send(put(meatUrl("/supplier-numbers/" + gobarto)), "{\"number\":5}").andExpect(status().isConflict());

        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate delivered = today.minusDays(7);
        LocalDate produced = today.minusDays(5);
        send(post(meatUrl("")), delivery(papaj, "WZ 1", delivered, meat, salt))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.batchNumber").value(BATCH.format(delivered) + "/5"));
        // Druga dostawa od tego dostawcy tego samego dnia: numer dostawy w partii, nowsza partia mięsa.
        send(post(meatUrl("")), delivery(papaj, "WZ 2", delivered, meat, null))
                .andExpect(jsonPath("$.batchNumber").value(BATCH.format(delivered) + "/5/2"));
        // Dostawa po dniu produkcji nie trafia na kartę, ale jest bieżącą partią dziś.
        send(post(meatUrl("")), delivery(gobarto, "WZ 3", today.minusDays(2), meat, null))
                .andExpect(jsonPath("$.batchNumber").value(BATCH.format(today.minusDays(2)) + "/6"));

        // Z tabeli wprowadzania danych: artykuł dopasowany tam (ITM8) przechodzi od razu, a pozycja znana od tego
        // dostawcy bierze zapamiętane przypisanie.
        send(post(meatUrl("/entry-draft")), """
                {"supplierId":"%s","documentNumber":"FV 7/2026","documentDate":"%s","lines":[
                  {"name":"PEKLOSOL 25KG","code":"5900000000001","unitPrice":3.1,"itm8":"0000000003002"},
                  {"name":"Mięso wieprzowe II","unitPrice":12.9,"itm8":null}]}""".formatted(papaj, today))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supplier.id").value(papaj))
                .andExpect(jsonPath("$.documentNumber").value("FV 7/2026"))
                .andExpect(jsonPath("$.lines[0].article.id").value(salt))
                .andExpect(jsonPath("$.lines[0].match").value("MODEL"))
                .andExpect(jsonPath("$.lines[1].article.id").value(meat))
                .andExpect(jsonPath("$.lines[1].match").value("LINK"))
                .andExpect(jsonPath("$.scanId").doesNotExist());

        mvc.perform(get(url("/batches")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("PIEPRZ"))
                .andExpect(jsonPath("$[0].batchNumber").doesNotExist())
                .andExpect(jsonPath("$[?(@.name == 'MIĘSO WIEPRZOWE')].batchNumber")
                        .value(BATCH.format(today.minusDays(2)) + "/6"))
                .andExpect(jsonPath("$[?(@.name == 'MIĘSO WIEPRZOWE')].meat").value(true));

        String card = send(post(url("/cards")), """
                {"productionDate":"%s","lines":[{"recipeId":"%s","quantity":10}]}""".formatted(produced, recipeId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.missingBatches").value(1))
                .andExpect(jsonPath("$.lines[0].productionBatch").value(BATCH.format(produced) + "/" + cardCode))
                .andExpect(jsonPath("$.lines[0].expiryDate").value(produced.plusDays(3).toString()))
                .andExpect(jsonPath("$.lines[0].chamberTemperature").value(35.0))
                .andExpect(jsonPath("$.lines[0].meatQuantity").value(10.0))
                .andExpect(jsonPath("$.lines[0].items[0].quantity").value(10.0))
                .andExpect(jsonPath("$.lines[0].items[0].meat").value(true))
                .andExpect(jsonPath("$.lines[0].items[0].batchNumber").value(BATCH.format(delivered) + "/5/2"))
                .andExpect(jsonPath("$.lines[0].items[1].quantity").value(0.2))
                .andExpect(jsonPath("$.lines[0].items[1].batchNumber").value(BATCH.format(delivered) + "/5"))
                .andExpect(jsonPath("$.lines[0].items[2].quantity").value(50.0))
                .andExpect(jsonPath("$.lines[0].items[2].unit").value("g"))
                .andExpect(jsonPath("$.lines[0].items[2].batchNumber").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String cardId = JsonPath.read(card, "$.id");

        // Zmiana temperatury z receptury na odczyt z tej partii.
        send(put(url("/cards/" + cardId)), """
                {"productionDate":"%s","lines":[{"recipeId":"%s","quantity":12.5,"coreTemperature":71.2}]}"""
                .formatted(produced, recipeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].coreTemperature").value(71.2))
                .andExpect(jsonPath("$.lines[0].items[0].quantity").value(12.5));

        mvc.perform(get(url("/cards?from=" + produced + "&to=" + today)).cookie(owner))
                .andExpect(jsonPath("$[0].lineCount").value(1))
                .andExpect(jsonPath("$[0].productQuantity").value(12.5));
        mvc.perform(get(url("/cards/" + cardId + "/pdf")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));
        mvc.perform(get(url("/cards/" + cardId + "/transfers/pdf")).cookie(owner))
                .andExpect(status().isOk());
        mvc.perform(get(url("/form/pdf")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));

        // Rzeźnia jest oddzielona od garmażu: uprawnienie kart produkcji garmażu jej nie daje.
        Cookie deli = employee("{\"DELI_PRODUCTION\":\"EDIT\"}");
        mvc.perform(get(url("/cards?from=" + produced + "&to=" + today)).cookie(deli))
                .andExpect(status().isForbidden());
        Cookie butcher = employee("{\"BUTCHER_PRODUCTION\":\"VIEW\"}");
        mvc.perform(get(url("/cards/" + cardId)).cookie(butcher)).andExpect(status().isOk());
        mvc.perform(get(meatUrl("/supplier-numbers")).cookie(butcher)).andExpect(status().isOk());
        mvc.perform(post(url("/cards")).cookie(butcher).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"productionDate\":\"" + produced + "\",\"lines\":[{\"recipeId\":\"" + recipeId
                        + "\",\"quantity\":1}]}"))
                .andExpect(status().isForbidden());
    }

    private static String delivery(String supplierId, String number, LocalDate date, String meat, String salt) {
        String saltLine = salt == null ? "" : """
                ,{"documentName":"PEKLOSOL","unitPrice":3.20,"productId":"%s"}""".formatted(salt);
        return """
                {"scanId":null,"supplierId":"%s","documentNumber":"%s","deliveryDate":"%s","lines":[
                  {"documentName":"Mięso wieprzowe II","unitPrice":12.50,"productId":"%s"}%s]}"""
                .formatted(supplierId, number, date, meat, saltLine);
    }

    private String product(String productImport, String itm8, String name, String nomenclature) {
        return jdbc.queryForObject("""
                insert into products (store_id, itm8, ean, name, unit, nomenclature, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, ?, ?, 'kg', ?, true, ?::uuid, ?::uuid) returning id::text""", String.class,
                storeId, itm8, itm8, name, nomenclature, productImport, productImport);
    }

    private String supplier(String code, String name) {
        return jdbc.queryForObject("""
                insert into suppliers (store_id, code, keyword, name)
                values (?::uuid, ?, 'MIESO', ?) returning id::text""", String.class, storeId, code, name);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/butcher" + path;
    }

    private String meatUrl(String path) {
        return "/api/stores/" + storeId + "/meat-deliveries" + path;
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = send(post("/api/settings/stores"),
                "{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private Cookie employee(String permissions) throws Exception {
        String roleId = TestRanks.role(jdbc, permissions);
        String username = "rz" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
