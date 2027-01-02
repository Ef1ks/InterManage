package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class PageLayoutIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private static final String FIRST = """
            {"groups":[{"key":"purchases"},{"key":"own-1","label":"Moje","icon":"star","custom":true,
              "sections":[{"title":"Ważne","items":["REPORT_TOP_SALES","documents-list"]}]}],
             "items":{"REPORT_TOP_SALES":{"label":"Hity","description":"Najlepsze artykuły"}}}""";
    private static final String SECOND = "{\"groups\":[{\"key\":\"sales\",\"hidden\":true}],\"items\":{}}";

    @Test
    void savesInOneStoreAndUndoes() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String otherId = createStore(owner);

        String first = id(save(owner, storeId, FIRST).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].allStores").value(false))
                .andExpect(jsonPath("$[0].savedBy").isNotEmpty())
                .andExpect(jsonPath("$[0].stores.length()").value(1))
                .andExpect(jsonPath("$[0].activeStores[0]").value(storeId))
                .andExpect(jsonPath("$[0].content.groups[1].sections[0].items[1]").value("documents-list")));
        assertThat(layoutOf(owner, storeId)).isEqualTo(first);
        assertThat(layoutOf(owner, otherId)).isNotEqualTo(first);
        mvc.perform(get("/api/auth/me").cookie(owner))
                .andExpect(jsonPath("$.pageLayouts.layouts['" + first + "'].items.REPORT_TOP_SALES.label").value("Hity"))
                // Pól bez zmian nie ma wcale: układ bierze je z domyślnych.
                .andExpect(jsonPath("$.pageLayouts.layouts['" + first + "'].groups[0].label").doesNotExist());

        String second = id(save(owner, storeId, SECOND));
        // Starszej wersji, która już nie obowiązuje, nie da się cofnąć.
        undo(owner, first).andExpect(status().isConflict());
        undo(owner, second).andExpect(status().isOk()).andExpect(jsonPath("$[0].undone").value(true));
        assertThat(layoutOf(owner, storeId)).isEqualTo(first);
    }

    @Test
    void overwritesAllStoresNewOnesIncludedAndKeepsLaterChanges() throws Exception {
        Cookie owner = login();
        String changed = createStore(owner);
        String later = createStore(owner);
        String own = id(save(owner, changed, FIRST));

        String shared = id(save(owner, null, SECOND).andExpect(jsonPath("$[0].allStores").value(true)));
        assertThat(layoutOf(owner, changed)).isEqualTo(shared);
        assertThat(layoutOf(owner, createStore(owner))).isEqualTo(shared);

        String afterwards = id(save(owner, later, FIRST));
        undo(owner, shared).andExpect(status().isOk());
        assertThat(layoutOf(owner, changed)).isEqualTo(own);
        assertThat(layoutOf(owner, later)).isEqualTo(afterwards);
    }

    @Test
    void onlyOwnerAndOnlyValidContent() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        save(owner, storeId, "{\"groups\":[{\"key\":\"Nie Klucz\"}],\"items\":{}}").andExpect(status().isBadRequest());
        save(owner, storeId, "{\"groups\":[],\"items\":{\"A\":{\"label\":\"" + "x".repeat(61) + "\"}}}")
                .andExpect(status().isBadRequest());
        save(owner, UUID.randomUUID().toString(), SECOND).andExpect(status().isNotFound());
        mvc.perform(get("/api/settings/page-layouts").with(user("aderon").authorities(
                new SimpleGrantedAuthority("HIERARCHY:EDIT")))).andExpect(status().isForbidden());
    }

    /** Kolejność menu ustawiona przed V350 zostaje w sklepie jako jego pierwsza wersja. */
    @Test
    void migrationKeepsSidebarOrder() {
        String schema = "layout_" + UUID.randomUUID().toString().replace("-", "");
        flyway(schema, "349").migrate();
        UUID store = UUID.randomUUID();
        UUID untouched = UUID.randomUUID();
        for (UUID id : new UUID[] {store, untouched}) {
            jdbc.update("insert into " + schema + ".stores (id, number, name, active) "
                    + "values (?, ?, 'Sklep', true)", id, id.toString().substring(0, 8));
        }
        jdbc.update("insert into " + schema + ".store_sidebar_settings (store_id, group_order) "
                + "values (?, array['sales', 'documents'])", store);
        jdbc.update("insert into " + schema + ".store_sidebar_settings (store_id) values (?)", untouched);
        flyway(schema, "350").migrate();

        String content = jdbc.queryForObject("select l.content from " + schema + ".store_page_layouts s join " + schema
                + ".page_layouts l on l.id = s.layout_id where s.store_id = ?", String.class, store);
        assertThat(JsonPath.<List<String>>read(content, "$.groups[*].key")).containsExactly("sales", "documents");
        assertThat(JsonPath.<Map<String, Object>>read(content, "$.items")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from " + schema + ".store_page_layouts", Integer.class))
                .isEqualTo(1);
        jdbc.execute("drop schema " + schema + " cascade");
    }

    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).target(target).load();
    }

    private String id(ResultActions saved) throws Exception {
        return JsonPath.read(saved.andReturn().getResponse().getContentAsString(), "$[0].id");
    }

    private String layoutOf(Cookie owner, String storeId) throws Exception {
        String me = mvc.perform(get("/api/auth/me").cookie(owner)).andReturn().getResponse().getContentAsString();
        return JsonPath.<Map<String, String>>read(me, "$.pageLayouts.stores").get(storeId);
    }

    private ResultActions undo(Cookie cookie, String id) throws Exception {
        return mvc.perform(post("/api/settings/page-layouts/" + id + "/undo").cookie(cookie).with(csrf()));
    }

    private ResultActions save(Cookie cookie, String storeId, String content) throws Exception {
        String store = storeId == null ? "null" : "\"" + storeId + "\"";
        return mvc.perform(post("/api/settings/page-layouts").cookie(cookie).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"storeId\":" + store + ",\"content\":" + content + "}"));
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String createStore(Cookie cookie) throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String body = mvc.perform(post("/api/settings/stores").cookie(cookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep menu\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }
}
