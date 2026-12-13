package com.intermanage.backend.product.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.intermanage.backend.product.component.ProductPhotoLookup;
import com.intermanage.backend.product.component.ProductPhotoLookup.Photo;
import com.intermanage.backend.product.entity.StoredProductPhoto;
import com.intermanage.backend.product.repository.StoredProductPhotoRepository;

/**
 * Zdjęcia produktów po EAN-ie zapisane w bazie ({@code product_photos}), dla list z setkami pozycji (np. oferta
 * hurtowni): odczyt bierze tylko zapisane wyniki, a brakujące i stare sprawdza w tle {@link ProductPhotoLookup}
 * (znalezione po 7 dniach, brak po dniu). Artykuł nie musi być w kartotece, wystarczy kod.
 */
@Service
public class ProductPhotoStore {

    private static final Logger log = LoggerFactory.getLogger(ProductPhotoStore.class);
    private static final Duration FOUND_TTL = Duration.ofDays(7);
    private static final Duration MISSING_TTL = Duration.ofDays(1);
    private static final int PARALLEL = 16;

    /** Zdjęcie dla kodu z listy; {@code checked = false}: jeszcze nie sprawdzone. */
    public record StoredPhoto(boolean checked, String url, String thumbnailUrl) {
        static final StoredPhoto UNCHECKED = new StoredPhoto(false, null, null);
    }

    private final StoredProductPhotoRepository photos;
    private final ProductPhotoLookup lookup;
    private final Semaphore refreshing = new Semaphore(1);

    public ProductPhotoStore(StoredProductPhotoRepository photos, ProductPhotoLookup lookup) {
        this.photos = photos;
        this.lookup = lookup;
    }

    /** Zapisane zdjęcia dla podanych EAN-ów (klucz = EAN z listy). */
    public Map<String, StoredPhoto> stored(Collection<String> eans) {
        Map<String, String> codeOf = new HashMap<>();
        for (String ean : eans) {
            String code = ProductPhotoService.portalCode(ean);
            if (code != null) {
                codeOf.put(ean, code);
            }
        }
        Map<String, StoredProductPhoto> byCode = new HashMap<>();
        photos.findAllById(new LinkedHashSet<>(codeOf.values())).forEach(photo -> byCode.put(photo.getCode(), photo));
        Map<String, StoredPhoto> result = new HashMap<>();
        codeOf.forEach((ean, code) -> {
            StoredProductPhoto photo = byCode.get(code);
            result.put(ean, photo == null ? StoredPhoto.UNCHECKED
                    : new StoredPhoto(true, photo.getUrl(), photo.getThumbnailUrl()));
        });
        return result;
    }

    /** Sprawdza w tle brakujące i stare kody (najwyżej jedno sprawdzanie naraz, kolejne czeka). */
    public void refreshInBackground(Collection<String> eans) {
        List<String> copy = List.copyOf(eans);
        Thread.ofVirtual().name("product-photos").start(() -> {
            try {
                refreshing.acquire();
                try {
                    refresh(copy);
                } finally {
                    refreshing.release();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.warn("Zdjęcia produktów: sprawdzanie nieudane", e);
            }
        });
    }

    /** Sprawdza na portalu kody bez zapisanego albo ze starym wynikiem. Zwraca, ile sprawdził. */
    public int refresh(Collection<String> eans) {
        Set<String> codes = new LinkedHashSet<>();
        eans.forEach(ean -> ProductPhotoService.add(codes, ean));
        Instant now = Instant.now();
        Map<String, StoredProductPhoto> known = new HashMap<>();
        photos.findAllById(codes).forEach(photo -> known.put(photo.getCode(), photo));
        List<String> due = codes.stream().filter(code -> {
            StoredProductPhoto photo = known.get(code);
            return photo == null || photo.getCheckedAt()
                    .plus(photo.getUrl() != null ? FOUND_TTL : MISSING_TTL).isBefore(now);
        }).toList();
        if (due.isEmpty()) {
            return 0;
        }
        Map<String, Future<Optional<Photo>>> pending = new HashMap<>();
        List<StoredProductPhoto> checked = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Semaphore slots = new Semaphore(PARALLEL);
            for (String code : due) {
                pending.put(code, pool.submit(() -> {
                    slots.acquire();
                    try {
                        return lookup.find(List.of(code));
                    } finally {
                        slots.release();
                    }
                }));
            }
            for (String code : due) {
                Optional<Photo> photo = pending.get(code).get();
                StoredProductPhoto row = known.getOrDefault(code, new StoredProductPhoto(code));
                row.update(photo.map(Photo::url).orElse(null), photo.map(Photo::thumbnailUrl).orElse(null),
                        Instant.now());
                checked.add(row);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Zdjęcia produktów: {}", e.getMessage());
        }
        photos.saveAll(checked);
        return checked.size();
    }
}
