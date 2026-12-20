package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.ObjectStorage;
import com.intermanage.backend.product.service.ProductPhotoStore;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/** Własne zdjęcia produktów: plik w R2, wspólne dla sklepów, a przy kodach sklepowych tylko w swoim. */
@SpringBootTest(properties = { "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela", "app.ksef.sync-enabled=false", "app.mail.inbox.host=",
        "app.offers.warm-up=false" })
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, RecordingAccountMailer.Config.class })
class OwnPhotoIntegrationTests {

    private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F' };

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProductPhotoStore store;

    @MockitoBean
    ObjectStorage storage;

    private Cookie owner;
    private String first;
    private String second;
    private final String ean = "59" + ThreadLocalRandom.current().nextLong(10_000_000_000L, 99_999_999_999L);

    @BeforeEach
    void setUp() throws Exception {
        when(storage.enabled()).thenReturn(true);
        when(storage.publicUrl(anyString())).thenAnswer(call -> "https://cdn.test/" + call.getArgument(0));
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        first = createStore();
        second = createStore();
    }

    @Test
    void photoIsSharedReplacedRemovedAndRestored() throws Exception {
        product(first, "0000000000101", ean);
        product(second, "0000000000202", ean);
        photo(first, "0000000000101").andExpect(jsonPath("$.url").value(nullValue()));

        String one = JsonPath.read(upload(first, "0000000000101", JPEG).andExpect(status().isOk())
                .andExpect(jsonPath("$.previousId").value(nullValue())).andReturn().getResponse().getContentAsString(),
                "$.id");
        verify(storage).put(startsWithProducts(), eq("image/jpeg"), any());
        photo(second, "0000000000202").andExpect(jsonPath("$.ownId").value(one))
                .andExpect(jsonPath("$.url").value(startsWith("https://cdn.test/products/")));
        assertThat(store.stored(List.of(ean)).get(ean).url()).startsWith("https://cdn.test/products/");
        assertThat(jdbc.queryForObject("select content is null from own_product_photos where id = ?::uuid",
                Boolean.class, one)).isTrue();

        String two = JsonPath.read(upload(first, "0000000000101", JPEG)
                .andExpect(jsonPath("$.previousId").value(one)).andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(delete(url(first) + "/photo/" + two).cookie(owner).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.previousId").value(two));
        photo(first, "0000000000101").andExpect(jsonPath("$.url").value(nullValue()));
        mvc.perform(post(url(first) + "/photo/" + one + "/restore").cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        photo(first, "0000000000101").andExpect(jsonPath("$.ownId").value(one));
    }

    @Test
    void storeCodePhotoStaysInItsStore() throws Exception {
        product(first, "0000000000303", "2400123000000");
        product(second, "0000000000404", "2400123000000");
        String id = JsonPath.read(upload(first, "0000000000303", JPEG).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(), "$.id");
        photo(first, "0000000000303").andExpect(jsonPath("$.ownId").value(id));
        photo(second, "0000000000404").andExpect(jsonPath("$.ownId").value(nullValue()));
        mvc.perform(delete(url(second) + "/photo/" + id).cookie(owner).with(csrf())).andExpect(status().isNotFound());
    }

    @Test
    void rejectsFilesThatAreNotPhotosAndUnknownArticles() throws Exception {
        product(first, "0000000000505", ean);
        upload(first, "0000000000505", "%PDF-1.4 to nie zdjęcie".getBytes()).andExpect(status().isBadRequest());
        upload(first, "0000000000999", JPEG).andExpect(status().isNotFound());
    }

    private static String startsWithProducts() {
        return org.mockito.ArgumentMatchers.startsWith("products/");
    }

    private ResultActions photo(String storeId, String itm8) throws Exception {
        return mvc.perform(get(url(storeId) + "/photo").param("itm8", itm8).cookie(owner)).andExpect(status().isOk());
    }

    private ResultActions upload(String storeId, String itm8, byte[] content) throws Exception {
        return mvc.perform(multipart(url(storeId) + "/" + itm8 + "/photo")
                .file(new MockMultipartFile("file", "produkt.jpg", "image/jpeg", content)).with(request -> {
                    request.setMethod("PUT");
                    return request;
                }).cookie(owner).with(csrf()));
    }

    private static String url(String storeId) {
        return "/api/stores/" + storeId + "/products";
    }

    private void product(String storeId, String itm8, String code) {
        String importId = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', now(), 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, 'PRODUKT', true, ?::uuid, ?::uuid)""", storeId, itm8, code, importId, importId);
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        return JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }
}
