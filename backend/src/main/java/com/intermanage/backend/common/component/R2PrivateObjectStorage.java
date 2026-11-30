package com.intermanage.backend.common.component;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Prywatny bucket R2 ({@code R2_PRIVATE_S3_API} = adres S3 z nazwą bucketu). Klucze dostępu: osobne
 * {@code R2_PRIVATE_ACCESS_KEY_ID} i {@code R2_PRIVATE_SECRET_ACCESS_KEY}, a bez nich te same co bucket publiczny.
 *
 * <p>Adres do odczytu jest podpisany od początku półgodzinnego okna i ważny godzinę, więc w oknie jest ten sam: przeglądarka
 * trzyma zdjęcie w pamięci podręcznej, zamiast pobierać je przy każdym otwarciu rozmowy.
 */
@Component
public class R2PrivateObjectStorage implements PrivateObjectStorage {

    /** Plik pod kluczem się nie zmienia, ale bucket jest prywatny: tylko przeglądarka, bez pośredników. */
    private static final String CACHE_CONTROL = "private, max-age=604800, immutable";
    private static final Duration WINDOW = Duration.ofMinutes(30);
    private static final Duration VALIDITY = Duration.ofHours(1);
    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);

    private final R2ObjectStorage bucket;

    public R2PrivateObjectStorage(@Value("${app.storage.r2-private.endpoint:}") String endpoint,
            @Value("${app.storage.r2-private.access-key-id:}") String accessKeyId,
            @Value("${app.storage.r2-private.secret-access-key:}") String secretAccessKey) {
        this.bucket = new R2ObjectStorage(endpoint, accessKeyId, secretAccessKey, "", CACHE_CONTROL);
    }

    @Override
    public boolean enabled() {
        return bucket.canWrite();
    }

    @Override
    public void put(String key, String contentType, byte[] content) {
        bucket.put(key, contentType, content);
    }

    @Override
    public String signedUrl(String key, Duration minValidity, String downloadName) {
        return signedUrl(key, minValidity, downloadName, Instant.now());
    }

    String signedUrl(String key, Duration minValidity, String downloadName, Instant now) {
        if (!enabled()) {
            throw new IllegalStateException("Prywatny bucket R2 nie jest skonfigurowany");
        }
        if (minValidity.compareTo(VALIDITY.minus(WINDOW)) > 0) {
            throw new IllegalArgumentException("Adres jest ważny najwyżej " + VALIDITY.minus(WINDOW));
        }
        long epoch = now.getEpochSecond();
        Instant start = Instant.ofEpochSecond(epoch - Math.floorMod(epoch, WINDOW.toSeconds()));
        Map<String, String> extra = downloadName == null ? Map.of()
                : Map.of("response-content-disposition", "attachment; filename=\"" + asciiName(downloadName) + "\"");
        return R2ObjectStorage.presignedGet(bucket.objectUri(key), bucket.accessKeyId(), bucket.secretAccessKey(),
                R2ObjectStorage.region(), AMZ_DATE.format(start), VALIDITY.toSeconds(), extra);
    }

    /** Nazwa w nagłówku bez polskich liter i znaków, które psują cudzysłów. */
    static String asciiName(String name) {
        String plain = Normalizer.normalize(name.replace('ł', 'l').replace('Ł', 'L'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replaceAll("[^A-Za-z0-9._ -]", "_").strip();
        return plain.isEmpty() ? "plik" : plain;
    }
}
