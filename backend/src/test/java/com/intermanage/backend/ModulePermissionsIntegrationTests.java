package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.auth.entity.LegacyPermissions;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Uprawnienia po module w prawdziwych zapytaniach i nowy moduł, który czeka na decyzję właściciela. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ModulePermissionsIntegrationTests {

    private static final String MODULES = "/api/settings/permission-modules";

    /** Kategorie sprzed podziału na moduły. */
    private static final List<String> LEGACY = List.of(
            "SALES", "INVENTORY", "ORDERS", "STAFF",
            "IMPORTS", "DELI_ORDERS", "DOCUMENTS", "DELI_PRICES",
            "KSEF_INVOICES", "DATA_ENTRY", "SUPPLIERS", "MEAT_PURCHASES",
            "DELI_PRODUCTION", "STAFF_RECORDS", "STAFF_SCHEDULE", "STAFF_TIME",
            "DASHBOARD", "CASH_REPORT", "STORE_LOG", "STORE_RESULTS",
            "CHAT", "STORE_AGENT", "SHELF_MAP", "BUTCHER_PRODUCTION",
            "ACCOUNTS", "DELIVERY_INTAKE", "TRANSFERS", "SUPPLIER_OFFERS",
            "ASSISTANT");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    private Cookie owner;
    private String store;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        store = createStore();
    }

    @Test
    void rankSeesOnlyItsReportsAndTools() throws Exception {
        Cookie employee = employee("""
                {"REPORT_PERIOD_SALES": "VIEW", "REPORT_ZERO_STOCK": "EDIT", "BAKERY_CHECK": "VIEW"}""");

        // Moduł bez ustawień nie dostaje Zarządzania, a dostęp do raportów wynika z raportów.
        mvc.perform(get("/api/auth/me").cookie(employee)).andExpect(status().isOk())
                .andExpect(jsonPath("$.storePermissions['" + store + "'].REPORT_ZERO_STOCK").value("VIEW"))
                .andExpect(jsonPath("$.storePermissions['" + store + "'].SALES").value("VIEW"))
                .andExpect(jsonPath("$.storePermissions['" + store + "'].DATA_TOOLS").value("VIEW"))
                .andExpect(jsonPath("$.storePermissions['" + store + "'].DATA_ENTRY").doesNotExist());
        mvc.perform(get("/api/stores/" + store + "/reports/negative-stock").cookie(employee))
                .andExpect(status().isForbidden());
    }

    @Test
    void newModuleWaitsForOwnerAndOneDecisionClosesItEverywhere() throws Exception {
        jdbc.update("delete from permission_module_reviews where module = 'REPORT_GRATIS'");
        String fresh = createStore();
        assertThat(level(fresh, "DIRECTOR", "REPORT_GRATIS")).isNull();
        assertThat(level(fresh, "DIRECTOR", "REPORT_PROTOCOLS")).isEqualTo("EDIT");
        jdbc.update("delete from store_role_permissions where category = 'REPORT_GRATIS'");

        mvc.perform(get(MODULES).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.pending", hasSize(1)))
                .andExpect(jsonPath("$.pending[0].code").value("REPORT_GRATIS"))
                .andExpect(jsonPath("$.pending[0].manageable").value(false))
                .andExpect(jsonPath("$.ranks[*].key", hasItem("DIRECTOR")));
        mvc.perform(get("/api/permission-categories").cookie(owner))
                .andExpect(jsonPath("$[?(@.code == 'REPORT_GRATIS')].pending").value(true))
                .andExpect(jsonPath("$[?(@.code == 'SALES')]", hasSize(0)));
        mvc.perform(get(MODULES).cookie(employee("{\"HIERARCHY\": \"EDIT\"}"))).andExpect(status().isForbidden());

        review("REPORT_GRATIS", "{\"DIRECTOR\": \"EDIT\"}", 200);
        // W obu sklepach, najwyżej tyle, ile moduł ma.
        assertThat(level(store, "DIRECTOR", "REPORT_GRATIS")).isEqualTo("VIEW");
        assertThat(level(fresh, "DIRECTOR", "REPORT_GRATIS")).isEqualTo("VIEW");
        assertThat(level(fresh, "MANAGER", "REPORT_GRATIS")).isNull();
        mvc.perform(get(MODULES).cookie(owner)).andExpect(jsonPath("$.pending", hasSize(0)));
        review("REPORT_GRATIS", "{}", 409);
        review("SALES", "{}", 400);
    }

    @Test
    void moduleOnlyForAderonStaysOutOfNewStores() throws Exception {
        jdbc.update("delete from permission_module_reviews where module = 'REPORT_TILL_PRICES'");
        review("REPORT_TILL_PRICES", "{}", 200);
        String fresh = createStore();
        assertThat(level(fresh, "DIRECTOR", "REPORT_TILL_PRICES")).isNull();
        jdbc.update("update permission_module_reviews set admin_only = false where module = 'REPORT_TILL_PRICES'");
    }

    /** Każda dawna kategoria na obu poziomach daje po migracji dokładnie to, co liczy kod. */
    @Test
    @Transactional
    void migrationMovesEveryOldPermissionWithoutLosses() throws Exception {
        String sql = new ClassPathResource("db/migration/V349__module_permissions.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        jdbc.update("delete from store_role_permissions");
        Map<String, Map<PermissionCategory, PermissionLevel>> expected = new HashMap<>();
        for (String category : LEGACY) {
            for (PermissionLevel level : PermissionLevel.values()) {
                String rank = jdbc.queryForObject("""
                        insert into store_roles (id, store_id, role_key, name, position, created_at, updated_at)
                        values (gen_random_uuid(), ?::uuid, ?, ?,
                            (select max(position) + 1 from store_roles where store_id = ?::uuid), now(), now())
                        returning id::text""", String.class, store, category + level, category + level, store);
                jdbc.update("insert into store_role_permissions (store_role_id, category, level) values (?::uuid, ?, ?)",
                        rank, category, level.name());
                expected.put(rank, LegacyPermissions.expand(Map.of(PermissionCategory.valueOf(category), level)));
            }
        }

        jdbc.execute(sql.substring(0, sql.indexOf("create table")));

        Map<String, Map<PermissionCategory, PermissionLevel>> moved = new HashMap<>();
        jdbc.query("select store_role_id::text, category, level from store_role_permissions", row -> {
            moved.computeIfAbsent(row.getString(1), rank -> new EnumMap<>(PermissionCategory.class))
                    .put(PermissionCategory.valueOf(row.getString(2)), PermissionLevel.valueOf(row.getString(3)));
        });
        assertThat(moved).isEqualTo(expected);
    }

    private void review(String module, String levels, int expected) throws Exception {
        mvc.perform(post(MODULES + "/" + module + "/review").with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"levels\": " + levels + "}"))
                .andExpect(status().is(expected));
    }

    private String level(String storeId, String key, String module) {
        return jdbc.queryForList("""
                select p.level from store_role_permissions p join store_roles r on r.id = p.store_role_id
                where r.store_id = ?::uuid and r.role_key = ? and p.category = ?""", String.class, storeId, key, module)
                .stream().findFirst().orElse(null);
    }

    /** Konto z nową rangą o tych uprawnieniach. */
    private Cookie employee(String permissions) throws Exception {
        String name = "ranga-" + UUID.randomUUID().toString().substring(0, 8);
        String roles = mvc.perform(post("/api/stores/" + store + "/roles").with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"" + name + "\", \"description\": \"\", \"permissions\": " + permissions + "}"))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        String rank = JsonPath.<List<String>>read(roles, "$.roles[?(@.name == '" + name + "')].id").getFirst();
        String user = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, (select id from roles where system_key = 'ACCOUNT')) returning id::text""",
                String.class, name, passwordEncoder.encode("haslo-pracownika"));
        TestRanks.join(jdbc, user, store);
        TestRanks.assign(jdbc, user, store, rank);
        return login(name, "haslo-pracownika");
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        return JsonPath.read(mvc.perform(post("/api/settings/stores").with(csrf()).cookie(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
