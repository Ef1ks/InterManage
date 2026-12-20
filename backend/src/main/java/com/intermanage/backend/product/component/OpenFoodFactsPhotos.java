package com.intermanage.backend.product.component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.product.component.ProductPhotoLookup.Photo;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Zdjęcia z otwartej bazy Open Food Facts (licencja CC BY-SA, w aplikacji podajemy źródło). Jedno zapytanie obejmuje do
 * {@link #BATCH} kodów; serwis pozwala na 10 wyszukiwań na minutę i przy obciążeniu odpowiada 503.
 */
@Component
public class OpenFoodFactsPhotos {

    public static final int BATCH = 100;
    private static final Duration TIMEOUT = Duration.ofSeconds(40);

    private final String baseUrl;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public OpenFoodFactsPhotos(
            @Value("${app.product-photos.open-food-facts-url:https://world.openfoodfacts.org}") String baseUrl,
            JsonMapper json) {
        this.baseUrl = baseUrl;
        this.json = json;
    }

    /** Znalezione zdjęcia po kodzie z listy. Błąd serwisu to wyjątek, a nie „brak zdjęć”. */
    public Map<String, Photo> find(Collection<String> codes) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/v2/search?code="
                + String.join(",", codes) + "&fields=code,image_front_url,image_front_small_url&page_size=" + BATCH))
                .timeout(TIMEOUT).header("User-Agent", "product-photo-lookup/1.0").build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Open Food Facts: HTTP " + response.statusCode());
        }
        Map<String, Photo> byNumber = new HashMap<>();
        for (JsonNode product : json.readTree(response.body()).path("products")) {
            String url = product.path("image_front_url").asString("");
            if (!url.isBlank() && url.length() <= 500) {
                String small = product.path("image_front_small_url").asString(url);
                byNumber.put(number(product.path("code").asString("")), new Photo(null, url, small));
            }
        }
        Map<String, Photo> result = new HashMap<>();
        for (String code : codes) {
            Photo photo = byNumber.get(number(code));
            if (photo != null) {
                result.put(code, new Photo(code, photo.url(), photo.thumbnailUrl()));
            }
        }
        return result;
    }

    /** Serwis dopisuje zera z przodu po swojemu. */
    private static String number(String code) {
        return code.replaceFirst("^0+", "");
    }
}
