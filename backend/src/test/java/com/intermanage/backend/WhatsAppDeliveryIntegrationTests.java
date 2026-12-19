package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.whatsapp.component.WhatsAppClient;
import com.intermanage.backend.whatsapp.component.WhatsAppDispatcher;
import com.intermanage.backend.whatsapp.dto.WhatsAppGroup;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Przyjęta dostawa na grupę WhatsApp: opis i zdjęcia po kolei, ponowienie od części, która nie doszła, z tym samym
 * identyfikatorem wiadomości, jedna wiadomość na dostawę i nic, gdy powiadomienia są wyłączone.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        // Kolejkę rusza test, nie zadanie w tle.
        "app.whatsapp.retry-interval=PT24H"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class WhatsAppDeliveryIntegrationTests {

    private static final byte[] PHOTO = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};
    private static final byte[] DOCUMENT = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x20};
    private static final String GROUP = "120363000000000001@g.us";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    WhatsAppDispatcher dispatcher;

    @MockitoBean
    WhatsAppClient client;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.update("update stores set test_mode = true where id = ?::uuid", storeId);
        when(client.configured()).thenReturn(true);
        when(client.session(any())).thenReturn(new WhatsAppClient.Session("CONNECTED", null, "48123456789", "Sklep",
                null));
        when(client.groups(any())).thenReturn(List.of(new WhatsAppGroup(GROUP, "Dostawy")));
    }

    @Test
    void sendsDescriptionAndPhotosAndResumesAfterError() throws Exception {
        enable();
        doThrow(new WhatsAppClient.WhatsAppException(504, "WhatsApp nie potwierdził wiadomości")).when(client)
                .sendImage(any(), anyString(), anyString(), any(), anyInt());
        String id = submit();
        dispatch();

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(client, times(1)).sendText(eq(UUID.fromString(storeId)), eq(GROUP), anyString(), text.capture());
        assertThat(text.getValue()).startsWith("*Dostawa przyjęta: Hurtownia Owoc*\nDokument: WZ 12/2026 z 07.12.2026\n")
                .contains("⚠️ Niezgodność: Brak 2 skrzynek\nDostawca wystawi korektę.")
                .contains("⚠️ Chłodzone: 9,3 °C (poza normą)").contains("\nMrożone: -20,0 °C\n")
                .contains("\nPrzyjęcie: ");
        assertThat(message(id)).containsEntry("parts_sent", 1).containsEntry("attempts", 1)
                .containsEntry("last_error", "WhatsApp nie potwierdził wiadomości").containsEntry("sent_at", null);
        mvc.perform(get(path("")).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.waiting").value(1))
                .andExpect(jsonPath("$.lastError").value("WhatsApp nie potwierdził wiadomości"));

        doNothing().when(client).sendImage(any(), anyString(), anyString(), any(), anyInt());
        makeDue(id);
        dispatch();

        // Opis nie idzie drugi raz, a nieudane zdjęcie ma przy ponowieniu ten sam identyfikator.
        verify(client, times(1)).sendText(any(), anyString(), anyString(), anyString());
        ArgumentCaptor<String> ids = ArgumentCaptor.forClass(String.class);
        verify(client, times(3)).sendImage(any(), eq(GROUP), ids.capture(), eq(PHOTO), anyInt());
        verify(client, never()).sendImage(any(), anyString(), anyString(), eq(DOCUMENT), anyInt());
        assertThat(ids.getAllValues().get(0)).isEqualTo(ids.getAllValues().get(1)).matches("3EB0[0-9A-F]{18}")
                .isNotEqualTo(ids.getAllValues().get(2));
        assertThat(message(id)).containsEntry("parts_sent", 3).containsEntry("last_error", null);
        assertThat(message(id).get("sent_at")).isNotNull();
    }

    @Test
    void cancelledDeliveryAndDisabledStoreSendNothing() throws Exception {
        submit();
        dispatch();
        assertThat(jdbc.queryForObject("select count(*) from whatsapp_delivery_messages where store_id = ?::uuid",
                Integer.class, storeId)).isZero();

        enable();
        doThrow(new WhatsAppClient.WhatsAppException(409, "WhatsApp nie jest połączony")).when(client)
                .sendText(any(), anyString(), anyString(), anyString());
        String id = submit();
        dispatch();
        mvc.perform(post("/api/stores/" + storeId + "/deliveries/" + id + "/cancel").cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        makeDue(id);
        dispatch();
        verify(client, times(1)).sendText(any(), anyString(), anyString(), anyString());
        verify(client, never()).sendImage(any(), anyString(), anyString(), any(), anyInt());
        assertThat(message(id)).containsEntry("last_error", "Dostawa anulowana przed wysyłką");
    }

    @Test
    void settingsNeedGroupOfConnectedAccount() throws Exception {
        save("{\"enabled\":true}", 400);
        save("{\"groupId\":\"999@g.us\",\"enabled\":true}", 400);
        enable();
        mvc.perform(get(path("")).cookie(owner)).andExpect(jsonPath("$.groupName").value("Dostawy"))
                .andExpect(jsonPath("$.state").value("CONNECTED")).andExpect(jsonPath("$.enabled").value(true));
        when(client.disconnect(any())).thenReturn(new WhatsAppClient.Session("DISCONNECTED", null, null, null, null));
        mvc.perform(post(path("/disconnect")).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.groupId").isEmpty());

        when(client.configured()).thenReturn(false);
        mvc.perform(get(path("")).cookie(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false)).andExpect(jsonPath("$.state").isEmpty());
    }

    /** Wysyłka z wątku po zgłoszeniu może jeszcze trwać; wtedy to ona sprawdza kolejkę jeszcze raz. */
    private void dispatch() throws InterruptedException {
        dispatcher.sendDue();
        for (int i = 0; i < 200 && jdbc.queryForObject("""
                select count(*) from whatsapp_delivery_messages
                where sent_at is null and failed_at is null and next_attempt_at <= now()""", Integer.class) > 0; i++) {
            Thread.sleep(25);
        }
    }

    /** Minuta zapasu: zegar kontenera bazy bywa o ułamek sekundy przed zegarem testu. */
    private void makeDue(String deliveryId) {
        jdbc.update("""
                update whatsapp_delivery_messages set next_attempt_at = now() - interval '1 minute'
                where delivery_id = ?::uuid""", deliveryId);
    }

    private void enable() throws Exception {
        save("{\"groupId\":\"" + GROUP + "\",\"enabled\":true}", 200);
    }

    private void save(String body, int expected) throws Exception {
        mvc.perform(put(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected));
    }

    /** Dostawa ze zdjęciem dokumentu (nie idzie na grupę) i dwoma palety, wysłana dwa razy (ponowienie z kolejki telefonu). */
    private String submit() throws Exception {
        String id = UUID.randomUUID().toString();
        String body = """
                {"id":"%s","kind":"DOCUMENT","supplierName":"Hurtownia Owoc","documentNumber":"WZ 12/2026",
                 "documentDate":"2026-12-07","quantitiesMatch":false,"discrepancyNote":"Brak 2 skrzynek",
                 "discrepancyResolution":"CORRECTION","chilledTemperature":9.3,"frozenTemperature":-20,
                 "photoIds":["%s","%s","%s"]}""".formatted(id, photo("DOCUMENT", DOCUMENT), photo("PALLET", PHOTO),
                photo("PALLET", PHOTO));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/stores/" + storeId + "/deliveries").cookie(owner).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        }
        return id;
    }

    private String photo(String kind, byte[] content) throws Exception {
        return JsonPath.read(mvc.perform(multipart("/api/stores/" + storeId + "/deliveries/photos")
                        .file(new MockMultipartFile("file", "paleta.jpg", "image/jpeg", content)).param("kind", kind)
                        .cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.photoId");
    }

    private Map<String, Object> message(String deliveryId) {
        return jdbc.queryForMap("select * from whatsapp_delivery_messages where delivery_id = ?::uuid", deliveryId);
    }

    private String path(String suffix) {
        return "/api/stores/" + storeId + "/deliveries/whatsapp" + suffix;
    }
}
