package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.push.component.ExpoPushClient;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Czat: czat sklepu dla każdego z dostępem, grupy zakłada i ich członków zmienia zarządzający (CHAT:EDIT), rozmowy
 * dwóch osób, pliki, odczyty, cofnięcie dla wszystkich (moderator widzi treść, inni nie) i panel osób.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ChatIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @MockitoSpyBean
    ExpoPushClient pushClient;

    private Cookie owner;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
    }

    @Test
    void repeatedSendWithSameClientIdKeepsOneMessage() throws Exception {
        String storeId = store();
        Account anna = account(storeId, "EMPLOYEE");
        account(storeId, "EMPLOYEE");
        String list = mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = ((List<String>) JsonPath.read(list, "$[?(@.kind == 'STORE')].id")).getFirst();
        String clientId = UUID.randomUUID().toString();
        String json = "{\"body\":\"Bez sieci\",\"clientId\":\"" + clientId + "\"}";

        // Telefon bez sieci ponawia wysyłkę; odpowiedź za pierwszym razem mogła nie dojść.
        String first = mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages")
                        .contentType(MediaType.APPLICATION_JSON).content(json).cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String again = mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages")
                        .contentType(MediaType.APPLICATION_JSON).content(json).cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(again, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat((String) JsonPath.read(first, "$.clientId")).isEqualTo(clientId);

        // Przeglądarka wysyła multipart z tym samym polem.
        mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages").param("body", "Bez sieci")
                        .param("clientId", clientId).cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated());

        String thread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<?>) JsonPath.read(thread, "$.messages")).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reactionsToggleAndShowWhoReacted() throws Exception {
        String storeId = store();
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        String list = mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = ((List<String>) JsonPath.read(list, "$[?(@.kind == 'STORE')].id")).getFirst();
        String sent = mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Dostawa przyszła\"}")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String messageId = JsonPath.read(sent, "$.id");
        String react = "/api/chat/messages/" + messageId + "/reactions";

        mvc.perform(post(react).contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"👍\"}")
                        .cookie(piotr.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reactions[0].emoji").value("👍"))
                .andExpect(jsonPath("$.reactions[0].count").value(1))
                .andExpect(jsonPath("$.reactions[0].mine").value(true));
        // Emotka z odcieniem skóry to jedna reakcja; tekst nie jest reakcją.
        mvc.perform(post(react).contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"👍🏽\"}")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reactions.length()").value(2));
        mvc.perform(post(react).contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"super\"}")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isBadRequest());

        // Ta sama emotka drugi raz zdejmuje reakcję; inni widzą, kto zareagował.
        mvc.perform(post(react).contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"👍\"}")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reactions[0].count").value(2))
                .andExpect(jsonPath("$.reactions[0].names.length()").value(2));
        mvc.perform(post(react).contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"👍\"}")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reactions[0].count").value(1))
                .andExpect(jsonPath("$.reactions[0].mine").value(false));
        String thread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(thread, "$.messages[0].reactions[0].mine")).isTrue();
    }

    @Test
    void storeChatGroupsDirectMessagesAndRetraction() throws Exception {
        String storeId = store();
        String otherStore = store();
        Account manager = account(storeId, "MANAGER");
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        Account stranger = account(otherStore, "EMPLOYEE");

        // Czat sklepu powstaje sam i widzi go każdy z dostępem do sklepu.
        String list = mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> storeChats = JsonPath.read(list, "$[?(@.kind == 'STORE')].id");
        assertThat(storeChats).hasSize(1);
        String storeChat = storeChats.getFirst();
        assertThat((List<Boolean>) JsonPath.read(list, "$[?(@.kind == 'STORE')].local")).containsExactly(true);
        mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(stranger.cookie()))
                .andExpect(status().isNotFound());

        // Wiadomość z plikiem; druga osoba ma nieprzeczytaną, a po odczycie autor widzi to w odczytach.
        String sent = mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages")
                        .file(new MockMultipartFile("files", "grafik.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[] {1, 2, 3}))
                        .param("body", "  Dzień dobry  ").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String messageId = JsonPath.read(sent, "$.id");
        String attachmentId = JsonPath.read(sent, "$.attachments[0].id");
        assertThat((String) JsonPath.read(sent, "$.body")).isEqualTo("Dzień dobry");
        String unread = mvc.perform(get("/api/chat/unread").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(unread, "$.total")).isEqualTo(1);
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/read").cookie(piotr.cookie()).with(csrf()))
                .andExpect(status().isNoContent());
        String thread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<String>) JsonPath.read(thread, "$.reads[*].userId")).contains(piotr.id());
        byte[] file = mvc.perform(get("/api/chat/attachments/" + attachmentId).cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(file).containsExactly(1, 2, 3);
        mvc.perform(get("/api/chat/attachments/" + attachmentId).cookie(stranger.cookie()))
                .andExpect(status().isNotFound());
        mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages").param("body", " ")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isBadRequest());

        // Cofnięcie dla wszystkich: cudzej nie cofnie pracownik, inni widzą bez treści, kierownik z treścią.
        mvc.perform(post("/api/chat/messages/" + messageId + "/retract").cookie(piotr.cookie()).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/chat/messages/" + messageId + "/retract").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk());
        String forPiotr = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(forPiotr, "$.messages[0].retracted")).isTrue();
        assertThat((Object) JsonPath.read(forPiotr, "$.messages[0].body")).isNull();
        assertThat((List<?>) JsonPath.read(forPiotr, "$.messages[0].attachments")).isEmpty();
        mvc.perform(get("/api/chat/attachments/" + attachmentId).cookie(piotr.cookie()))
                .andExpect(status().isNotFound());
        String forManager = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages")
                        .cookie(manager.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(forManager, "$.messages[0].body")).isEqualTo("Dzień dobry");
        assertThat((Boolean) JsonPath.read(forManager, "$.moderator")).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from chat_messages where id = ?::uuid", Integer.class,
                messageId)).isEqualTo(1);
        mvc.perform(post("/api/chat/messages/" + messageId + "/restore").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk());

        // Grupę zakłada kierownik, nie pracownik; osoby spoza sklepu nie doda.
        mvc.perform(post("/api/chat/groups").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Nabiał", "storeId", storeId, "memberIds", List.of(piotr.id())))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/chat/groups").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Nabiał", "storeId", storeId,
                                "memberIds", List.of(stranger.id())))))
                .andExpect(status().isBadRequest());
        String group = mvc.perform(post("/api/chat/groups").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Nabiał", "storeId", storeId, "memberIds", List.of(anna.id())))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String groupId = JsonPath.read(group, "$.id");
        assertThat((Integer) JsonPath.read(group, "$.memberCount")).isEqualTo(2);
        mvc.perform(get("/api/chat/conversations/" + groupId + "/messages").cookie(piotr.cookie()))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/chat/conversations/" + groupId + "/members").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userIds", List.of(anna.id(), piotr.id())))))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/chat/conversations/" + groupId + "/members").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userIds", List.of(manager.id(), piotr.id())))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/chat/conversations/" + groupId + "/messages").cookie(piotr.cookie()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/chat/conversations/" + groupId + "/messages").cookie(anna.cookie()))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("""
                select count(*) from chat_members where conversation_id = ?::uuid and removed_at is not null""",
                Integer.class, groupId)).isEqualTo(1);

        // Telefon wysyła sam tekst jako JSON.
        String text = mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", "Jestem"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(text, "$.body")).isEqualTo("Jestem");

        // Rozmowa dwóch osób jest jedna na parę; z osobą spoza moich sklepów jej nie ma.
        String direct = mvc.perform(post("/api/chat/direct").param("storeId", storeId).cookie(anna.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userId", piotr.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String again = mvc.perform(post("/api/chat/direct").cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", anna.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(again, "$.id")).isEqualTo(JsonPath.read(direct, "$.id"));
        assertThat((Boolean) JsonPath.read(direct, "$.local")).isTrue();
        mvc.perform(post("/api/chat/direct").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", stranger.id()))))
                .andExpect(status().isBadRequest());

        // Panel osób: obecność z ostatniego zgłoszenia.
        mvc.perform(post("/api/chat/presence").cookie(piotr.cookie()).with(csrf())).andExpect(status().isNoContent());
        String people = mvc.perform(get("/api/stores/" + storeId + "/chat/people").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<Boolean>) JsonPath.read(people, "$.others[?(@.userId == '" + piotr.id() + "')].online"))
                .containsExactly(true);
        mvc.perform(get("/api/stores/" + storeId + "/chat/people").cookie(stranger.cookie()))
                .andExpect(status().isForbidden());

        // Właściciel widzi czaty obu sklepów, a czat drugiego sklepu jest dla niego niezależny od bieżącego.
        String ownerList = mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<Boolean>) JsonPath.read(ownerList, "$[?(@.storeId == '" + otherStore + "')].local"))
                .containsExactly(false);
    }

    @Test
    void privateConversationsAndGroupsAreNotModeratedByOutsiders() throws Exception {
        String storeId = store();
        String otherStore = store();
        Account manager = account(storeId, "MANAGER");
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        Account otherManager = account(otherStore, "MANAGER");
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", anna.id(), otherStore);
        // Kierownik drugiego sklepu ma dostęp do pierwszego bez rangi: CHAT:EDIT ma tylko u siebie.
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", otherManager.id(),
                storeId);

        // Rozmowa dwóch osób: założyciel nie cofnie cudzej wiadomości i nie widzi tego, co druga osoba cofnęła.
        String direct = JsonPath.read(mvc.perform(post("/api/chat/direct").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", piotr.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        String fromPiotr = send(direct, piotr, "Prywatnie");
        mvc.perform(post("/api/chat/messages/" + fromPiotr + "/retract").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/chat/messages/" + fromPiotr + "/retract").cookie(piotr.cookie()).with(csrf()))
                .andExpect(status().isOk());
        String forAnna = mvc.perform(get("/api/chat/conversations/" + direct + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(forAnna, "$.moderator")).isFalse();
        assertThat((Object) JsonPath.read(forAnna, "$.messages[0].body")).isNull();

        // Kierownik w rozmowie z pracownikiem też nie jest moderatorem.
        String withManager = JsonPath.read(mvc.perform(post("/api/chat/direct").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", piotr.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        String toManager = send(withManager, piotr, "Mam sprawę");
        mvc.perform(post("/api/chat/messages/" + toManager + "/retract").cookie(manager.cookie()).with(csrf()))
                .andExpect(status().isForbidden());

        // Grupę niezależną od sklepu prowadzi założyciel, a nie członek z uprawnieniem do czatu w innym sklepie.
        String group = JsonPath.read(mvc.perform(post("/api/chat/groups").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Wspólna", "memberIds", List.of(anna.id(), otherManager.id())))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String forOther = mvc.perform(get("/api/chat/conversations/" + group + "/messages")
                        .cookie(otherManager.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(forOther, "$.conversation.canManage")).isFalse();
        mvc.perform(put("/api/chat/conversations/" + group + "/members").cookie(otherManager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userIds", List.of(otherManager.id())))))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/chat/conversations/" + group + "/name").cookie(otherManager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", "Moja"))))
                .andExpect(status().isForbidden());
        String fromAnna = send(group, anna, "Cześć");
        mvc.perform(post("/api/chat/messages/" + fromAnna + "/retract").cookie(otherManager.cookie()).with(csrf()))
                .andExpect(status().isForbidden());
        // Cudzej wiadomości nie cofa nikt, także zarządzający czatem (założyciel grupy); autor tak.
        mvc.perform(post("/api/chat/messages/" + fromAnna + "/retract").cookie(manager.cookie()).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/chat/messages/" + fromAnna + "/retract").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/chat/messages/" + fromAnna + "/restore").cookie(manager.cookie()).with(csrf()))
                .andExpect(status().isForbidden());

        // Grupa sklepu: kto stracił dostęp do sklepu, nie czyta jej i nie jest liczony jako członek.
        String storeGroup = JsonPath.read(mvc.perform(post("/api/chat/groups").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Kasa", "storeId", storeId, "memberIds", List.of(anna.id())))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.update("delete from user_stores where user_id = ?::uuid and store_id = ?::uuid", anna.id(), storeId);
        mvc.perform(get("/api/chat/conversations/" + storeGroup + "/messages").cookie(anna.cookie()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/chat/conversations/" + storeGroup + "/messages").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", "Jeszcze tu?"))))
                .andExpect(status().isNotFound());
        String annaList = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<String>) JsonPath.read(annaList, "$[*].id")).doesNotContain(storeGroup).contains(group);
        String managerList = mvc.perform(get("/api/chat/conversations").cookie(manager.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<Integer>) JsonPath.read(managerList, "$[?(@.id == '" + storeGroup + "')].memberCount"))
                .containsExactly(1);

        // Panel osób: godziny zmian i odbić tylko z dostępem do Czasu pracy.
        String people = mvc.perform(get("/api/stores/" + storeId + "/chat/people").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(people, "$.hours")).isFalse();
        String forOwner = mvc.perform(get("/api/stores/" + storeId + "/chat/people").cookie(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(forOwner, "$.hours")).isTrue();
    }

    @Test
    void bothPeopleOpeningConversationAtOnceGetTheSameOne() throws Exception {
        String storeId = store();
        for (int round = 0; round < 5; round++) {
            Account anna = account(storeId, "EMPLOYEE");
            Account piotr = account(storeId, "EMPLOYEE");
            java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<String> fromAnna = () -> openDirect(anna, piotr, start);
            java.util.concurrent.Callable<String> fromPiotr = () -> openDirect(piotr, anna, start);
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var first = pool.submit(fromAnna);
                var second = pool.submit(fromPiotr);
                assertThat(first.get()).isEqualTo(second.get());
            }
            assertThat(jdbc.queryForObject("""
                    select count(*) from chat_conversations where kind = 'DIRECT' and direct_key like ?""",
                    Integer.class, "%" + anna.id() + "%")).isEqualTo(1);
        }
    }

    @Test
    void mentionsPeopleDepartmentAndEveryone() throws Exception {
        String storeId = store();
        Account manager = account(storeId, "MANAGER");
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        Account kasia = account(storeId, "EMPLOYEE");
        Account stranger = account(store(), "EMPLOYEE");

        // Anna i Piotr pracują w garmażu (stałe stanowisko w Pracownikach), Kasia nie.
        String departments = mvc.perform(post("/api/stores/" + storeId + "/staff/departments").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", "Garmaż"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String deli = JsonPath.<List<String>>read(departments, "$[?(@.name == 'Garmaż')].id").getFirst();
        String structure = mvc.perform(post("/api/stores/" + storeId + "/staff/positions").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("departmentId", deli, "name", "Garmażer",
                                "roleId", TestRanks.defaultRank(jdbc, storeId, "EMPLOYEE"), "shifts", List.of()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String cook = JsonPath.<List<String>>read(structure, "$[*].positions[?(@.name == 'Garmażer')].id").getFirst();
        for (Account worker : List.of(anna, piotr)) {
            mvc.perform(post("/api/stores/" + storeId + "/staff/employees/existing").cookie(owner).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("userId", worker.id(), "positionId", cook, "shifts", List.of()))))
                    .andExpect(status().isCreated());
        }

        String list = mvc.perform(get("/api/chat/conversations").cookie(kasia.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = JsonPath.<List<String>>read(list, "$[?(@.kind == 'STORE')].id").getFirst();
        String thread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(kasia.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(thread, "$.departments[*].name")).containsExactly("Garmaż");
        assertThat((Boolean) JsonPath.read(thread, "$.canMentionAll")).isFalse();

        // @dział oznacza członków działu, @osoba jedną osobę; autor nie jest oznaczony sam przez siebie.
        String sent = mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages")
                        .param("body", "@Garmaż i @" + "Osoba proszę o sałatki")
                        .param("mentions", "department:" + deli, "user:" + manager.id())
                        .cookie(kasia.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(sent, "$.mentions[*].kind")).containsExactly("DEPARTMENT", "USER");
        assertThat(JsonPath.<String>read(sent, "$.mentions[0].label")).isEqualTo("Garmaż");
        for (Account mentioned : List.of(anna, piotr, manager)) {
            String forThem = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages")
                            .cookie(mentioned.cookie()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat((Boolean) JsonPath.read(forThem, "$.messages[-1].mentionsMe")).isTrue();
        }
        String forKasia = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(kasia.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(forKasia, "$.messages[-1].mentionsMe")).isFalse();
        String annaList = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Integer>>read(annaList, "$[?(@.id == '" + storeChat + "')].unreadMentions"))
                .containsExactly(1);

        // Osoby spoza rozmowy nie oznaczysz; @wszyscy w czacie sklepu tylko zarządzający czatem.
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(kasia.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "Hej", "mentions", List.of("user:" + stranger.id())))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(kasia.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "@wszyscy", "mentions", List.of("all")))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(manager.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "@wszyscy zebranie", "mentions", List.of("all")))))
                .andExpect(status().isCreated());
        String forKasiaAll = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages")
                        .cookie(kasia.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(forKasiaAll, "$.messages[-1].mentionsMe")).isTrue();
    }

    @Test
    void ownNotificationSoundIsUploadedRemovedAndRestored() throws Exception {
        String storeId = store();
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        byte[] wav = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E', 'f', 'm', 't', ' '};

        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, "/api/chat/settings/sound")
                        .file(new MockMultipartFile("file", "dzwiek.txt", "text/plain", "tekst".getBytes()))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isBadRequest());
        String uploaded = mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, "/api/chat/settings/sound")
                        .file(new MockMultipartFile("file", "Mój gong.wav", "audio/wav", wav))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.tone").value("CUSTOM"))
                .andExpect(jsonPath("$.settings.customSound.name").value("Mój gong"))
                .andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(uploaded, "$.settings.customSound.url");
        String soundId = JsonPath.read(uploaded, "$.settings.customSound.id");

        // Plik słyszy tylko właściciel konta.
        mvc.perform(get(url).cookie(anna.cookie()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentType("audio/wav"));
        mvc.perform(get(url).cookie(piotr.cookie())).andExpect(status().isNotFound());

        // Usunięcie to znacznik: wraca domyślny dźwięk, „Przywróć” oddaje plik i jego wybór.
        mvc.perform(delete("/api/chat/settings/sound").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousSoundId").value(soundId))
                .andExpect(jsonPath("$.settings.tone").value("CHIME"))
                .andExpect(jsonPath("$.settings.customSound").doesNotExist());
        mvc.perform(get(url).cookie(anna.cookie())).andExpect(status().isNotFound());
        mvc.perform(post("/api/chat/settings/sound/" + soundId + "/restore").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tone").value("CUSTOM"))
                .andExpect(jsonPath("$.customSound.id").value(soundId));
    }

    @Test
    void storeChatNameAndLogoAreChangedByChatManager() throws Exception {
        String storeId = store();
        Account manager = account(storeId, "MANAGER");
        Account anna = account(storeId, "EMPLOYEE");
        String list = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = JsonPath.<List<String>>read(list, "$[?(@.kind == 'STORE')].id").getFirst();
        assertThat(JsonPath.<List<Boolean>>read(list, "$[?(@.kind == 'STORE')].canEdit")).containsExactly(false);

        mvc.perform(put("/api/chat/conversations/" + storeChat + "/name").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", "Moja nazwa"))))
                .andExpect(status().isForbidden());
        String renamed = mvc.perform(put("/api/chat/conversations/" + storeChat + "/name").cookie(manager.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Intermarché Leszno"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(renamed, "$.name")).isEqualTo("Intermarché Leszno");

        // Logo: tylko obrazek, zwykły pracownik go nie zmieni, widzi go każdy z czatu.
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0};
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, "/api/chat/conversations/" + storeChat + "/logo")
                        .file(new MockMultipartFile("file", "logo.png", "image/png", png))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, "/api/chat/conversations/" + storeChat + "/logo")
                        .file(new MockMultipartFile("file", "logo.txt", "text/plain", "tekst".getBytes()))
                        .cookie(manager.cookie()).with(csrf()))
                .andExpect(status().isBadRequest());
        String changed = mvc.perform(multipart(org.springframework.http.HttpMethod.PUT,
                                "/api/chat/conversations/" + storeChat + "/logo")
                        .file(new MockMultipartFile("file", "logo.png", "image/png", png))
                        .cookie(manager.cookie()).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String logoUrl = JsonPath.read(changed, "$.conversation.logoUrl");
        byte[] served = mvc.perform(get(logoUrl).cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(served).isEqualTo(png);

        // Usunięcie to znacznik: „Przywróć” oddaje to samo logo.
        String removed = mvc.perform(delete("/api/chat/conversations/" + storeChat + "/logo").cookie(manager.cookie())
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Object) JsonPath.read(removed, "$.conversation.logoUrl")).isNull();
        String previous = JsonPath.read(removed, "$.previousLogoId");
        String restored = mvc.perform(post("/api/chat/conversations/" + storeChat + "/logo/" + previous + "/restore")
                        .cookie(manager.cookie()).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(restored, "$.logoUrl")).isEqualTo(logoUrl);
    }

    @Test
    void repliesReadReceiptsAndMutes() throws Exception {
        String storeId = store();
        String otherStore = store();
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        Account kasia = account(storeId, "EMPLOYEE");
        String list = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = JsonPath.<List<String>>read(list, "$[?(@.kind == 'STORE')].id").getFirst();

        // Odpowiedź niesie podgląd wiadomości, na którą odpowiada; spoza rozmowy = 400.
        String original = send(storeChat, anna, "Kto zamyka dziś sklep?");
        String reply = mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "Ja", "replyToId", original))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(reply, "$.replyTo.id")).isEqualTo(original);
        assertThat(JsonPath.<String>read(reply, "$.replyTo.preview")).isEqualTo("Kto zamyka dziś sklep?");
        String otherChat = JsonPath.<List<String>>read(mvc.perform(get("/api/chat/conversations")
                        .cookie(account(otherStore, "EMPLOYEE").cookie()))
                .andReturn().getResponse().getContentAsString(), "$[?(@.kind == 'STORE')].id").getFirst();
        String foreign = send(otherChat, account(otherStore, "EMPLOYEE"), "Inny sklep");
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "Zła odpowiedź", "replyToId", foreign))))
                .andExpect(status().isBadRequest());
        String annaThread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages")
                        .cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(annaThread, "$.messages[-1].replyTo.authorId")).isEqualTo(anna.id());

        // Potwierdzenia odczytu w obie strony: Piotr ich nie ma, więc Anna nie widzi jego odczytu, a on niczyjego.
        mvc.perform(put("/api/chat/settings").cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("readReceipts", false, "sound", "ALL"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tone").value("CHIME"));
        // Wybrany dźwięk zostaje, gdy starsza aplikacja zapisuje ustawienia bez niego.
        mvc.perform(put("/api/chat/settings").cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("readReceipts", false, "sound", "ALL", "tone", "BELL"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tone").value("BELL"));
        mvc.perform(put("/api/chat/settings").cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("readReceipts", false, "sound", "ALL"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tone").value("BELL"));
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/read").cookie(piotr.cookie()).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/read").cookie(kasia.cookie()).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/read").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isNoContent());
        String forAnna = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(forAnna, "$.reads[*].userId")).contains(kasia.id(), anna.id())
                .doesNotContain(piotr.id());
        String forPiotr = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(forPiotr, "$.reads[*].userId")).containsExactly(piotr.id());

        // Wyciszona rozmowa nie liczy się do licznika; wyciszona osoba jest w ustawieniach.
        send(storeChat, kasia, "Nowa wiadomość");
        assertThat(JsonPath.<Integer>read(mvc.perform(get("/api/chat/unread").cookie(anna.cookie()))
                .andReturn().getResponse().getContentAsString(), "$.total")).isEqualTo(1);
        mvc.perform(put("/api/chat/mutes/conversations/" + storeChat).cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("muted", true))))
                .andExpect(status().isOk());
        assertThat(JsonPath.<Integer>read(mvc.perform(get("/api/chat/unread").cookie(anna.cookie()))
                .andReturn().getResponse().getContentAsString(), "$.total")).isZero();
        String settings = mvc.perform(put("/api/chat/mutes/users/" + kasia.id()).cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("muted", true))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(settings, "$.mutedUsers[*].id")).containsExactly(kasia.id());
        assertThat(JsonPath.<List<String>>read(settings, "$.mutedConversations")).containsExactly(storeChat);
        mvc.perform(put("/api/chat/mutes/conversations/" + otherChat).cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("muted", true))))
                .andExpect(status().isNotFound());
        String unmuted = mvc.perform(put("/api/chat/mutes/conversations/" + storeChat).cookie(anna.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(Map.of("muted", false))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(unmuted, "$.mutedConversations")).isEmpty();
    }

    @Test
    void profileShowsWhatPersonWroteAndRankOnlyToPeopleFromSameStore() throws Exception {
        String storeId = store();
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "MANAGER");
        Account stranger = account(store(), "EMPLOYEE");

        mvc.perform(put("/api/chat/profile").cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nickname", "Pit", "about", "Nabiał i chłodnie", "phone", "abc"))))
                .andExpect(status().isBadRequest());
        String own = mvc.perform(put("/api/chat/profile").cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nickname", " Pit ", "about", "Nabiał i chłodnie", "phone",
                                "+48 600 100 200"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Boolean>read(own, "$.me")).isTrue();
        assertThat(JsonPath.<String>read(own, "$.nickname")).isEqualTo("Pit");

        String seen = mvc.perform(get("/api/chat/profiles/" + piotr.id()).param("storeId", storeId)
                        .cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(seen, "$.phone")).isEqualTo("+48 600 100 200");
        assertThat(JsonPath.<String>read(seen, "$.about")).isEqualTo("Nabiał i chłodnie");
        assertThat(JsonPath.<String>read(seen, "$.rankName")).isNotBlank();
        assertThat(JsonPath.<Boolean>read(seen, "$.me")).isFalse();
        mvc.perform(get("/api/chat/profiles/" + piotr.id()).cookie(stranger.cookie()))
                .andExpect(status().isNotFound());
    }

    @Test
    void sharedContactLetsRecipientWriteToPersonFromAnotherStore() throws Exception {
        String storeA = store();
        String storeB = store();
        Account anna = account(storeA, "EMPLOYEE");
        Account kasia = account(storeB, "EMPLOYEE");
        Account stranger = account(store(), "EMPLOYEE");
        // Marek pracuje w obu sklepach, więc zna Annę i Kasię.
        Account marek = account(storeA, "MANAGER");
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", marek.id(), storeB);
        TestRanks.assign(jdbc, marek.id(), storeB, TestRanks.defaultRank(jdbc, storeB, "MANAGER"));

        // Bez karty Anna nie napisze do Kasi ani nie zobaczy jej profilu.
        mvc.perform(post("/api/chat/direct").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", kasia.id()))))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/chat/profiles/" + kasia.id()).cookie(anna.cookie())).andExpect(status().isNotFound());

        String withAnna = JsonPath.read(mvc.perform(post("/api/chat/direct").cookie(marek.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", anna.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        // Kontakt tylko do osoby z moich sklepów.
        mvc.perform(post("/api/chat/conversations/" + withAnna + "/messages").cookie(marek.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("contactId", stranger.id()))))
                .andExpect(status().isBadRequest());
        String sent = mvc.perform(post("/api/chat/conversations/" + withAnna + "/messages").cookie(marek.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("contactId", kasia.id()))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(sent, "$.contact.id")).isEqualTo(kasia.id());
        assertThat(JsonPath.<String>read(sent, "$.body")).isEmpty();

        String list = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(list, "$[?(@.id == '" + withAnna + "')].lastMessage.preview"))
                .containsExactly("Kontakt: " + jdbc.queryForObject("select display_name from users where id = ?::uuid",
                        String.class, kasia.id()));

        // Z kartą Anna pisze do Kasi, a Kasia widzi jej profil i odpisuje w tej samej rozmowie.
        String direct = JsonPath.read(mvc.perform(post("/api/chat/direct").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", kasia.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(get("/api/chat/profiles/" + anna.id()).cookie(kasia.cookie())).andExpect(status().isOk());
        String back = JsonPath.read(mvc.perform(post("/api/chat/direct").cookie(kasia.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", anna.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(back).isEqualTo(direct);
        // Karta nie otwiera nikogo innego.
        mvc.perform(post("/api/chat/direct").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", stranger.id()))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void gifIsSentAsAnimatedImageWithItsSize() throws Exception {
        String storeId = store();
        Account anna = account(storeId, "EMPLOYEE");
        String list = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = JsonPath.<List<String>>read(list, "$[?(@.kind == 'STORE')].id").getFirst();

        // Nagłówek GIF89a z wymiarami 120 × 80 (little endian); typ z przeglądarki się nie liczy.
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 120, 0, 80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, ';'};
        String sent = mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages")
                        .file(new MockMultipartFile("files", "brawo.gif", "application/octet-stream", gif))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(sent, "$.attachments[0].kind")).isEqualTo("IMAGE");
        assertThat(JsonPath.<String>read(sent, "$.attachments[0].contentType")).isEqualTo("image/gif");
        assertThat(JsonPath.<Integer>read(sent, "$.attachments[0].width")).isEqualTo(120);
        assertThat(JsonPath.<Integer>read(sent, "$.attachments[0].height")).isEqualTo(80);
        String id = JsonPath.read(sent, "$.attachments[0].id");
        byte[] served = mvc.perform(get("/api/chat/attachments/" + id + "/view").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(served).isEqualTo(gif);

        // Lista rozmów wie, że ostatnia wiadomość to GIF (podpis „GIF” zamiast „plik”).
        String conversations = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Integer>>read(conversations, "$[?(@.kind == 'STORE')].lastMessage.gifCount"))
                .containsExactly(1);
        assertThat(JsonPath.<List<Integer>>read(conversations, "$[?(@.kind == 'STORE')].lastMessage.imageCount"))
                .containsExactly(1);

        // Bez klucza GIPHY wyszukiwarka mówi, że nie jest skonfigurowana, a pobranie GIF-a daje 503.
        String gifs = mvc.perform(get("/api/chat/gifs").param("query", "brawo").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Boolean>read(gifs, "$.configured")).isFalse();
        mvc.perform(get("/api/chat/gifs/abc123/file").cookie(anna.cookie()))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void infoPanelShowsDescriptionMembersMediaSearchAndCommonGroups() throws Exception {
        String storeId = store();
        Account manager = account(storeId, "MANAGER");
        Account anna = account(storeId, "EMPLOYEE");
        String list = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = JsonPath.<List<String>>read(list, "$[?(@.kind == 'STORE')].id").getFirst();

        // Opis zmienia ten, kto zmienia nazwę; pusty usuwa.
        mvc.perform(put("/api/chat/conversations/" + storeChat + "/description").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("description", "Mój opis"))))
                .andExpect(status().isForbidden());
        String described = mvc.perform(put("/api/chat/conversations/" + storeChat + "/description")
                        .cookie(manager.cookie()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("description", "  Sprawy całego sklepu  "))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(described, "$.description")).isEqualTo("Sprawy całego sklepu");

        // Wiadomości ze zdjęciem i z tekstem: multimedia liczą zdjęcie, szukanie bez polskich znaków znajduje tekst.
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R',
                0, 0, 0, 4, 0, 0, 0, 3};
        mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages")
                        .file(new MockMultipartFile("files", "półka.png", "image/png", png))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated());
        send(storeChat, manager, "Jutro przyjeżdża dostawa żółtego sera");
        send(storeChat, anna, "Dziękuję");

        String info = mvc.perform(get("/api/chat/conversations/" + storeChat + "/info").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(info, "$.description")).isEqualTo("Sprawy całego sklepu");
        assertThat(JsonPath.<List<String>>read(info, "$.members[*].id")).contains(anna.id(), manager.id());
        assertThat(JsonPath.<String>read(info, "$.members[0].id")).isEqualTo(anna.id());
        assertThat(JsonPath.<Integer>read(info, "$.media.images")).isEqualTo(1);
        assertThat(JsonPath.<String>read(info, "$.media.recent[0].attachment.kind")).isEqualTo("IMAGE");
        String media = mvc.perform(get("/api/chat/conversations/" + storeChat + "/media").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(media, "$[*].attachment.fileName")).containsExactly("półka.png");
        String hits = mvc.perform(get("/api/chat/conversations/" + storeChat + "/search").param("query", "ZOLTE dostawa")
                        .cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(hits, "$[*].preview"))
                .containsExactly("Jutro przyjeżdża dostawa żółtego sera");

        // Motyw czatu: osobno dla konta, wraca w rozmowie i w panelu; spoza listy = 400.
        assertThat(JsonPath.<String>read(info, "$.theme")).isEqualTo("DEFAULT");
        mvc.perform(put("/api/chat/conversations/" + storeChat + "/theme").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("theme", "MINT"))))
                .andExpect(status().isOk());
        mvc.perform(put("/api/chat/conversations/" + storeChat + "/theme").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("theme", "NEON"))))
                .andExpect(status().isBadRequest());
        String annaChat = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(annaChat, "$.theme")).isEqualTo("MINT");
        String managerChat = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages")
                        .cookie(manager.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(managerChat, "$.theme")).isEqualTo("DEFAULT");

        // Rozmowa dwóch osób: profil drugiej osoby i wspólne grupy (czat sklepu), bez „wszyscy” i działów.
        String direct = mvc.perform(post("/api/chat/direct").param("storeId", storeId).cookie(anna.cookie())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userId", manager.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String directId = JsonPath.read(direct, "$.id");
        String directInfo = mvc.perform(get("/api/chat/conversations/" + directId + "/info").param("storeId", storeId)
                        .cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(directInfo, "$.peer.id")).isEqualTo(manager.id());
        assertThat(JsonPath.<List<String>>read(directInfo, "$.commonGroups[*].conversation.id")).contains(storeChat);
        String thread = mvc.perform(get("/api/chat/conversations/" + directId + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Boolean) JsonPath.read(thread, "$.canMentionAll")).isFalse();
        assertThat(JsonPath.<List<Object>>read(thread, "$.departments")).isEmpty();
        mvc.perform(post("/api/chat/conversations/" + directId + "/messages").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "@wszyscy", "mentions", List.of("all")))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void phonesGetChatPushUnlessMutedButMentionsAlwaysCome() throws Exception {
        String storeId = store();
        Account anna = account(storeId, "EMPLOYEE");
        Account piotr = account(storeId, "EMPLOYEE");
        Account kasia = account(storeId, "EMPLOYEE");
        String piotrToken = "ExponentPushToken[piotr-" + UUID.randomUUID() + "]";
        String kasiaToken = "ExponentPushToken[kasia-" + UUID.randomUUID() + "]";
        for (var device : List.of(Map.entry(piotr, piotrToken), Map.entry(kasia, kasiaToken))) {
            mvc.perform(put("/api/me/push-token").cookie(device.getKey().cookie()).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("token", device.getValue(), "platform", "android"))))
                    .andExpect(status().is2xxSuccessful());
        }
        String list = mvc.perform(get("/api/chat/conversations").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String storeChat = JsonPath.<List<String>>read(list, "$[?(@.kind == 'STORE')].id").getFirst();

        // Zwykła wiadomość: oboje, z autorem w treści i rozmową do otwarcia; autor nic nie dostaje.
        clearInvocations(pushClient);
        send(storeChat, anna, "Dostawa przyjechała");
        assertThat(pushed()).filteredOn(message -> message.body().endsWith(": Dostawa przyjechała"))
                .extracting(ExpoPushClient.Message::token).containsExactlyInAnyOrder(piotrToken, kasiaToken);
        assertThat(pushed().getFirst().data()).containsEntry("url", "/chat/" + storeChat);

        // Piotr wycisza rozmowę, Kasia Annę: zwykła wiadomość nie przychodzi do nikogo.
        mvc.perform(put("/api/chat/mutes/conversations/" + storeChat).cookie(piotr.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("muted", true))))
                .andExpect(status().isOk());
        mvc.perform(put("/api/chat/mutes/users/" + anna.id()).cookie(kasia.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("muted", true))))
                .andExpect(status().isOk());
        clearInvocations(pushClient);
        send(storeChat, anna, "Cisza");

        // Oznaczenie przychodzi mimo wyciszenia.
        mvc.perform(post("/api/chat/conversations/" + storeChat + "/messages").cookie(anna.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", "@Piotr spójrz", "mentions", List.of("user:" + piotr.id())))))
                .andExpect(status().isCreated());
        List<ExpoPushClient.Message> after = pushed();
        assertThat(after).noneMatch(message -> message.body().contains("Cisza"));
        assertThat(after).filteredOn(message -> message.body().equals("@Piotr spójrz"))
                .extracting(ExpoPushClient.Message::token).containsExactly(piotrToken);
        assertThat(after).filteredOn(message -> message.body().equals("@Piotr spójrz"))
                .allMatch(message -> message.title().contains("oznacza Cię"));
    }

    /** Wiadomości wysłane do usługi push (wysyłka idzie w tle po zatwierdzeniu, więc czekamy na nią). */
    @SuppressWarnings("unchecked")
    private List<ExpoPushClient.Message> pushed() throws InterruptedException {
        Thread.sleep(500);
        ArgumentCaptor<List<ExpoPushClient.Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(pushClient, timeout(3000).atLeast(0)).send(captor.capture());
        return captor.getAllValues().stream().flatMap(List::stream).toList();
    }

    private String openDirect(Account me, Account other, java.util.concurrent.CyclicBarrier start) throws Exception {
        start.await();
        return JsonPath.read(mvc.perform(post("/api/chat/direct").cookie(me.cookie()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("userId", other.id()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String send(String conversationId, Account author, String body) throws Exception {
        return JsonPath.read(mvc.perform(post("/api/chat/conversations/" + conversationId + "/messages")
                        .cookie(author.cookie()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("body", body))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private record Account(String id, Cookie cookie) {
    }

    private Account account(String storeId, String rankKey) throws Exception {
        String username = "chat" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, ?, ?, (select id from roles where system_key = 'ACCOUNT')) returning id""", String.class,
                username, "Osoba " + username, passwordEncoder.encode("haslo-pracownika"));
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", userId, storeId);
        TestRanks.assign(jdbc, userId, storeId, TestRanks.defaultRank(jdbc, storeId, rankKey));
        return new Account(userId, login(username, "haslo-pracownika"));
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String store() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private static String json(Map<String, ?> value) {
        return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(value);
    }
}
