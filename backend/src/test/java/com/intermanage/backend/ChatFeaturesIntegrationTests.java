package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Funkcje czatu jak w WhatsAppie: zmiana treści, przekazywanie, głosówki i filmy, gwiazdki, „usuń u mnie”, przypięte,
 * ankiety, układ listy, ptaszki, wiadomości systemowe, wyjście z grupy i grupa tylko dla zarządzających.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ChatFeaturesIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    private Cookie owner;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
    }

    @Test
    void authorEditsMessageForQuarterOfAnHour() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        String chat = direct(anna, piotr);
        String id = send(chat, anna, "Dostawa o 8");

        String edited = body(put("/api/chat/messages/" + id), anna, Map.of("body", "Dostawa o *9*",
                "mentions", List.of("user:" + piotr.id())), 200);
        assertThat(JsonPath.<String>read(edited, "$.body")).isEqualTo("Dostawa o *9*");
        assertThat(JsonPath.<String>read(edited, "$.editedAt")).isNotNull();
        assertThat(JsonPath.<String>read(thread(chat, piotr), "$.messages[0].body")).isEqualTo("Dostawa o *9*");
        assertThat(JsonPath.<Boolean>read(thread(chat, piotr), "$.messages[0].mentionsMe")).isTrue();
        // Poprzednia treść zostaje w bazie, a lista pokazuje tekst bez znaczników.
        assertThat(jdbc.queryForObject("select count(*) from chat_message_edits where message_id = ?::uuid",
                Integer.class, id)).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(conversations(piotr), "$[?(@.id == '" + chat + "')].lastMessage.preview"))
                .containsExactly("Dostawa o 9");

        body(put("/api/chat/messages/" + id), piotr, Map.of("body", "Nie moja"), 403);
        jdbc.update("update chat_messages set created_at = created_at - interval '16 minutes' where id = ?::uuid", id);
        body(put("/api/chat/messages/" + id), anna, Map.of("body", "Za późno"), 409);
        assertThat((Object) JsonPath.read(thread(chat, anna), "$.messages[0].editableUntil")).isNull();
    }

    @Test
    void forwardCopiesTextFilesAndPollWithoutVotes() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        Account kasia = account(store, "EMPLOYEE");
        String from = direct(anna, piotr);
        String to = direct(anna, kasia);
        byte[] pdf = "%PDF-1.4 grafik".getBytes(StandardCharsets.UTF_8);
        String withFile = JsonPath.read(mvc.perform(multipart("/api/chat/conversations/" + from + "/messages")
                        .file(new MockMultipartFile("files", "grafik.pdf", "application/pdf", pdf))
                        .param("body", "Grafik").cookie(piotr.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String poll = poll(from, piotr, "Kto w sobotę?", List.of("Ja", "Nie ja"), false);
        String option = JsonPath.read(poll, "$.poll.options[0].id");
        String pollId = JsonPath.read(poll, "$.id");
        body(post("/api/chat/messages/" + pollId + "/votes"), piotr, Map.of("optionIds", List.of(option)), 200);

        body(post("/api/chat/forward"), anna, Map.of("messageIds", List.of(withFile, pollId),
                "conversationIds", List.of(to)), 204);
        String forKasia = thread(to, kasia);
        assertThat(JsonPath.<List<Boolean>>read(forKasia, "$.messages[*].forwarded")).containsExactly(true, true);
        assertThat(JsonPath.<String>read(forKasia, "$.messages[0].body")).isEqualTo("Grafik");
        assertThat(JsonPath.<Integer>read(forKasia, "$.messages[1].poll.voters")).isZero();
        String copy = JsonPath.read(forKasia, "$.messages[0].attachments[0].id");
        assertThat(mvc.perform(get("/api/chat/attachments/" + copy).cookie(kasia.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).isEqualTo(pdf);
        // Przekazanej się nie zmienia, a obca rozmowa jest niedostępna w obie strony.
        assertThat((Object) JsonPath.read(thread(to, anna), "$.messages[0].editableUntil")).isNull();
        body(post("/api/chat/forward"), kasia, Map.of("messageIds", List.of(withFile), "conversationIds",
                List.of(to)), 404);
        body(post("/api/chat/forward"), piotr, Map.of("messageIds", List.of(withFile), "conversationIds",
                List.of(to)), 404);
    }

    @Test
    void voiceMessageAndVideoPlayWithRanges() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        String chat = direct(anna, piotr);
        byte[] m4a = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'M', '4', 'A', ' ', 1, 2, 3, 4, 5, 6, 7, 8};
        String sent = mvc.perform(multipart("/api/chat/conversations/" + chat + "/messages")
                        .file(new MockMultipartFile("files", "glos.m4a", "audio/mp4", m4a))
                        .param("voice", "true").param("durationMs", "12400").param("waveform", "10,50,100")
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(sent, "$.attachments[0].kind")).isEqualTo("AUDIO");
        assertThat(JsonPath.<Integer>read(sent, "$.attachments[0].durationMs")).isEqualTo(12400);
        assertThat(JsonPath.<String>read(sent, "$.attachments[0].waveform")).isEqualTo("10,50,100");
        String id = JsonPath.read(sent, "$.attachments[0].id");
        byte[] part = mvc.perform(get("/api/chat/attachments/" + id + "/view").cookie(piotr.cookie())
                        .header(HttpHeaders.RANGE, "bytes=4-7"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 4-7/20"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(part).isEqualTo(Arrays.copyOfRange(m4a, 4, 8));
        assertThat(JsonPath.<List<Integer>>read(conversations(piotr), "$[?(@.id == '" + chat + "')].lastMessage.voiceMs"))
                .containsExactly(12400);
        // Nagranie bez dźwięku w środku i tekst obok głosówki odpadają.
        mvc.perform(multipart("/api/chat/conversations/" + chat + "/messages")
                        .file(new MockMultipartFile("files", "glos.m4a", "audio/mp4", new byte[] {1, 2, 3, 4, 5, 6}))
                        .param("voice", "true").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isBadRequest());

        byte[] mp4 = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0};
        String video = mvc.perform(multipart("/api/chat/conversations/" + chat + "/messages")
                        .file(new MockMultipartFile("files", "paleta.mp4", "video/mp4", mp4))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(video, "$.attachments[0].kind")).isEqualTo("VIDEO");
        assertThat(JsonPath.<String>read(video, "$.attachments[0].expiresAt")).isNotNull();
        // Głosówek nie ma w multimediach, film jest.
        String media = mvc.perform(get("/api/chat/conversations/" + chat + "/media").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(media, "$[*].attachment.kind")).containsExactly("VIDEO");
    }

    @Test
    void starsAndDeletingForMeAreOnlyMine() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        String chat = direct(anna, piotr);
        String first = send(chat, anna, "Kod do bramy 1234");
        String second = send(chat, anna, "Druga");

        body(put("/api/chat/starred"), piotr, Map.of("messageIds", List.of(first), "starred", true), 204);
        String starred = json(get("/api/chat/starred"), piotr);
        assertThat(JsonPath.<List<String>>read(starred, "$[*].message.id")).containsExactly(first);
        assertThat(JsonPath.<String>read(starred, "$[0].conversationId")).isEqualTo(chat);
        assertThat(JsonPath.<Boolean>read(thread(chat, piotr), "$.messages[0].starred")).isTrue();
        assertThat(JsonPath.<Boolean>read(thread(chat, anna), "$.messages[0].starred")).isFalse();

        body(post("/api/chat/hidden"), piotr, Map.of("messageIds", List.of(second)), 204);
        assertThat(JsonPath.<List<String>>read(thread(chat, piotr), "$.messages[*].id")).containsExactly(first);
        assertThat(JsonPath.<List<String>>read(thread(chat, anna), "$.messages[*].id")).containsExactly(first, second);
        assertThat(JsonPath.<List<Integer>>read(conversations(piotr), "$[?(@.id == '" + chat + "')].unread"))
                .containsExactly(1);
        assertThat(JsonPath.<List<String>>read(conversations(piotr), "$[?(@.id == '" + chat + "')].lastMessage.preview"))
                .containsExactly("Kod do bramy 1234");
        body(post("/api/chat/hidden/restore"), piotr, Map.of("messageIds", List.of(second)), 204);
        assertThat(JsonPath.<List<String>>read(thread(chat, piotr), "$.messages[*].id")).containsExactly(first, second);

        body(put("/api/chat/starred"), piotr, Map.of("messageIds", List.of(first), "starred", false), 204);
        assertThat(JsonPath.<List<?>>read(json(get("/api/chat/starred"), piotr), "$")).isEmpty();
    }

    @Test
    void pinnedMessagesKeepNewestThreeAndExpire() throws Exception {
        String store = store();
        Account manager = account(store, "MANAGER");
        Account anna = account(store, "EMPLOYEE");
        String group = group(manager, store, "Zmiana A", anna);
        String[] ids = new String[4];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = send(group, anna, "Ważne " + i);
            body(put("/api/chat/messages/" + ids[i] + "/pin"), anna, Map.of("hours", 24), 204);
        }
        String forManager = thread(group, manager);
        assertThat(JsonPath.<List<String>>read(forManager, "$.pins[*].messageId"))
                .containsExactly(ids[3], ids[2], ids[1]);
        assertThat(JsonPath.<String>read(forManager, "$.pins[0].preview")).isEqualTo("Ważne 3");
        body(delete("/api/chat/messages/" + ids[3] + "/pin"), anna, null, 204);
        jdbc.update("update chat_message_pins set expires_at = now() where message_id = ?::uuid", ids[2]);
        assertThat(JsonPath.<List<String>>read(thread(group, anna), "$.pins[*].messageId")).containsExactly(ids[1]);
        body(put("/api/chat/messages/" + ids[2] + "/pin"), anna, Map.of("hours", 168), 204);
        body(put("/api/chat/messages/" + ids[2] + "/pin"), anna, Map.of("hours", 5), 400);

        // W czacie całego sklepu przypina zarządzający czatem.
        String storeChat = storeChat(anna);
        String inStore = send(storeChat, anna, "Klucze u mnie");
        body(put("/api/chat/messages/" + inStore + "/pin"), anna, Map.of("hours", 24), 403);
        body(put("/api/chat/messages/" + inStore + "/pin"), manager, Map.of("hours", 24), 204);
        assertThat(JsonPath.<Boolean>read(thread(storeChat, anna), "$.canPin")).isFalse();
    }

    @Test
    void pollCountsVotesAndChangesThem() throws Exception {
        String store = store();
        Account manager = account(store, "MANAGER");
        Account anna = account(store, "EMPLOYEE");
        String group = group(manager, store, "Wigilia", anna);
        String poll = poll(group, manager, "Kiedy wigilia?", List.of("Piątek", "Sobota", "Niedziela"), true);
        String id = JsonPath.read(poll, "$.id");
        List<String> options = JsonPath.read(poll, "$.poll.options[*].id");

        body(post("/api/chat/messages/" + id + "/votes"), anna,
                Map.of("optionIds", List.of(options.get(0), options.get(1))), 200);
        String changed = body(post("/api/chat/messages/" + id + "/votes"), anna,
                Map.of("optionIds", List.of(options.get(1))), 200);
        assertThat(JsonPath.<Integer>read(changed, "$.poll.voters")).isEqualTo(1);
        assertThat(JsonPath.<List<Boolean>>read(changed, "$.poll.options[*].mine")).containsExactly(false, true, false);
        assertThat(JsonPath.<List<String>>read(thread(group, manager),
                "$.messages[-1].poll.options[1].votes[*].id")).containsExactly(anna.id());
        assertThat(JsonPath.<List<String>>read(conversations(anna), "$[?(@.id == '" + group + "')].lastMessage.preview"))
                .containsExactly("Ankieta: Kiedy wigilia?");

        String single = poll(group, manager, "Pizza?", List.of("Tak", "Nie"), false);
        List<String> two = JsonPath.read(single, "$.poll.options[*].id");
        body(post("/api/chat/messages/" + JsonPath.read(single, "$.id") + "/votes"), anna,
                Map.of("optionIds", two), 400);
        body(post("/api/chat/conversations/" + group + "/polls"), manager,
                Map.of("question", "Jedna?", "options", List.of("Tak", " tak "), "multiple", false), 400);
        body(post("/api/chat/conversations/" + group + "/polls"), manager,
                Map.of("question", "Jedna?", "options", List.of("Tak"), "multiple", false), 400);
    }

    @Test
    void listPinsArchivesAndMarksUnread() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        Account kasia = account(store, "EMPLOYEE");
        String older = direct(anna, piotr);
        send(older, piotr, "Pierwsza");
        String newer = direct(anna, kasia);
        send(newer, kasia, "Druga");

        body(put("/api/chat/conversations/" + older + "/state"), anna, Map.of("pinned", true), 200);
        assertThat(JsonPath.<String>read(conversations(anna), "$[0].id")).isEqualTo(older);
        assertThat(unread(anna)).isEqualTo(2);
        body(put("/api/chat/conversations/" + newer + "/state"), anna, Map.of("archived", true), 200);
        assertThat(unread(anna)).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(json(get("/api/chat/settings"), anna), "$.archivedConversations"))
                .containsExactly(newer);

        body(post("/api/chat/conversations/" + older + "/read"), anna, null, 204);
        assertThat(unread(anna)).isZero();
        body(put("/api/chat/conversations/" + older + "/state"), anna, Map.of("markedUnread", true), 200);
        assertThat(unread(anna)).isEqualTo(1);
        body(post("/api/chat/conversations/" + older + "/read"), anna, null, 204);
        assertThat(unread(anna)).isZero();

        // Trzy przypięte to komplet; archiwum odpina.
        Account[] others = {account(store, "EMPLOYEE"), account(store, "EMPLOYEE"), account(store, "EMPLOYEE")};
        for (int i = 0; i < 2; i++) {
            body(put("/api/chat/conversations/" + direct(anna, others[i]) + "/state"), anna, Map.of("pinned", true), 200);
        }
        String fourth = direct(anna, others[2]);
        body(put("/api/chat/conversations/" + fourth + "/state"), anna, Map.of("pinned", true), 409);
        String archived = body(put("/api/chat/conversations/" + older + "/state"), anna, Map.of("archived", true), 200);
        assertThat(JsonPath.<Boolean>read(archived, "$.pinned")).isFalse();
        body(put("/api/chat/conversations/" + fourth + "/state"), anna, Map.of("pinned", true), 200);
    }

    @Test
    void ticksShowSentDeliveredAndRead() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        String chat = direct(anna, piotr);
        send(chat, anna, "Jesteś?");
        assertThat(ticks(anna, chat)).isEqualTo("SENT");
        // Obecność Piotra (otwarta aplikacja) po wysłaniu = wiadomość doszła.
        body(post("/api/chat/presence"), piotr, null, 204);
        assertThat(ticks(anna, chat)).isEqualTo("DELIVERED");
        assertThat(JsonPath.<List<String>>read(thread(chat, anna), "$.deliveries[*].userId"))
                .contains(piotr.id());
        body(post("/api/chat/conversations/" + chat + "/read"), piotr, null, 204);
        assertThat(ticks(anna, chat)).isEqualTo("READ");
        // Bez potwierdzeń odczytu zostają szare.
        body(put("/api/chat/settings"), piotr, Map.of("readReceipts", false, "sound", "ALL"), 200);
        assertThat(ticks(anna, chat)).isEqualTo("DELIVERED");
        // Rozmowa z samym sobą: notatki, zawsze wyświetlone.
        String self = JsonPath.read(body(post("/api/chat/direct"), anna, Map.of("userId", anna.id()), 200), "$.id");
        send(self, anna, "Kupić taśmę");
        assertThat(ticks(anna, self)).isEqualTo("READ");
        assertThat(JsonPath.<List<Boolean>>read(conversations(anna), "$[?(@.id == '" + self + "')].self"))
                .containsExactly(true);
        assertThat(JsonPath.<String>read(json(get("/api/chat/conversations/" + self + "/info"), anna),
                "$.peer.id")).isEqualTo(anna.id());
    }

    @Test
    void groupChangesAreSystemMessagesAndMemberLeavesAndReturns() throws Exception {
        String store = store();
        Account manager = account(store, "MANAGER");
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        String group = group(manager, store, "Nabiał", anna);
        body(put("/api/chat/conversations/" + group + "/members"), manager,
                Map.of("userIds", List.of(manager.id(), anna.id(), piotr.id())), 200);
        body(put("/api/chat/conversations/" + group + "/name"), manager, Map.of("name", "Nabiał i sery"), 200);
        String forAnna = thread(group, anna);
        assertThat(JsonPath.<List<Boolean>>read(forAnna, "$.messages[*].system")).containsExactly(true, true, true);
        assertThat(JsonPath.<String>read(forAnna, "$.messages[1].body")).contains("dodaje: ");
        assertThat(JsonPath.<String>read(forAnna, "$.messages[2].body")).endsWith("zmienia nazwę na „Nabiał i sery”");
        // Nie liczą się do nieprzeczytanych ani do podglądu, nie da się na nie zareagować.
        assertThat(JsonPath.<List<Integer>>read(conversations(anna), "$[?(@.id == '" + group + "')].unread"))
                .containsExactly(0);
        body(post("/api/chat/messages/" + JsonPath.read(forAnna, "$.messages[1].id") + "/reactions"), anna,
                Map.of("emoji", "👍"), 400);

        body(post("/api/chat/conversations/" + group + "/leave"), anna, null, 204);
        mvc.perform(get("/api/chat/conversations/" + group + "/messages").cookie(anna.cookie()))
                .andExpect(status().isNotFound());
        body(post("/api/chat/conversations/" + group + "/rejoin"), anna, null, 200);
        assertThat(JsonPath.<String>read(thread(group, anna), "$.messages[-1].body")).endsWith("wraca do grupy");

        // Usunięty przez zarządzającego sam nie wróci; do czatu sklepu i rozmowy dwóch osób „opuść” nie pasuje.
        body(put("/api/chat/conversations/" + group + "/members"), manager,
                Map.of("userIds", List.of(manager.id(), anna.id())), 200);
        body(post("/api/chat/conversations/" + group + "/rejoin"), piotr, null, 403);
        body(post("/api/chat/conversations/" + storeChat(anna) + "/leave"), anna, null, 400);
    }

    @Test
    void independentGroupIsLedByLongestMemberAfterFounderLeaves() throws Exception {
        String store = store();
        Account manager = account(store, "MANAGER");
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        String group = group(manager, null, "Rowery", anna, piotr);
        jdbc.update("""
                update chat_members set added_at = added_at - interval '1 minute'
                where conversation_id = ?::uuid and user_id = ?::uuid""", group, anna.id());
        assertThat(JsonPath.<Boolean>read(thread(group, anna), "$.conversation.canManage")).isFalse();
        String retracted = send(group, piotr, "Cofnięta");
        body(post("/api/chat/messages/" + retracted + "/retract"), piotr, null, 200);
        body(post("/api/chat/conversations/" + group + "/leave"), manager, null, 204);
        String forAnna = thread(group, anna);
        assertThat(JsonPath.<Boolean>read(forAnna, "$.conversation.canManage")).isTrue();
        assertThat(JsonPath.<Boolean>read(thread(group, piotr), "$.conversation.canManage")).isFalse();
        // Prowadzi grupę, ale treści cofniętych nie widzi.
        assertThat(JsonPath.<Boolean>read(forAnna, "$.moderator")).isFalse();
        assertThat(JsonPath.<List<String>>read(forAnna, "$.messages[?(@.id == '" + retracted + "')].body"))
                .containsExactly((String) null);
    }

    @Test
    void onlyManagersPostWhenGroupIsRestricted() throws Exception {
        String store = store();
        Account manager = account(store, "MANAGER");
        Account anna = account(store, "EMPLOYEE");
        String group = group(manager, store, "Ogłoszenia", anna);
        body(put("/api/chat/conversations/" + group + "/posting"), anna, Map.of("adminsOnly", true), 403);
        body(put("/api/chat/conversations/" + group + "/posting"), manager, Map.of("adminsOnly", true), 200);
        assertThat(JsonPath.<Boolean>read(thread(group, anna), "$.conversation.canPost")).isFalse();
        body(post("/api/chat/conversations/" + group + "/messages"), anna, Map.of("body", "Mogę?"), 403);
        String id = send(group, manager, "Zebranie o 14");
        body(post("/api/chat/messages/" + id + "/reactions"), anna, Map.of("emoji", "👍"), 200);
        body(put("/api/chat/conversations/" + group + "/posting"), manager, Map.of("adminsOnly", false), 200);
        send(group, anna, "Będę");
    }

    @Test
    void timedMuteEndsAndSearchCoversAllMyConversations() throws Exception {
        String store = store();
        Account anna = account(store, "EMPLOYEE");
        Account piotr = account(store, "EMPLOYEE");
        Account kasia = account(store, "EMPLOYEE");
        String chat = direct(anna, piotr);
        String foreign = direct(piotr, kasia);
        send(chat, piotr, "Paleta żółtego sera na rampie");
        send(foreign, piotr, "Żółty ser dla Kasi");
        send(storeChat(anna), kasia, "ZOLTY dywan przy wejściu");

        String hits = json(get("/api/chat/search").param("query", "żółt"), anna);
        assertThat(JsonPath.<List<String>>read(hits, "$[*].preview"))
                .containsExactly("ZOLTY dywan przy wejściu", "Paleta żółtego sera na rampie");
        assertThat(JsonPath.<String>read(hits, "$[1].conversationId")).isEqualTo(chat);

        String muted = body(put("/api/chat/mutes/conversations/" + chat), anna, Map.of("muted", true, "hours", 8), 200);
        assertThat(JsonPath.<List<String>>read(muted, "$.mutedConversations")).containsExactly(chat);
        assertThat(JsonPath.<String>read(muted, "$.nextUnmuteAt")).isNotNull();
        long before = unread(anna);
        jdbc.update("update chat_mutes set muted_until = now() - interval '1 second' where target_id = ?::uuid", chat);
        assertThat(unread(anna)).isEqualTo(before + 1);
        // Po upływie czasu można wyciszyć od nowa, tym razem na zawsze.
        String again = body(put("/api/chat/mutes/conversations/" + chat), anna, Map.of("muted", true), 200);
        assertThat((Object) JsonPath.read(again, "$.nextUnmuteAt")).isNull();
        body(put("/api/chat/mutes/conversations/" + chat), anna, Map.of("muted", true, "hours", 0), 400);
    }

    // ---------------------------------------------------------------- pomocnicze

    private long unread(Account account) throws Exception {
        return ((Number) JsonPath.read(json(get("/api/chat/unread"), account), "$.total")).longValue();
    }

    private String ticks(Account account, String conversationId) throws Exception {
        return JsonPath.<List<String>>read(conversations(account),
                "$[?(@.id == '" + conversationId + "')].lastMessage.status").getFirst();
    }

    private String conversations(Account account) throws Exception {
        return json(get("/api/chat/conversations"), account);
    }

    private String storeChat(Account account) throws Exception {
        return JsonPath.<List<String>>read(conversations(account), "$[?(@.kind == 'STORE')].id").getFirst();
    }

    private String thread(String conversationId, Account account) throws Exception {
        return json(get("/api/chat/conversations/" + conversationId + "/messages"), account);
    }

    private String direct(Account me, Account other) throws Exception {
        return JsonPath.read(body(post("/api/chat/direct"), me, Map.of("userId", other.id()), 200), "$.id");
    }

    private String group(Account manager, String storeId, String name, Account... people) throws Exception {
        Map<String, Object> request = new java.util.HashMap<>();
        request.put("name", name);
        request.put("storeId", storeId);
        request.put("memberIds", Arrays.stream(people).map(Account::id).toList());
        return JsonPath.read(body(post("/api/chat/groups"), manager, request, 201), "$.id");
    }

    private String poll(String conversationId, Account author, String question, List<String> options, boolean multiple)
            throws Exception {
        return body(post("/api/chat/conversations/" + conversationId + "/polls"), author,
                Map.of("question", question, "options", options, "multiple", multiple), 201);
    }

    private String send(String conversationId, Account author, String text) throws Exception {
        return JsonPath.read(body(post("/api/chat/conversations/" + conversationId + "/messages"), author,
                Map.of("body", text), 201), "$.id");
    }

    private String json(MockHttpServletRequestBuilder request, Account account) throws Exception {
        return mvc.perform(request.cookie(account.cookie())).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private String body(MockHttpServletRequestBuilder request, Account account, Map<String, ?> content, int expected)
            throws Exception {
        request.cookie(account.cookie()).with(csrf());
        if (content != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(content));
        }
        return mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private record Account(String id, Cookie cookie) {
    }

    private Account account(String storeId, String rankKey) throws Exception {
        String username = "funkcje" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, ?, ?, (select id from roles where system_key = 'ACCOUNT')) returning id""", String.class,
                username, "Osoba " + username, passwordEncoder.encode("haslo-pracownika"));
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", userId, storeId);
        TestRanks.assign(jdbc, userId, storeId, TestRanks.defaultRank(jdbc, storeId, rankKey));
        return new Account(userId, login(username, "haslo-pracownika"));
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private String store() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }
}
