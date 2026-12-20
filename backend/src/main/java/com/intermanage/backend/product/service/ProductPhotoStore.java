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
import com.intermanage.backend.product.entity.ExternalPhotoSource;
import com.intermanage.backend.product.entity.ExternalProductPhoto;
import com.intermanage.backend.product.entity.StoredProductPhoto;
import com.intermanage.backend.product.repository.ExternalProductPhotoRepository;
import com.intermanage.backend.product.repository.StoredProductPhotoRepository;
import com.intermanage.backend.product.service.OwnPhotoService.OwnPhoto;

/**
 * Zdjęcia produktów po EAN-ie zapisane w bazie ({@code product_photos}), dla list z setkami pozycji (np. oferta
 * hurtowni): odczyt bierze tylko zapisane wyniki, a brakujące i stare sprawdza w tle {@link ProductPhotoLookup}
 * (znalezione po 7 dniach, brak po dniu). Własne zdjęcie ma pierwszeństwo, a czego nie ma portal, bierze z {@link ExternalPhotoService}. Artykuł nie musi być w kartotece, wystarczy kod.
 */
@Service
public class ProductPhotoStore {

    private static final Logger log = LoggerFactory.getLogger(ProductPhotoStore.class);
    private static final Duration FOUND_TTL = Duration.ofDays(7);
    private static final Duration MISSING_TTL = Duration.ofDays(1);
    private static final int PARALLEL = 16;

    /** Zdjęcie dla kodu z listy; {@code checked = false}: jeszcze nie sprawdzone, {@code source}: puste = własne albo portal. */
    public record StoredPhoto(boolean checked, String url, String thumbnailUrl,
            ExternalPhotoSource source) {
        static final StoredPhoto UNCHECKED = new StoredPhoto(false, null, null, null);
    }

    private final StoredProductPhotoRepository photos;
    private final ExternalProductPhotoRepository external;
    private final ProductPhotoLookup lookup;
    private final OwnPhotoService own;
    private final Semaphore refreshing = new Semaphore(1);

    public ProductPhotoStore(StoredProductPhotoRepository photos, ExternalProductPhotoRepository external,
            ProductPhotoLookup lookup, OwnPhotoService own) {
        this.own = own;
        this.photos = photos;
        this.external = external;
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
        List<String> missing = codeOf.values().stream().distinct()
                .filter(code -> byCode.get(code) == null || byCode.get(code).getUrl() == null).toList();
        Map<String, ExternalProductPhoto> spare = external(missing);
        Map<String, OwnPhoto> ours = own.current(Set.copyOf(codeOf.values()), null);
        Map<String, StoredPhoto> result = new HashMap<>();
        codeOf.forEach((ean, code) -> {
            StoredProductPhoto photo = byCode.get(code);
            ExternalProductPhoto other = spare.get(code);
            OwnPhoto mine = ours.get(code);
            if (mine != null) {
                result.put(ean, new StoredPhoto(true, mine.url(), mine.url(), null));
            } else if (other != null) {
                result.put(ean, new StoredPhoto(true, other.getUrl(), other.getThumbnailUrl(), other.getSource()));
            } else {
                result.put(ean, photo == null ? StoredPhoto.UNCHECKED
                        : new StoredPhoto(true, photo.getUrl(), photo.getThumbnailUrl(), null));
            }
        });
        return result;
    }

    /** Zdjęcia kodów z zapasowych źródeł, od ważniejszego źródła. */
    Map<String, ExternalProductPhoto> external(Collection<String> codes) {
        Map<String, ExternalProductPhoto> found = new HashMap<>();
        if (!codes.isEmpty()) {
            external.findFound(codes).forEach(photo -> found.merge(photo.getCode(), photo,
                    (one, other) -> one.getSource().compareTo(other.getSource()) <= 0 ? one : other));
        }
        return found;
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
