package com.intermanage.backend.assistant.component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.assistant.entity.AssistantPhoto;
import com.intermanage.backend.assistant.repository.AssistantPhotoRepository;
import com.intermanage.backend.common.component.ObjectStorage;
import com.intermanage.backend.common.component.PrivateObjectStorage;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.LabelBarcodes;

/** Zdjęcia produktów w rozmowie z asystentem: sprawdzenie pliku, odczyt modelu jako tekst, zapis i pokazanie. */
@Component
public class AssistantPhotos {

    private static final Logger log = LoggerFactory.getLogger(AssistantPhotos.class);

    /** Najwięcej zdjęć przy jednym pytaniu. */
    public static final int LIMIT = 4;
    /** Model przyjmuje najwyżej 20 MB zapytania, a zdjęcie w base64 rośnie o jedną trzecią. */
    private static final long MAX_TOTAL_BYTES = 12L * 1024 * 1024;
    private static final String KEY_PREFIX = "asystent/";
    private static final Duration URL_VALIDITY = Duration.ofMinutes(15);

    /** Zdjęcie przed zapisem z odczytem (pusty = odczyt się nie udał). */
    public record Prepared(AssistantPhotoReader.Photo photo, String reading) {
    }

    public record Stored(String contentType, byte[] content, String redirectUrl) {
    }

    private final AssistantPhotoReader reader;
    private final AssistantPhotoRepository photos;
    private final PrivateObjectStorage storage;

    public AssistantPhotos(AssistantPhotoReader reader, AssistantPhotoRepository photos,
            PrivateObjectStorage storage) {
        this.reader = reader;
        this.photos = photos;
        this.storage = storage;
    }

    /** Pliki z żądania: tylko JPG, PNG i WEBP po pierwszych bajtach. */
    public static List<AssistantPhotoReader.Photo> files(List<MultipartFile> files) {
        if (files.size() > LIMIT) {
            throw ApiException.badRequest("Do pytania można dodać najwyżej " + LIMIT + " zdjęcia");
        }
        List<AssistantPhotoReader.Photo> result = new ArrayList<>();
        for (MultipartFile file : files) {
            byte[] content = ScanFiles.content(file);
            String type = ScanFiles.contentType(content);
            if (type == null || !type.startsWith("image/")) {
                throw ApiException.badRequest("Zdjęcie musi być plikiem JPG, PNG albo WEBP");
            }
            result.add(new AssistantPhotoReader.Photo(content, type));
        }
        if (result.stream().mapToLong(photo -> photo.content().length).sum() > MAX_TOTAL_BYTES) {
            throw ApiException.badRequest("Zdjęcia są za duże (razem najwyżej 12 MB)");
        }
        return result;
    }

    /** Odczyt zdjęć modelem. Gdy się nie uda, rozmowa idzie dalej z samym zdjęciem. */
    public List<Prepared> read(List<AssistantPhotoReader.Photo> files) {
        if (files.isEmpty()) {
            return List.of();
        }
        List<AssistantPhotoReader.Reading> readings = List.of();
        try {
            readings = reader.read(files);
        } catch (RuntimeException e) {
            log.warn("Nie udało się odczytać zdjęć do asystenta", e);
        }
        List<Prepared> result = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            // Inna liczba odczytów niż zdjęć: nie wiadomo, który jest którego zdjęcia.
            String text = readings.size() == files.size() ? describe(readings.get(i)) : null;
            result.add(new Prepared(files.get(i), text));
        }
        return result;
    }

    /** Odczyt jako tekst dla modelu: kody ze złą cyfrą kontrolną są zaznaczone, bo model myli cyfry. */
    static String describe(AssistantPhotoReader.Reading reading) {
        List<String> parts = new ArrayList<>();
        add(parts, "marka", reading.brand());
        add(parts, "nazwa", reading.name());
        add(parts, "odmiana", reading.variant());
        add(parts, "wielkość", reading.size());
        add(parts, "inne", reading.other());
        for (String raw : reading.barcodes() == null ? List.<String>of() : reading.barcodes()) {
            String digits = raw.replaceAll("\\D", "");
            List<String> valid = LabelBarcodes.valid(List.of(digits));
            if (!valid.isEmpty()) {
                parts.add("kod EAN " + valid.getFirst());
            } else if (!digits.isEmpty()) {
                parts.add("kod odczytany z błędem (zła cyfra kontrolna): " + digits);
            }
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static void add(List<String> parts, String label, String value) {
        if (value != null && !value.isBlank()) {
            parts.add(label + ": " + value.strip());
        }
    }

    /** Pliki do R2 przed zapisem rozmowy, żeby błąd magazynu nie zostawił pytania bez zdjęcia. */
    public List<String> upload(UUID storeId, List<Prepared> prepared) {
        List<String> keys = new ArrayList<>();
        for (Prepared photo : prepared) {
            if (!storage.enabled()) {
                keys.add(null);
                continue;
            }
            String key = KEY_PREFIX + storeId + "/" + UUID.randomUUID() + extension(photo.photo().contentType());
            try {
                storage.put(key, photo.photo().contentType(), photo.photo().content());
            } catch (ObjectStorage.ObjectStorageException e) {
                log.warn("Nie udało się zapisać zdjęcia asystenta {} w R2", key, e);
                // Odpowiedź modelu już jest: zdjęcie zostaje w bazie, zamiast tracić całą rozmowę.
                key = null;
            }
            keys.add(key);
        }
        return keys;
    }

    public List<UUID> save(UUID messageId, List<Prepared> prepared, List<String> keys) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < prepared.size(); i++) {
            AssistantPhotoReader.Photo photo = prepared.get(i).photo();
            ids.add(photos.save(new AssistantPhoto(messageId, i, photo.contentType(), photo.content().length,
                    keys.get(i), keys.get(i) == null ? photo.content() : null, prepared.get(i).reading())).getId());
        }
        return ids;
    }

    public Stored find(UUID storeId, UUID userId, UUID photoId) {
        AssistantPhoto photo = photos.findOwn(storeId, userId, photoId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zdjęcia"));
        if (photo.getStorageKey() == null) {
            return new Stored(photo.getContentType(), photo.getContent(), null);
        }
        if (!storage.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Serwer nie ma połączenia z plikami zdjęć");
        }
        return new Stored(photo.getContentType(), null,
                storage.signedUrl(photo.getStorageKey(), URL_VALIDITY, null));
    }

    private static String extension(String contentType) {
        return switch (contentType) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };
    }
}
