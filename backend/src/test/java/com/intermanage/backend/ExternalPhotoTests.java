package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.intermanage.backend.product.component.OpenFoodFactsPhotos;
import com.intermanage.backend.product.entity.ExternalPhotoSource;
import com.intermanage.backend.product.repository.ExternalProductPhotoRepository;
import com.intermanage.backend.product.service.ExternalPhotoService;
import com.intermanage.backend.product.service.ProductPhotoStore;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/** Zdjęcia z Open Food Facts na lokalnym serwerze HTTP, z zapisem w prawdziwej bazie. */
@SpringBootTest(properties = { "app.ksef.sync-enabled=false", "app.mail.inbox.host=", "app.offers.warm-up=false" })
@Import({ TestcontainersConfiguration.class, RecordingAccountMailer.Config.class })
class ExternalPhotoTests {

    private static final String PORTAL = "5900000000011";
    private static final String BOTH = "5900000000028";
    private static final String ONLY_OFF = "0012345678905";
    private static final String NOWHERE = "5900000000042";
    private static final String STORE_CODE = "2400010000000";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ExternalProductPhotoRepository photos;

    @Autowired
    ProductPhotoStore store;

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final Map<String, String> responses = new ConcurrentHashMap<>();
    private final Map<String, Integer> statuses = new ConcurrentHashMap<>();
    private HttpServer server;
    private ExternalPhotoService service;

    @BeforeEach
    void setUp() throws IOException {
        jdbc.update("delete from external_product_photos");
        jdbc.update("delete from product_photos");
        for (String code : List.of(PORTAL, BOTH, ONLY_OFF, NOWHERE, STORE_CODE)) {
            jdbc.update("insert into product_photos (code, url, checked_at) values (?, ?, now())", code,
                    code.equals(PORTAL) ? "https://portal/1.jpg" : null);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String uri = exchange.getRequestURI().toString();
            requests.add(uri);
            String key = responses.keySet().stream().filter(uri::contains).findFirst().orElse("");
            byte[] body = responses.getOrDefault(key, "{\"products\":[]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statuses.getOrDefault(key, 200), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        JsonMapper json = JsonMapper.builder().build();
        service = new ExternalPhotoService(false, photos, new OpenFoodFactsPhotos(base, json));
        responses.put("/api/v2/search", """
                {"products":[
                  {"code":"5900000000028","image_front_url":"https://off/b.400.jpg","image_front_small_url":"https://off/b.200.jpg"},
                  {"code":"012345678905","image_front_url":"https://off/o.400.jpg","image_front_small_url":"https://off/o.200.jpg"}]}""");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void openFoodFactsFillsOnlyWhatPortalDoesNotHave() {
        assertThat(service.fillOpenFoodFacts()).isTrue();

        assertThat(requests).singleElement().asString().contains(BOTH, ONLY_OFF, NOWHERE)
                .doesNotContain(PORTAL, STORE_CODE);
        Map<String, ProductPhotoStore.StoredPhoto> stored = store
                .stored(List.of(PORTAL, BOTH, ONLY_OFF, NOWHERE));
        assertThat(stored.get(PORTAL).url()).isEqualTo("https://portal/1.jpg");
        assertThat(stored.get(PORTAL).source()).isNull();
        assertThat(stored.get(ONLY_OFF).thumbnailUrl()).isEqualTo("https://off/o.200.jpg");
        assertThat(stored.get(ONLY_OFF).source()).isEqualTo(ExternalPhotoSource.OPEN_FOOD_FACTS);
        assertThat(stored.get(NOWHERE).checked()).isTrue();
        assertThat(stored.get(NOWHERE).url()).isNull();

        // Sprawdzone kody, także te bez zdjęcia, nie są od razu pytane ponownie.
        service.fillOpenFoodFacts();
        assertThat(requests).hasSize(1);
    }

    @Test
    void failedSourceIsNotSavedAsMissingPhoto() {
        statuses.put("/api/v2/search", 503);
        assertThat(service.fillOpenFoodFacts()).isFalse();
        assertThat(photos.count()).isZero();
    }
}
