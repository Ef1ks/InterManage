package com.intermanage.backend;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Drzewo zespołu, przesyłanie schematu i Aktualnie w pracy. */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class StaffTreeIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    private Cookie owner;
    private String store;
    private String management;
    private String tills;
    private String cashier;
    private String anna;
    private String jan;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        store = createStore();
        management = department(store, "Dyrekcja");
        tills = department(store, "Kasy");
        cashier = position(store, tills, "Kasjer", "DEPARTMENT_LEADER");
        anna = employee(store, cashier, "Anna Lider", "501 502 503");
        jan = employee(store, cashier, "Jan Kasjer", null);
    }

    @Test
    void layoutLeadersAndConflictsAreKept() throws Exception {
        String saved = save(owner, store, null, nodes(anna, jan)).andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes[?(@.id == '" + tills + "')].parentId", contains(management)))
                .andExpect(jsonPath("$.nodes[?(@.id == '" + tills + "')].leaderId", contains(anna)))
                .andReturn().getResponse().getContentAsString();
        String version = JsonPath.read(saved, "$.versionId");
        // Zapis na starym układzie, zła osoba i dział pod samym sobą.
        save(owner, store, null, nodes(jan, null)).andExpect(status().isConflict());
        save(owner, store, version, nodes(UUID.randomUUID().toString(), null)).andExpect(status().isBadRequest());
        save(owner, store, version, nodes(anna, anna)).andExpect(status().isBadRequest());
        save(owner, store, version, "[" + node("DEPARTMENT", tills, tills, null, null) + "]")
                .andExpect(status().isBadRequest());
        // Stanowisko nie wychodzi ze swojego działu.
        save(owner, store, version, "[" + node("POSITION", cashier, management, null, null) + "]")
                .andExpect(status().isBadRequest());

        // Koniec pracy lidera zdejmuje go z drzewa.
        send(owner, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                staff(store) + "/employees/" + anna), null).andExpect(status().isNoContent());
        send(owner, get(staff(store) + "/tree"), null)
                .andExpect(jsonPath("$.nodes[?(@.id == '" + tills + "')].leaderId", contains((Object) null)))
                .andExpect(jsonPath("$.nodes[?(@.id == '" + tills + "')].deputyId", contains(jan)));
    }

    @Test
    void teamNowIsForDeputyManagerAndAbove() throws Exception {
        save(owner, store, null, nodes(anna, jan)).andExpect(status().isOk());
        Cookie deputy = account(store, "DEPUTY_MANAGER");
        send(deputy, get(staff(store) + "/team-now"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.departments[*].name", contains("Dyrekcja", "Kasy")))
                .andExpect(jsonPath("$.departments[1].depth").value(1))
                .andExpect(jsonPath("$.departments[1].onDashboard").value(true))
                .andExpect(jsonPath("$.departments[1].leader.phone").value("501 502 503"))
                .andExpect(jsonPath("$.departments[1].leader.state").value("ABSENT"))
                .andExpect(jsonPath("$.departments[1].people", hasSize(2)));
        mvc.perform(get("/api/auth/me").cookie(deputy)).andExpect(jsonPath("$.teamStores", contains(store)));
        for (String key : List.of("DEPARTMENT_LEADER", "EMPLOYEE", "HR")) {
            Cookie other = account(store, key);
            send(other, get(staff(store) + "/team-now"), null).andExpect(status().isForbidden());
            mvc.perform(get("/api/auth/me").cookie(other)).andExpect(jsonPath("$.teamStores", hasSize(0)));
        }
        // Kierownik innego sklepu też nie.
        send(account(createStore(), "MANAGER"), get(staff(store) + "/team-now"), null)
                .andExpect(status().isForbidden());
    }

    @Test
    void phoneIsCheckedChangedAndRemoved() throws Exception {
        String body = "{\"displayName\":\"Anna Lider\",\"positionId\":\"" + cashier + "\",\"shifts\":[],\"phone\":%s}";
        send(owner, put(staff(store) + "/employees/" + anna), body.formatted("\"abc\""))
                .andExpect(status().isBadRequest());
        send(owner, put(staff(store) + "/employees/" + anna), body.formatted("null"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phone").value("501 502 503"));
        send(owner, put(staff(store) + "/employees/" + anna), body.formatted("\"\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phone").isEmpty());
    }

    @Test
    void managerOfPartnerStoreAcceptsSchemaAndCanUndoIt() throws Exception {
        save(owner, store, null, nodes(anna, jan)).andExpect(status().isOk());
        String partner = createStore();
        send(owner, post(staff(store) + "/tree-offers"), "{\"storeIds\":[\"" + partner + "\"]}")
                .andExpect(status().isBadRequest());
        String invitation = id(send(owner, post("/api/stores/" + store + "/partners"),
                "{\"storeId\":\"" + partner + "\"}"), "$.partners[0].id");
        send(owner, post("/api/stores/" + partner + "/partners/" + invitation + "/accept"), null)
                .andExpect(status().isOk());

        // Odbiorca ma już Kasy (inną wielkością liter) ze swoim liderem i dział, którego schemat nie zna.
        String ownTills = department(partner, "KASY");
        String warehouse = department(partner, "Magazyn");
        String keeper = position(partner, warehouse, "Magazynier", "EMPLOYEE");
        String ewa = employee(partner, keeper, "Ewa Magazyn", null);
        save(owner, partner, null, "[" + node("DEPARTMENT", ownTills, null, ewa, null) + "]")
                .andExpect(status().isOk());

        send(account(store, "MANAGER"), post(staff(store) + "/tree-offers"),
                "{\"storeIds\":[\"" + partner + "\"]}").andExpect(status().isForbidden());
        send(owner, post(staff(store) + "/tree-offers"), "{\"storeIds\":[\"" + partner + "\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.outgoing", hasSize(1)));

        Cookie manager = account(partner, "MANAGER");
        String offer = id(send(manager, get(staff(partner) + "/tree"), null)
                .andExpect(jsonPath("$.canAccept").value(true))
                .andExpect(jsonPath("$.incoming[0].departments", contains("Dyrekcja", "Kasy"))), "$.incoming[0].id");
        send(account(partner, "DEPARTMENT_LEADER"), post(staff(partner) + "/tree-offers/" + offer + "/accept"), null)
                .andExpect(status().isForbidden());
        send(manager, post(staff(partner) + "/tree-offers/" + offer + "/accept"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incoming", hasSize(0)))
                .andExpect(jsonPath("$.nodes[*].name", contains("Dyrekcja", "KASY", "Kasjer", "Magazyn", "Magazynier")))
                .andExpect(jsonPath("$.nodes[?(@.name == 'KASY')].leaderId", contains(ewa)))
                .andExpect(jsonPath("$.nodes[*].leaderId", not(hasItem(anna))));

        send(manager, post(staff(partner) + "/tree-offers/" + offer + "/undo"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes[*].name", contains("KASY", "Magazyn", "Magazynier")))
                .andExpect(jsonPath("$.nodes[0].parentId").isEmpty());
        send(manager, post(staff(partner) + "/tree-offers/" + offer + "/undo"), null)
                .andExpect(status().isNotFound());

        // Sama gałąź: bez Dyrekcji.
        send(owner, post(staff(store) + "/tree-offers"),
                "{\"storeIds\":[\"" + partner + "\"],\"departmentId\":\"" + tills + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outgoing[0].departments", contains("Kasy")))
                .andExpect(jsonPath("$.outgoing[0].positions").value(1));
    }

    private String nodes(String leader, String deputy) {
        return "[" + node("DEPARTMENT", management, null, null, null) + ","
                + node("DEPARTMENT", tills, management, leader, deputy) + ","
                + node("POSITION", cashier, tills, null, null) + "]";
    }

    private static String node(String kind, String id, String parent, String leader, String deputy) {
        return "{\"kind\":\"" + kind + "\",\"id\":\"" + id + "\",\"parentId\":" + text(parent) + ",\"leaderId\":"
                + text(leader) + ",\"deputyId\":" + text(deputy) + ",\"pinned\":false}";
    }

    private static String text(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private ResultActions save(Cookie session, String storeId, String version, String nodes) throws Exception {
        return send(session, put(staff(storeId) + "/tree"),
                "{\"versionId\":" + text(version) + ",\"nodes\":" + nodes + "}");
    }

    private static String staff(String storeId) {
        return "/api/stores/" + storeId + "/staff";
    }

    private String department(String storeId, String name) throws Exception {
        List<String> ids = JsonPath.read(send(owner, post(staff(storeId) + "/departments"),
                "{\"name\":\"" + name + "\"}").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$[?(@.name == '" + name + "')].id");
        return ids.getFirst();
    }

    private String position(String storeId, String departmentId, String name, String rankKey) throws Exception {
        List<String> ids = JsonPath.read(send(owner, post(staff(storeId) + "/positions"), "{\"departmentId\":\""
                + departmentId + "\",\"name\":\"" + name + "\",\"roleId\":\""
                + TestRanks.defaultRank(jdbc, storeId, rankKey) + "\",\"shifts\":[]}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$[*].positions[?(@.name == '" + name + "')].id");
        return ids.getFirst();
    }

    private String employee(String storeId, String positionId, String name, String phone) throws Exception {
        return id(send(owner, post(staff(storeId) + "/employees/without-account"), "{\"displayName\":\"" + name
                + "\",\"positionId\":\"" + positionId + "\",\"shifts\":[],\"phone\":" + text(phone) + "}")
                .andExpect(status().isCreated()), "$.id");
    }

    private Cookie account(String storeId, String rankKey) throws Exception {
        String username = "tree" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, (select id from roles where system_key = 'ACCOUNT')) returning id::text""",
                String.class, username, passwordEncoder.encode("haslo-pracownika"));
        TestRanks.join(jdbc, userId, storeId);
        TestRanks.assign(jdbc, userId, storeId, TestRanks.defaultRank(jdbc, storeId, rankKey));
        return login(username, "haslo-pracownika");
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        return id(send(owner, post("/api/settings/stores"),
                "{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}")
                .andExpect(status().isCreated()), "$.id");
    }

    private static String id(ResultActions result, String path) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
    }

    private ResultActions send(Cookie session, MockHttpServletRequestBuilder request, String json) throws Exception {
        request = request.cookie(session).with(csrf());
        if (json != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(request);
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
