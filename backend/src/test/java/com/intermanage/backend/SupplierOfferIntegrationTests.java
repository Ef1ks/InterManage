package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.Date;
import java.util.List;
import java.util.Properties;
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

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.mail.service.InboundMailService;
import com.intermanage.backend.offer.component.SupplierOfferMailHandler;
import com.jayway.jsonpath.JsonPath;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.servlet.http.Cookie;

/**
 * Oferta hurtowni z maila: tylko od hurtowni z listy, załącznik .txt w kodowaniu DOS staje się ofertą raz (po
 * Message-ID), pozycje łączą się z kartoteką sklepu po EAN-ie, mail od nieznanego nadawcy czeka i wczytuje się po
 * dopisaniu hurtowni, a dostęp wymaga SUPPLIER_OFFERS.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.mail.inbox.host=",
        // Test czekania na dzisiejszą ofertę nie może zależeć od godziny uruchomienia.
        "app.offers.check-from=00:00"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class SupplierOfferIntegrationTests {

    private static final String MAILBOX = "oferty@test.pl";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    InboundMailService inbound;

    @Autowired
    SupplierOfferMailHandler offerHandler;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        storeId = createStore();
    }

    @Test
    void offerFromMailAttachmentMatchesCatalogOnce() throws Exception {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, purchase_price, sale_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, '0000061462142', '5900398023634', 'WODKA OGINSKI 0,5L', 25.49, 39.99, true,
                    ?::uuid, ?::uuid)""", storeId, productImport, productImport);

        String domain = "hurt" + UUID.randomUUID().toString().substring(0, 8) + ".pl";
        String from = "handlowiec@" + domain;
        String messageId = "<" + UUID.randomUUID() + "@" + domain + ">";
        byte[] raw = mail(messageId, from, "oferta.txt",
                OfferTxtParserTests.SAMPLE.getBytes(Charset.forName("IBM852")));

        // Nadawcy nie ma na liście: mail czeka i widać go wśród nieznanych nadawców z plikiem .txt.
        assertThat(inbound.receive(MAILBOX, messageId, raw)).isNull();
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inboxConfigured").value(false))
                .andExpect(jsonPath("$.unknownSenders[?(@.address == '" + from + "')].mails").value(1));

        // Dopisanie domeny hurtowni wczytuje mail, który już przyszedł.
        mvc.perform(post(url("/senders")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\" @" + domain.toUpperCase() + " \",\"name\":\"Hurtownia Test\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.address").value("@" + domain))
                .andExpect(jsonPath("$.receivedToday").value(true));
        mvc.perform(post(url("/senders")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"@" + domain + "\",\"name\":\"Drugi raz\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post(url("/senders")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"hurtownia\",\"name\":\"Bez adresu\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.address").exists());

        // Ten sam mail drugi raz (kolejne sprawdzenie skrzynki) niczego nie dopisuje.
        assertThat(inbound.receive(MAILBOX, messageId, raw)).isNull();
        assertThat(jdbc.queryForObject("""
                select count(*) from supplier_offers o join inbound_mails m on m.id = o.mail_id
                where m.message_id = ?""", Integer.class, messageId)).isEqualTo(1);

        String list = mvc.perform(get(url("")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unknownSenders[?(@.address == '" + from + "')]", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        String senderId = jdbc.queryForObject("select id::text from offer_senders where address = ?", String.class,
                "@" + domain);
        assertThat((List<?>) JsonPath.read(list, "$.offers[?(@.senderId == '" + senderId + "')]")).hasSize(1);

        // Kolejna oferta od innego adresu tej domeny też jest jej i nie wgrywa towarów drugi raz.
        String second = "<" + UUID.randomUUID() + "@" + domain + ">";
        assertThat(inbound.receive(MAILBOX, second, mail(second, "biuro@" + domain, "oferta2.txt",
                OfferTxtParserTests.SAMPLE.getBytes(Charset.forName("IBM852"))))).isEqualTo("OFFER");
        assertThat(jdbc.queryForObject("select count(*) from offer_products where sender_id = ?::uuid", Integer.class,
                senderId)).isEqualTo(5);

        mvc.perform(get(url("/items")).param("senders", senderId).param("sort", "NAME").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items[0].name").value("BIS BB Wódka Ogiński Vodka 0.5L 40% - Stock"))
                .andExpect(jsonPath("$.items[0].offers[0].supplierCode").value("52716"))
                .andExpect(jsonPath("$.items[0].offers[0].netPrice").value(26.99))
                .andExpect(jsonPath("$.items[0].article.itm8").value("0000061462142"))
                .andExpect(jsonPath("$.items[0].reference.price").value(25.49))
                .andExpect(jsonPath("$.items[1].article").value(nullValue()));
        // Słowa bez polskich znaków i EAN.
        mvc.perform(get(url("/items")).param("senders", senderId).param("query", "wodka oginski").cookie(owner))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(url("/items")).param("senders", senderId).param("query", "5901861002453").cookie(owner))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].deposit").value(true));
    }

    @Test
    void mailWithoutOfferStaysWithoutModule() throws Exception {
        String messageId = "<" + UUID.randomUUID() + "@hurtownia.pl>";
        byte[] raw = mail(messageId, "handlowiec@hurtownia.pl", "regulamin.txt",
                "Regulamin promocji".getBytes(Charset.forName("IBM852")));
        assertThat(inbound.receive(MAILBOX, messageId, raw)).isNull();
        assertThat(jdbc.queryForObject("select handler is null and processed_at is not null from inbound_mails "
                + "where message_id = ?", Boolean.class, messageId)).isTrue();
    }

    @Test
    void offersNeedTheirPermissionAndFetchNeedsInbox() throws Exception {
        Cookie stranger = employee("{\"SALES\":\"EDIT\"}");
        mvc.perform(get(url("")).cookie(stranger)).andExpect(status().isForbidden());

        Cookie viewer = employee("{\"SUPPLIER_OFFERS\":\"VIEW\"}");
        mvc.perform(get(url("")).cookie(viewer)).andExpect(status().isOk());
        mvc.perform(post(url("/fetch")).cookie(viewer).with(csrf())).andExpect(status().isForbidden());

        // Bez ustawionej skrzynki przycisk mówi, co jest nie tak, zamiast łączyć się z niczym.
        mvc.perform(post(url("/fetch")).cookie(owner).with(csrf())).andExpect(status().isConflict());
    }

    @Test
    void senderListWaitsUntilTodaysOfferAndDeletesWithRestore() throws Exception {
        String domain = "czek" + UUID.randomUUID().toString().substring(0, 8) + ".pl";
        String json = mvc.perform(post(url("/senders")).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"oferty@" + domain + "\",\"name\":\"Czekająca\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.receivedToday").value(false))
                .andReturn().getResponse().getContentAsString();
        String senderId = JsonPath.read(json, "$.id");
        // Hurtownia bez dzisiejszej oferty: zadanie w tle sprawdza skrzynkę.
        assertThat(offerHandler.waiting()).isTrue();

        mvc.perform(delete(url("/senders/" + senderId)).cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select deleted_at is not null from offer_senders where id = ?::uuid",
                Boolean.class, senderId)).isTrue();
        mvc.perform(post(url("/senders/" + senderId + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Czekająca"));
    }

    private static byte[] mail(String messageId, String from, String fileName, byte[] attachment) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties())) {
            @Override
            protected void updateMessageID() throws jakarta.mail.MessagingException {
                setHeader("Message-ID", messageId);
            }
        };
        message.setFrom(new InternetAddress(from, "Hurtownia"));
        message.setSubject("Oferta na dziś", "UTF-8");
        message.setSentDate(new Date());
        MimeBodyPart text = new MimeBodyPart();
        text.setText("W załączniku oferta.", "UTF-8");
        MimeBodyPart file = new MimeBodyPart();
        file.setDataHandler(new jakarta.activation.DataHandler(
                new jakarta.mail.util.ByteArrayDataSource(attachment, "text/plain")));
        file.setFileName(fileName);
        file.setHeader("Content-Transfer-Encoding", "base64");
        MimeMultipart multipart = new MimeMultipart();
        multipart.addBodyPart(text);
        multipart.addBodyPart(file);
        message.setContent(multipart);
        message.saveChanges();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        return out.toByteArray();
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/supplier-offers" + path;
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private Cookie employee(String permissions) throws Exception {
        String roleId = TestRanks.role(jdbc, permissions);
        String username = "of" + UUID.randomUUID().toString().substring(0, 8);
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
