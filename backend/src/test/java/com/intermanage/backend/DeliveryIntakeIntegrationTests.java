package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.intake.component.DeliveryDocumentReader;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Przyjęcie dostaw: tylko sklep w trybie testowym, odczyt dostawcy po NIP-ie, ponowiona wysyłka bez duplikatu,
 * rozbieżność z wyborem korekty, potwierdzenie przez inną osobę, anulowanie z przywróceniem i rejestr temperatur.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class DeliveryIntakeIntegrationTests {

    private static final byte[] PHOTO = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @MockitoBean
    DeliveryDocumentReader reader;

    private Cookie owner;
    private String storeId;
    private String storeNumber;
    private String supplierId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        storeNumber = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber + "\",\"name\":\"Sklep dostaw\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        storeId = JsonPath.read(json, "$.id");
        supplierId = jdbc.queryForObject("""
                insert into suppliers (id, store_id, code, name, nip, created_at, updated_at)
                values (gen_random_uuid(), ?::uuid, '777', 'Hurtownia Owoc', '5260250274', now(), now())
                returning id""", String.class, storeId);
        when(reader.available()).thenReturn(true);
    }

    @Test
    void storeOutsideTestModeRefusesDeliveries() throws Exception {
        mvc.perform(get(path("")).cookie(owner)).andExpect(status().isConflict());
    }

    @Test
    void documentPhotoFindsSupplierByNipAndSubmitIsIdempotent() throws Exception {
        testMode();
        when(reader.read(any(), anyString())).thenReturn(new DeliveryDocumentReader.Reading("5260250274",
                "HURTOWNIA OWOC SP. Z O.O.", "WZ 12/2026", LocalDate.of(2026, 12, 7), 90));
        String scan = mvc.perform(multipart(path("/scan")).file(new MockMultipartFile("file", "wz.jpg",
                        "image/jpeg", PHOTO)).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supplier.id").value(supplierId))
                .andExpect(jsonPath("$.documentNumber").value("WZ 12/2026"))
                .andExpect(jsonPath("$.readFailed").value(false))
                .andExpect(jsonPath("$.rotation").value(90))
                .andReturn().getResponse().getContentAsString();
        String documentPhoto = JsonPath.read(scan, "$.photoId");
        String pallet = JsonPath.read(mvc.perform(multipart(path("/photos")).file(new MockMultipartFile("file",
                        "paleta.jpg", "image/jpeg", PHOTO)).param("kind", "PALLET").cookie(owner).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.photoId");

        String id = UUID.randomUUID().toString();
        String body = """
                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","supplierRecognized":true,
                 "documentNumber":"WZ 12/2026","quantitiesMatch":false,"discrepancyNote":"Brak 2 skrzynek jabłek",
                 "discrepancyResolution":"CORRECTION","chilledTemperature":9.25,"photoIds":["%s","%s"],
                 "photoRotations":{"%s":-90}}"""
                .formatted(id, supplierId, documentPhoto, pallet, pallet);
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("NEW"))
                    .andExpect(jsonPath("$.supplier.name").value("Hurtownia Owoc"))
                    .andExpect(jsonPath("$.discrepancyResolution").value("CORRECTION"))
                    .andExpect(jsonPath("$.chilledTemperature").value(9.3))
                    .andExpect(jsonPath("$.temperatureAlert").value(true))
                    .andExpect(jsonPath("$.photos.length()").value(2))
                    // Dokument: obrót z odczytu AI, paleta: obrót z telefonu.
                    .andExpect(jsonPath("$.photos[0].rotation").value(90))
                    .andExpect(jsonPath("$.photos[1].rotation").value(270));
        }
        assertThat(jdbc.queryForObject("select count(*) from deliveries where store_id = ?::uuid", Integer.class,
                storeId)).isEqualTo(1);
        mvc.perform(get(path("/photos/" + pallet)).cookie(owner)).andExpect(status().isOk());
        mvc.perform(get(path("/temperatures")).param("from", LocalDate.now().minusDays(1).toString())
                        .param("to", LocalDate.now().plusDays(1).toString()).cookie(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get(path("/temperatures/pdf")).param("from", LocalDate.now().minusDays(1).toString())
                        .param("to", LocalDate.now().plusDays(1).toString()).cookie(owner))
                .andExpect(status().isOk());
    }

    @Test
    void severalPhotosOfOneKindAndRotationFromComputer() throws Exception {
        testMode();
        Cookie viewer = employee("{\"DELIVERY_INTAKE\":\"VIEW\"}");
        String first = palletPhoto(owner, "DOCUMENT");
        String second = palletPhoto(owner, "DOCUMENT");
        String pallet = palletPhoto(owner);
        String id = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","photoIds":["%s","%s","%s","%s"]}"""
                .formatted(id, supplierId, first, second, pallet, palletPhoto(owner)));

        mvc.perform(put(path("/photos/" + second + "/rotation")).cookie(viewer).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rotation\":180}"))
                .andExpect(status().isNoContent());
        mvc.perform(put(path("/photos/" + second + "/rotation")).cookie(viewer).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rotation\":45}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path("/" + id)).cookie(viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.photos.length()").value(4))
                .andExpect(jsonPath("$.photos[?(@.kind == 'DOCUMENT')].rotation",
                        org.hamcrest.Matchers.contains(0, 180)));
    }

    @Test
    void discrepancyNeedsResolution() throws Exception {
        testMode();
        String pallet = palletPhoto(owner);
        mvc.perform(post(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","kind":"DOCUMENT","supplierName":"Nowy dostawca","quantitiesMatch":false,
                                 "discrepancyNote":"Brak kartonu","photoIds":["%s"]}"""
                                .formatted(UUID.randomUUID(), pallet)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.discrepancyResolution").exists());
    }

    @Test
    void anotherPersonConfirmsAndCancelCanBeUndone() throws Exception {
        testMode();
        Cookie warehouse = employee("{\"DELIVERY_INTAKE\":\"EDIT\"}");
        Cookie second = employee("{\"DELIVERY_INTAKE\":\"EDIT\"}");
        String id = UUID.randomUUID().toString();
        mvc.perform(post(path("")).cookie(warehouse).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","kind":"COURIER","description":"Etykiety do drukarki","quantitiesMatch":true,
                                 "photoIds":["%s"]}""".formatted(id, palletPhoto(warehouse, "PARCEL"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canConfirm").value(false));
        mvc.perform(post(path("/" + id + "/confirm")).cookie(warehouse).with(csrf()))
                .andExpect(status().isConflict());

        mvc.perform(post(path("/" + id + "/cancel")).cookie(second).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post(path("/" + id + "/confirm")).cookie(second).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(post(path("/" + id + "/restore")).cookie(second).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NEW"));
        mvc.perform(post(path("/" + id + "/confirm")).cookie(second).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedBy").value("Pracownik"));
    }

    @Test
    void viewCannotConfirm() throws Exception {
        testMode();
        Cookie viewer = employee("{\"DELIVERY_INTAKE\":\"VIEW\"}");
        String id = UUID.randomUUID().toString();
        mvc.perform(post(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","quantitiesMatch":true,
                                 "photoIds":["%s"]}""".formatted(id, supplierId, palletPhoto(owner))))
                .andExpect(status().isOk());
        mvc.perform(get(path("")).cookie(viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(post(path("/" + id + "/confirm")).cookie(viewer).with(csrf()))
                .andExpect(status().isForbidden());
    }

    /** Strona listy: zakładka, wyszukiwarka, rodzaj, rozbieżność, liczniki zakładek i doczytywanie po 20. */
    @Test
    void pageFiltersAndCountsTabs() throws Exception {
        testMode();
        for (int i = 0; i < 21; i++) {
            submit("""
                    {"id":"%s","kind":"DOCUMENT","supplierId":"%s","documentNumber":"WZ %d/2026","quantitiesMatch":true,
                     "photoIds":["%s"]}""".formatted(UUID.randomUUID(), supplierId, i, palletPhoto(owner)));
        }
        String courier = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"COURIER","description":"Etykiety do drukarki","quantitiesMatch":false,
                 "discrepancyNote":"Brak rolki","discrepancyResolution":"CORRECTION","photoIds":["%s"]}"""
                .formatted(courier, palletPhoto(owner, "PARCEL")));
        mvc.perform(post(path("/" + courier + "/cancel")).cookie(owner).with(csrf())).andExpect(status().isOk());

        mvc.perform(get(path("/page")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveries.length()").value(20))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.counts.newCount").value(21))
                .andExpect(jsonPath("$.counts.cancelled").value(1));
        mvc.perform(get(path("/page")).param("page", "1").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(false));
        mvc.perform(get(path("/page")).param("query", "wz 17/").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(1))
                .andExpect(jsonPath("$.deliveries[0].documentNumber").value("WZ 17/2026"));
        mvc.perform(get(path("/page")).param("query", "owoc").cookie(owner))
                .andExpect(jsonPath("$.counts.newCount").value(21))
                .andExpect(jsonPath("$.counts.cancelled").value(0));
        mvc.perform(get(path("/page")).param("view", "CANCELLED").param("kind", "COURIER")
                        .param("discrepancy", "true").param("query", "rolki").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(1))
                .andExpect(jsonPath("$.deliveries[0].id").value(courier));
        mvc.perform(get(path("/page")).param("from", LocalDate.now().plusDays(1).toString()).cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(0));
        mvc.perform(get(path("/page")).param("view", "ALL").cookie(owner)).andExpect(status().isBadRequest());
    }

    /**
     * Ten sam dokument zgłoszony dwa razy (Specjał F6826C/21303 na produkcji): zgłoszenie bez faktury ma etap
     * DUPLICATE i wskazuje tamtą dostawę, która ma już wprowadzanie.
     */
    @Test
    void sameDocumentReportedTwiceIsDuplicate() throws Exception {
        testMode();
        String first = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"DOCUMENT","supplierName":"SPECJAL","documentNumber":"F6826C/21303",
                 "quantitiesMatch":true,"photoIds":["%s"]}""".formatted(first, palletPhoto(owner)));
        String second = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","documentNumber":"f6826c 21303",
                 "quantitiesMatch":true,"photoIds":["%s"]}""".formatted(second, supplierId, palletPhoto(owner)));
        String other = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","documentNumber":"F6826C/21304",
                 "quantitiesMatch":true,"photoIds":["%s"]}""".formatted(other, supplierId, palletPhoto(owner)));
        for (String id : new String[] {first, second, other}) {
            mvc.perform(post(path("/" + id + "/confirm")).cookie(owner).with(csrf())).andExpect(status().isOk());
        }
        mvc.perform(get(path("/" + second)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("DUPLICATE"))
                .andExpect(jsonPath("$.progress.duplicate.id").value(first));
        jdbc.update("update deliveries set entry_state = 'ENTERED' where id = ?::uuid", second);

        mvc.perform(get(path("/" + first)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("DUPLICATE"))
                .andExpect(jsonPath("$.progress.duplicate.id").value(second))
                .andExpect(jsonPath("$.progress.duplicate.entered").value(true));
        mvc.perform(get(path("/" + other)).cookie(owner))
                .andExpect(jsonPath("$.progress.stage").value("WAITING_INVOICE"))
                .andExpect(jsonPath("$.progress.duplicate").doesNotExist());
        mvc.perform(get(path("/page")).param("view", "OPEN").param("stage", "WAITING_INVOICE").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(2))
                .andExpect(jsonPath("$.counts.entered").value(1));
    }

    /** Kosztowa z telefonu trafia od razu do swojej zakładki, bez faktury i wprowadzania; po przeniesieniu wraca. */
    @Test
    void categoryKeepsDeliveryOutOfEntry() throws Exception {
        testMode();
        String cost = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"DOCUMENT","category":"COST","supplierId":"%s","documentNumber":"WZ 1/2026",
                 "photoIds":["%s"]}""".formatted(cost, supplierId, palletPhoto(owner)));
        String standard = UUID.randomUUID().toString();
        submit("""
                {"id":"%s","kind":"DOCUMENT","supplierId":"%s","documentNumber":"WZ 2/2026","photoIds":["%s"]}"""
                .formatted(standard, supplierId, palletPhoto(owner)));
        mvc.perform(get(path("/" + standard)).cookie(owner)).andExpect(jsonPath("$.category").value("STANDARD"));
        mvc.perform(get(path("/page")).param("view", "COST").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(1))
                .andExpect(jsonPath("$.deliveries[0].id").value(cost))
                .andExpect(jsonPath("$.deliveries[0].category").value("COST"))
                .andExpect(jsonPath("$.counts.newCount").value(1))
                .andExpect(jsonPath("$.counts.cost").value(1));

        mvc.perform(post(path("/" + cost + "/confirm")).cookie(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(get(path("/page")).param("view", "OPEN").cookie(owner))
                .andExpect(jsonPath("$.deliveries.length()").value(0));
        mvc.perform(post(path("/" + cost + "/entry/preview")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());

        category(owner, cost, "STANDARD").andExpect(status().isOk());
        mvc.perform(get(path("/page")).param("view", "OPEN").cookie(owner))
                .andExpect(jsonPath("$.deliveries[0].id").value(cost))
                .andExpect(jsonPath("$.counts.cost").value(0));

        // Podgląd znika przy przeniesieniu, a dostawy w trakcie zapisu i wprowadzonej nie da się przenieść.
        jdbc.update("update deliveries set entry_state = 'PREVIEW' where id = ?::uuid", cost);
        category(owner, cost, "FREE").andExpect(status().isOk()).andExpect(jsonPath("$.category").value("FREE"));
        assertThat(jdbc.queryForObject("select entry_state from deliveries where id = ?::uuid", String.class, cost))
                .isNull();
        category(owner, cost, "STANDARD").andExpect(status().isOk());
        for (String state : new String[] {"SAVING", "ENTERED"}) {
            jdbc.update("update deliveries set entry_state = ? where id = ?::uuid", state, cost);
            category(owner, cost, "BASE").andExpect(status().isConflict());
        }

        category(employee("{\"DELIVERY_INTAKE\":\"VIEW\"}"), standard, "BASE").andExpect(status().isForbidden());
    }

    private org.springframework.test.web.servlet.ResultActions category(Cookie cookie, String id, String category)
            throws Exception {
        return mvc.perform(put(path("/" + id + "/category")).cookie(cookie).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"category\":\"" + category + "\"}"));
    }

    private void submit(String body) throws Exception {
        mvc.perform(post(path("")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private void testMode() throws Exception {
        mvc.perform(put("/api/settings/stores/" + storeId).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + storeNumber + "\",\"name\":\"Sklep dostaw\",\"active\":true,"
                                + "\"testMode\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.testMode").value(true));
    }

    private String palletPhoto(Cookie cookie) throws Exception {
        return palletPhoto(cookie, "PALLET");
    }

    private String palletPhoto(Cookie cookie, String kind) throws Exception {
        return JsonPath.read(mvc.perform(multipart(path("/photos")).file(new MockMultipartFile("file", "p.jpg",
                        "image/jpeg", PHOTO)).param("kind", kind).cookie(cookie).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.photoId");
    }

    private String path(String rest) {
        return "/api/stores/" + storeId + "/deliveries" + rest;
    }

    private Cookie employee(String permissions) throws Exception {
        String roleId = TestRanks.role(jdbc, permissions);
        String username = "dp" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        return login(username, "haslo-pracownika");
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
