package com.intermanage.backend.chat.component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.chat.dto.ChatDtos;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wyszukiwarka GIF-ów z GIPHY ({@code /search}, bez zapytania {@code /trending}) i pobranie wybranego GIF-a. Klucz
 * zostaje na serwerze, a do GIPHY idzie tylko wpisane słowo (bez danych osoby i sklepu). Wyniki czekają 10 min
 * w pamięci, bo klucz ma limit zapytań na godzinę, a te same słowa (np. „brawo”) wpisuje wiele osób.
 */
@Component
public class GiphyClient {

    /** Usługa niedostępna: brak klucza, odrzucony klucz, limit, błąd sieci. Komunikat idzie do użytkownika. */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }

    /** GIF do dołączenia do wiadomości. */
    public record GifFile(String fileName, byte[] content) {
    }

    public static final int PAGE_SIZE = 24;
    /** Największy GIF, jaki pobieramy (wiadomość ma limit 10 MB, a łącze sklepu ok. 200 kB/s). */
    static final long MAX_GIF_BYTES = 4L * 1024 * 1024;
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    private static final int CACHE_SIZE = 300;
    /**
     * Kolejność wersji GIF-a do wysłania: oryginalny rozmiar, a gdy przekracza limit, kolejne zmniejszone przez GIPHY
     * (dymek i tak pokazuje go w swoich granicach).
     */
    static final List<String> RENDITIONS = List.of("original", "downsized_large", "downsized_medium", "downsized",
            "fixed_height", "fixed_height_small", "fixed_width_small");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9]{1,64}");
    private static final Logger log = LoggerFactory.getLogger(GiphyClient.class);

    private record Cached(ChatDtos.GifPage page, Instant until) {
    }

    private final HttpClient http;
    private final JsonMapper json;
    private final String url;
    private final String apiKey;
    private final Duration timeout;
    private final Map<String, Cached> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    public GiphyClient(JsonMapper json, @Value("${app.chat.giphy.url}") String url,
            @Value("${app.chat.giphy.api-key:}") String apiKey, @Value("${app.chat.giphy.timeout}") Duration timeout) {
        this.json = json;
        this.url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    /** Strona wyników: bez zapytania popularne GIF-y. */
    public ChatDtos.GifPage search(String query, int offset) {
        if (!configured()) {
            return new ChatDtos.GifPage(false, List.of(), null);
        }
        String text = query == null ? "" : query.strip().replaceAll("\\s+", " ");
        if (text.length() > 50) {
            text = text.substring(0, 50);
        }
        int from = Math.max(0, Math.min(offset, 4900));
        String key = text.toLowerCase() + "|" + from;
        synchronized (cache) {
            Cached cached = cache.get(key);
            if (cached != null && cached.until().isAfter(Instant.now())) {
                return cached.page();
            }
        }
        String address = text.isEmpty()
                ? url + "/trending?api_key=" + encode(apiKey) + "&limit=" + PAGE_SIZE + "&offset=" + from
                        + "&rating=g&bundle=messaging_non_clips"
                : url + "/search?api_key=" + encode(apiKey) + "&q=" + encode(text) + "&limit=" + PAGE_SIZE
                        + "&offset=" + from + "&rating=g&lang=pl&bundle=messaging_non_clips";
        JsonNode body = getJson(address);
        List<ChatDtos.Gif> items = new ArrayList<>();
        for (JsonNode gif : body.path("data")) {
            JsonNode preview = gif.path("images").path("fixed_width_small");
            if (preview.isMissingNode() || preview.path("url").asString("").isBlank()) {
                preview = gif.path("images").path("fixed_width");
            }
            String previewGifUrl = preview.path("url").asString("");
            String previewUrl = preview.path("webp").asString("");
            if (previewUrl.isBlank()) {
                previewUrl = previewGifUrl;
            }
            String id = gif.path("id").asString("");
            if (previewGifUrl.isBlank() || !ID.matcher(id).matches() || !giphyMedia(previewUrl)
                    || !giphyMedia(previewGifUrl)) {
                continue;
            }
            items.add(new ChatDtos.Gif(id, gif.path("title").asString(""), previewUrl, previewGifUrl,
                    number(preview.path("width")), number(preview.path("height"))));
        }
        JsonNode pagination = body.path("pagination");
        int total = number(pagination.path("total_count"));
        int count = number(pagination.path("count"));
        int next = from + Math.max(count, items.size());
        // Popularne nie podają sensownej liczby wszystkich; wtedy kolejna strona, dopóki przychodzi pełna.
        Integer nextOffset = items.isEmpty() || (total > 0 ? next >= total : count < PAGE_SIZE) || next > 4900
                ? null : next;
        ChatDtos.GifPage page = new ChatDtos.GifPage(true, items, nextOffset);
        synchronized (cache) {
            cache.put(key, new Cached(page, Instant.now().plus(CACHE_TTL)));
        }
        return page;
    }

    /** GIF o tym id: najmniejsza wersja z {@link #RENDITIONS} mieszcząca się w limicie. */
    public GifFile download(String id) {
        if (!configured()) {
            throw new Unavailable("Wyszukiwarka GIF-ów nie jest skonfigurowana (brak klucza GIPHY_API_KEY)");
        }
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Nieprawidłowy GIF");
        }
        JsonNode gif = getJson(url + "/" + id + "?api_key=" + encode(apiKey)).path("data");
        String chosen = rendition(gif.path("images"));
        if (chosen == null) {
            throw new Unavailable("Ten GIF jest za duży. Wybierz inny");
        }
        byte[] content = getBytes(chosen);
        if (content.length < 6 || content[0] != 'G' || content[1] != 'I' || content[2] != 'F') {
            throw new Unavailable("GIPHY nie oddało pliku GIF. Wybierz inny");
        }
        return new GifFile(fileName(gif.path("title").asString(""), id), content);
    }

    /** Adres pierwszej wersji z {@link #RENDITIONS} z serwerów GIPHY, mieszczącej się w limicie; {@code null} = żadna. */
    public static String rendition(JsonNode images) {
        for (String rendition : RENDITIONS) {
            JsonNode image = images.path(rendition);
            String address = image.path("url").asString("");
            long size = number(image.path("size"));
            if (!address.isBlank() && giphyMedia(address) && size > 0 && size <= MAX_GIF_BYTES) {
                return address;
            }
        }
        return null;
    }

    private JsonNode getJson(String address) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(address)).timeout(timeout).GET()
                .header("Accept", "application/json").build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                log.warn("GIPHY odrzuciło klucz API ({})", response.statusCode());
                throw new Unavailable("GIPHY odrzuciło klucz API");
            }
            if (response.statusCode() == 429) {
                throw new Unavailable("Wyczerpany limit wyszukiwania GIF-ów. Spróbuj za kilka minut");
            }
            if (response.statusCode() == 404) {
                throw new Unavailable("Nie ma już takiego GIF-a");
            }
            if (response.statusCode() >= 300) {
                throw new Unavailable("GIPHY nie odpowiada (" + response.statusCode() + "). Spróbuj za chwilę");
            }
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new Unavailable("Nie udało się połączyć z GIPHY. Spróbuj za chwilę");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Przerwano pobieranie GIF-ów");
        }
    }

    private byte[] getBytes(String address) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(address)).timeout(timeout).GET().build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() >= 300) {
                    throw new Unavailable("Nie udało się pobrać GIF-a. Wybierz inny");
                }
                byte[] content = body.readNBytes((int) MAX_GIF_BYTES + 1);
                if (content.length > MAX_GIF_BYTES) {
                    throw new Unavailable("Ten GIF jest za duży. Wybierz inny");
                }
                return content;
            }
        } catch (IOException e) {
            throw new Unavailable("Nie udało się pobrać GIF-a. Spróbuj za chwilę");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Przerwano pobieranie GIF-a");
        }
    }

    /** Tylko pliki z serwerów GIPHY (adres przychodzi w odpowiedzi API, ale nie pobieramy niczego spoza nich). */
    static boolean giphyMedia(String address) {
        try {
            URI uri = URI.create(address);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && host != null
                    && (host.equals("giphy.com") || host.endsWith(".giphy.com"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Nazwa pliku z tytułu („Happy Dance GIF by …” → happy-dance.gif), bez niego z id. */
    static String fileName(String title, String id) {
        String base = title == null ? "" : title.replaceAll("(?i)\\s+GIF(\\s+by\\s+.*)?$", "");
        base = java.text.Normalizer.normalize(base, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replace('ł', 'l').replace('Ł', 'L').toLowerCase().replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        if (base.length() > 40) {
            base = base.substring(0, 40).replaceAll("-+$", "");
        }
        return (base.isEmpty() ? "gif-" + id : base) + ".gif";
    }

    private static int number(JsonNode node) {
        if (node.isNumber()) {
            return node.asInt();
        }
        try {
            return Integer.parseInt(node.asString("").trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
