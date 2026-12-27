package com.intermanage.backend.assistant.component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

/**
 * Zdjęcia produktów, skany (PDF) i inne pliki w rozmowie z asystentem: sprawdzenie pliku, odczyt modelu jako tekst,
 * zapis i pokazanie. PDF to zawsze dokument, więc odczytu etykiety nie ma, a Excel, Word i CSV są od razu tekstem
 * ({@link AssistantFiles}).
 */
@Component
public class AssistantPhotos {

    private static final Logger log = LoggerFactory.getLogger(AssistantPhotos.class);

    public static final String PDF = "application/pdf";
    private static final String PDF_READING = "plik PDF, skan dokumentu";
    /** Najwięcej plików przy jednym pytaniu (zamówienie garmażu bywa na kilku kartkach). */
    public static final int LIMIT = 10;
    /** Model przyjmuje najwyżej 20 MB zapytania, a zdjęcie w base64 rośnie o jedną trzecią. */
    private static final long MAX_TOTAL_BYTES = 12L * 1024 * 1024;
    private static final String KEY_PREFIX = "asystent/";
    private static final Duration URL_VALIDITY = Duration.ofMinutes(15);

    /** Zdjęcie przed zapisem z odczytem (pusty = odczyt się nie udał). */
    public record Prepared(AssistantPhotoReader.Photo photo, String reading) {
    }

    /** {@code downloadName}: plik do zapisania na dysku, a nie do pokazania w przeglądarce. */
    public record Stored(String contentType, byte[] content, String redirectUrl, String downloadName) {
    }

    private final AssistantPhotoReader reader;
    private final AssistantPhotoRepository photos;
    private final PrivateObjectStorage storage;
    private final AssistantFiles converter;

    public AssistantPhotos(AssistantPhotoReader reader, AssistantPhotoRepository photos,
            PrivateObjectStorage storage, AssistantFiles converter) {
        this.converter = converter;
        this.reader = reader;
        this.photos = photos;
        this.storage = storage;
    }

    /** Pliki z żądania, rozpoznane po zawartości; ZIP i wielostronicowy TIFF liczą się jako kilka. */
    public List<AssistantPhotoReader.Photo> files(List<MultipartFile> files) {
        if (files.size() > LIMIT) {
            throw ApiException.badRequest("Do pytania można dodać najwyżej " + LIMIT + " plików");
        }
        List<AssistantPhotoReader.Photo> result = new ArrayList<>();
        for (MultipartFile file : files) {
            byte[] content = ScanFiles.content(file);
            result.addAll(converter.read(file.getOriginalFilename(), content));
        }
        if (result.size() > LIMIT) {
            throw ApiException.badRequest("Razem to " + result.size() + " plików i stron, a do pytania można dodać "
                    + "najwyżej " + LIMIT);
        }
        if (result.stream().mapToLong(photo -> photo.content().length).sum() > MAX_TOTAL_BYTES) {
            throw ApiException.badRequest("Pliki są za duże (razem najwyżej 12 MB)");
        }
        return result;
    }

    /** Odczyt zdjęć modelem. Gdy się nie uda, rozmowa idzie dalej z samym zdjęciem. */
    public List<Prepared> read(List<AssistantPhotoReader.Photo> files) {
        if (files.isEmpty()) {
            return List.of();
        }
        List<AssistantPhotoReader.Photo> images = files.stream().filter(AssistantPhotos::isImage).toList();
        List<AssistantPhotoReader.Reading> readings = List.of();
        try {
            readings = images.isEmpty() ? List.of() : reader.read(images);
        } catch (RuntimeException e) {
            log.warn("Nie udało się odczytać zdjęć do asystenta", e);
        }
        List<Prepared> result = new ArrayList<>();
        int image = 0;
        for (AssistantPhotoReader.Photo file : files) {
            if (isPdf(file)) {
                result.add(new Prepared(file, PDF_READING));
                continue;
            }
            if (file.text() != null) {
                result.add(new Prepared(file, "plik „" + file.name() + "”, treść:\n" + file.text()));
                continue;
            }
            // Inna liczba odczytów niż zdjęć: nie wiadomo, który jest którego zdjęcia.
            result.add(new Prepared(file, readings.size() == images.size() ? describe(readings.get(image)) : null));
            image++;
        }
        return result;
    }

    /** Odczytany dokument przy pierwszym pliku: w dalszej rozmowie zastępuje skan, którego model już nie widzi. */
    public static List<Prepared> withDocument(List<Prepared> prepared, String document) {
        if (document == null || prepared.isEmpty()) {
            return prepared;
        }
        List<Prepared> result = new ArrayList<>(prepared);
        Prepared first = result.getFirst();
        result.set(0, new Prepared(first.photo(),
                first.reading() == null ? document : first.reading() + "; " + document));
        return result;
    }

    public static boolean isPdf(AssistantPhotoReader.Photo file) {
        return PDF.equals(file.contentType());
    }

    public static boolean isImage(AssistantPhotoReader.Photo file) {
        return file.contentType().startsWith("image/");
    }

    /** Zdjęcie, które pokaże każda przeglądarka; HEIC z iPhone'a jest plikiem do pobrania. */
    public static boolean isShown(String contentType) {
        return contentType.startsWith("image/") && !AssistantFiles.HEIC.equals(contentType);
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
            String key = KEY_PREFIX + storeId + "/" + UUID.randomUUID() + extension(photo.photo());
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
                    photo.name(), keys.get(i), keys.get(i) == null ? photo.content() : null, prepared.get(i).reading())).getId());
        }
        return ids;
    }

    public Stored find(UUID storeId, UUID userId, UUID photoId) {
        AssistantPhoto photo = photos.findOwn(storeId, userId, photoId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zdjęcia"));
        String download = isShown(photo.getContentType()) || PDF.equals(photo.getContentType()) ? null
                : photo.getFileName() == null ? "plik" : photo.getFileName();
        if (photo.getStorageKey() == null) {
            return new Stored(photo.getContentType(), photo.getContent(), null, download);
        }
        if (!storage.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Serwer nie ma połączenia z plikami zdjęć");
        }
        return new Stored(photo.getContentType(), null,
                storage.signedUrl(photo.getStorageKey(), URL_VALIDITY, download), download);
    }

    private static String extension(AssistantPhotoReader.Photo photo) {
        return switch (photo.contentType()) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case PDF -> ".pdf";
            case "image/jpeg" -> ".jpg";
            default -> photo.name() != null && photo.name().matches(".*\\.[A-Za-z0-9]{1,5}")
                    ? photo.name().substring(photo.name().lastIndexOf('.')).toLowerCase(Locale.ROOT) : ".bin";
        };
    }
}
