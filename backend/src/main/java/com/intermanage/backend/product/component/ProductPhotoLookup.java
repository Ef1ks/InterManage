package com.intermanage.backend.product.component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Zdjęcia produktów z portalu Grupy Muszkieterów, tak jak w eMEA ({@code FotoDlg}): najpierw zdjęcie z gazetki
 * ({@code /data/gazetki_lokalne/foto/<EAN>_T1.jpg}), potem katalog IMC ({@code /data/product/<EAN>.jpg}, miniatura
 * {@code _s.jpg}). Obie ścieżki są publiczne, bez logowania. Sprawdzamy je zapytaniem HEAD, a wynik dla kodu (także
 * „brak”) zostaje w pamięci, bo zdjęcia zmieniają się rzadko, a pozycji MEA są setki.
 */
@Component
public class ProductPhotoLookup {

    private static final Logger log = LoggerFactory.getLogger(ProductPhotoLookup.class);
    private static final int MAX_CACHED = 50_000;

    /** Znalezione zdjęcie: pełne i miniatura (przy zdjęciu z gazetki to samo). */
    public record Photo(String code, String url, String thumbnailUrl) {
    }

    private record Cached(Photo photo, Instant until) {
    }

    private final boolean enabled;
    private final String leafletBase;
    private final String catalogBase;
    private final Duration timeout;
    private final Duration foundTtl;
    private final Duration missingTtl;
    private final HttpClient http;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public ProductPhotoLookup(@Value("${app.product-photos.enabled:true}") boolean enabled,
            @Value("${app.product-photos.leaflet-url:https://www.grupamuszkieterow.pl/data/gazetki_lokalne/foto/}") String leafletBase,
            @Value("${app.product-photos.catalog-url:https://www.imc.grupamuszkieterow.pl/data/product/}") String catalogBase,
            @Value("${app.product-photos.timeout:PT5S}") Duration timeout,
            @Value("${app.product-photos.found-ttl:PT24H}") Duration foundTtl,
            @Value("${app.product-photos.missing-ttl:PT6H}") Duration missingTtl) {
        this.enabled = enabled;
        this.leafletBase = leafletBase;
        this.catalogBase = catalogBase;
        this.timeout = timeout;
        this.foundTtl = foundTtl;
        this.missingTtl = missingTtl;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /** Pierwsze zdjęcie dla kodów w podanej kolejności; kody sprawdzane równolegle. */
    public Optional<Photo> find(List<String> codes) {
        if (!enabled || codes.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Future<Optional<Photo>>> pending = new LinkedHashMap<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String code : codes) {
                pending.put(code, pool.submit(() -> forCode(code)));
            }
            for (Future<Optional<Photo>> future : pending.values()) {
                Optional<Photo> photo = future.get();
                if (photo.isPresent()) {
                    return photo;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Nie udało się sprawdzić zdjęć produktu {}: {}", codes, e.getMessage());
        }
        return Optional.empty();
    }

    private Optional<Photo> forCode(String code) {
        Instant now = Instant.now();
        Cached cached = cache.get(code);
        if (cached != null && cached.until().isAfter(now)) {
            return Optional.ofNullable(cached.photo());
        }
        Photo photo = null;
        boolean failed = false;
        String leaflet = leafletBase + code + "_T1.jpg";
        String catalog = catalogBase + code + ".jpg";
        for (String url : List.of(leaflet, catalog)) {
            Boolean exists = exists(url);
            if (exists == null) {
                failed = true;
            } else if (exists) {
                photo = url.equals(leaflet) ? new Photo(code, leaflet, leaflet)
                        : new Photo(code, catalog, catalogBase + code + "_s.jpg");
                break;
            }
        }
        // Błąd sieci nie zapisuje „braku”: przy następnym otwarciu spróbujemy jeszcze raz.
        if (photo != null || !failed) {
            if (cache.size() > MAX_CACHED) {
                cache.clear();
            }
            cache.put(code, new Cached(photo, now.plus(photo != null ? foundTtl : missingTtl)));
        }
        return Optional.ofNullable(photo);
    }

    /** {@code true} = jest zdjęcie, {@code false} = nie ma, {@code null} = portal nie odpowiedział. */
    private Boolean exists(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(timeout)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .header("User-Agent", "Intermanage")
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 200) {
                return response.headers().firstValue("Content-Type").map(type -> type.startsWith("image/"))
                        .orElse(true);
            }
            return response.statusCode() == 404 || response.statusCode() == 403 ? false : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
