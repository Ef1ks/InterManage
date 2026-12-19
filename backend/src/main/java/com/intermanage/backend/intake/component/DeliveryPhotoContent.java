package com.intermanage.backend.intake.component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PrivateObjectStorage;
import com.intermanage.backend.intake.entity.DeliveryPhoto;

/** Plik zdjęcia dostawy dla serwera: z bazy albo z prywatnego R2 (przez krótko ważny podpisany adres). */
@Component
public class DeliveryPhotoContent {

    private static final Logger log = LoggerFactory.getLogger(DeliveryPhotoContent.class);
    private static final Duration URL_VALIDITY = Duration.ofMinutes(5);

    private final PrivateObjectStorage storage;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    public DeliveryPhotoContent(PrivateObjectStorage storage) {
        this.storage = storage;
    }

    /** {@code null}, gdy pliku nie ma albo nie udało się go pobrać. */
    public byte[] load(DeliveryPhoto photo) {
        if (photo.getStorageKey() == null) {
            return photo.getContent();
        }
        if (!storage.enabled()) {
            return null;
        }
        try {
            HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create(
                    storage.signedUrl(photo.getStorageKey(), URL_VALIDITY, null)))
                    .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            return response.statusCode() == 200 ? response.body() : null;
        } catch (IOException e) {
            log.warn("Nie udało się pobrać zdjęcia dostawy {} z R2", photo.getId(), e);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
