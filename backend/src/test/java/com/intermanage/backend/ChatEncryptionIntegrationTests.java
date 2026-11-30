package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.chat.component.ChatEncryptionJob;
import com.intermanage.backend.common.component.PrivateObjectStorage;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Czat w bazie jest zaszyfrowany kluczem aplikacji (treść i pliki), stare jawne wiersze szyfruje zadanie w tle, a
 * zdjęcia idą do prywatnego R2 (odczyt przez podpisany adres) albo, bez R2, do bazy; po tygodniu wygasają.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.secret-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ChatEncryptionIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    ChatEncryptionJob job;

    @MockitoBean
    PrivateObjectStorage privateStorage;

    private Cookie owner;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
    }

    @Test
    void messagesFilesAndImagesAreEncryptedInDatabase() throws Exception {
        String storeId = store();
        Account anna = account(storeId);
        Account piotr = account(storeId);
        String storeChat = storeChat(storeId, anna);
        byte[] png = png(3, 2);

        String sent = mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages")
                        .file(new MockMultipartFile("files", "grafik.xlsx", "application/octet-stream",
                                new byte[] {1, 2, 3}))
                        .file(new MockMultipartFile("files", "zrzut.png", "image/png", png))
                        .param("body", "Tajna dostawa w czwartek").cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String messageId = JsonPath.read(sent, "$.id");
        assertThat((String) JsonPath.read(sent, "$.body")).isEqualTo("Tajna dostawa w czwartek");
        String fileId = list(sent, "$.attachments[?(@.kind == 'FILE')].id").getFirst().toString();
        String imageId = list(sent, "$.attachments[?(@.kind == 'IMAGE')].id").getFirst().toString();
        assertThat(list(sent, "$.attachments[?(@.kind == 'IMAGE')].width")).containsExactly(3);
        assertThat(list(sent, "$.attachments[?(@.kind == 'IMAGE')].height")).containsExactly(2);
        assertThat(list(sent, "$.attachments[?(@.kind == 'IMAGE')].expiresAt")).hasSize(1);

        // W bazie nie ma treści ani plików jawnie.
        String stored = jdbc.queryForObject("select body from chat_messages where id = ?::uuid", String.class,
                messageId);
        assertThat(stored).startsWith("enc1:").doesNotContain("dostawa");
        for (String id : List.of(fileId, imageId)) {
            byte[] content = jdbc.queryForObject("select content from chat_attachments where id = ?::uuid",
                    byte[].class, id);
            assertThat(new String(content, 0, 6, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("IMENC1");
        }

        // Odczyt bez zmian: treść, lista rozmów, plik i zdjęcie (bez R2 z bazy).
        String thread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(thread, "$.messages[0].body")).isEqualTo("Tajna dostawa w czwartek");
        String list = mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list(list, "$[?(@.id == '" + storeChat + "')].lastMessage.preview"))
                .containsExactly("Tajna dostawa w czwartek");
        assertThat(mvc.perform(get("/api/chat/attachments/" + fileId).cookie(piotr.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray())
                .containsExactly(1, 2, 3);
        assertThat(mvc.perform(get("/api/chat/attachments/" + imageId + "/view").cookie(piotr.cookie()))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "image/png"))
                .andReturn().getResponse().getContentAsByteArray()).isEqualTo(png);
        mvc.perform(get("/api/chat/attachments/" + fileId + "/view").cookie(piotr.cookie()))
                .andExpect(status().isNotFound());

        // Po tygodniu zdjęcie wygasa, plik nie.
        jdbc.update("update chat_attachments set expires_at = now() - interval '1 minute' where id = ?::uuid",
                imageId);
        mvc.perform(get("/api/chat/attachments/" + imageId + "/view").cookie(piotr.cookie()))
                .andExpect(status().isNotFound());
    }

    @Test
    void oldPlainMessagesAreEncryptedByJob() throws Exception {
        String storeId = store();
        Account anna = account(storeId);
        String storeChat = storeChat(storeId, anna);
        String messageId = jdbc.queryForObject("""
                insert into chat_messages (id, conversation_id, author_id, body, created_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, 'Stara wiadomość', now()) returning id""", String.class,
                storeChat, anna.id());
        String fileId = jdbc.queryForObject("""
                insert into chat_attachments (id, message_id, kind, file_name, content_type, size_bytes, content,
                    created_at)
                values (gen_random_uuid(), ?::uuid, 'FILE', 'stary.txt', 'text/plain', 3, '\\x414243', now())
                returning id""", String.class, messageId);

        job.sealAll();

        assertThat(jdbc.queryForObject("select body from chat_messages where id = ?::uuid", String.class, messageId))
                .startsWith("enc1:");
        String thread = mvc.perform(get("/api/chat/conversations/" + storeChat + "/messages").cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list(thread, "$.messages[*].body")).contains("Stara wiadomość");
        assertThat(mvc.perform(get("/api/chat/attachments/" + fileId).cookie(anna.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isEqualTo("ABC");
    }

    @Test
    void imagesGoToPrivateBucketAndOpenBySignedAddress() throws Exception {
        when(privateStorage.enabled()).thenReturn(true);
        when(privateStorage.signedUrl(anyString(), any(), isNull())).thenReturn("https://r2.example/podglad");
        when(privateStorage.signedUrl(anyString(), any(), eq("zrzut.png"))).thenReturn("https://r2.example/pobierz");
        String storeId = store();
        Account anna = account(storeId);
        String storeChat = storeChat(storeId, anna);

        String sent = mvc.perform(multipart("/api/chat/conversations/" + storeChat + "/messages")
                        .file(new MockMultipartFile("files", "zrzut.png", "image/png", png(4, 4)))
                        .cookie(anna.cookie()).with(csrf()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String imageId = JsonPath.read(sent, "$.attachments[0].id");
        String key = jdbc.queryForObject("select storage_key from chat_attachments where id = ?::uuid", String.class,
                imageId);
        assertThat(key).startsWith("chat/" + storeChat + "/").endsWith(".png");
        assertThat(jdbc.queryForObject("select content is null from chat_attachments where id = ?::uuid",
                Boolean.class, imageId)).isTrue();
        verify(privateStorage).put(eq(key), eq("image/png"), any());

        mvc.perform(get("/api/chat/attachments/" + imageId + "/view").cookie(anna.cookie()))
                .andExpect(status().isFound()).andExpect(header().string("Location", "https://r2.example/podglad"));
        mvc.perform(get("/api/chat/attachments/" + imageId).cookie(anna.cookie()))
                .andExpect(status().isFound()).andExpect(header().string("Location", "https://r2.example/pobierz"));
    }

    private String storeChat(String storeId, Account account) throws Exception {
        String list = mvc.perform(get("/api/chat/conversations").param("storeId", storeId).cookie(account.cookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return list(list, "$[?(@.kind == 'STORE')].id").getFirst().toString();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(String json, String path) {
        return (List<Object>) JsonPath.read(json, path);
    }

    private static byte[] png(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private record Account(String id, Cookie cookie) {
    }

    private Account account(String storeId) throws Exception {
        String username = "szyfr" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, ?, ?, (select id from roles where system_key = 'ACCOUNT')) returning id""", String.class,
                username, "Osoba " + username, passwordEncoder.encode("haslo-pracownika"));
        jdbc.update("insert into user_stores (user_id, store_id) values (?::uuid, ?::uuid)", userId, storeId);
        TestRanks.assign(jdbc, userId, storeId, TestRanks.defaultRank(jdbc, storeId, "EMPLOYEE"));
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
}
