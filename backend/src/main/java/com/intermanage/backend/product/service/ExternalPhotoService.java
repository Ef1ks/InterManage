package com.intermanage.backend.product.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.intermanage.backend.product.component.OpenFoodFactsPhotos;
import com.intermanage.backend.product.component.ProductPhotoLookup.Photo;
import com.intermanage.backend.product.entity.ExternalPhotoSource;
import com.intermanage.backend.product.entity.ExternalProductPhoto;
import com.intermanage.backend.product.repository.ExternalProductPhotoRepository;

/**
 * Powoli, co minutę po porcji, szuka zdjęć dla kodów, których nie ma portal, w Open Food Facts. Zapisuje tylko adresy. Znalezione sprawdza ponownie po 90 dniach, brak po 30. Po błędzie
 * źródła robi przerwę, a nieudane kody zostają na następny raz.
 */
@Service
public class ExternalPhotoService {

    private static final Logger log = LoggerFactory.getLogger(ExternalPhotoService.class);
    private static final Duration FOUND_TTL = Duration.ofDays(90);
    private static final Duration MISSING_TTL = Duration.ofDays(30);
    private static final Duration PAUSE = Duration.ofMinutes(15);

    private final boolean enabled;
    private final ExternalProductPhotoRepository photos;
    private final OpenFoodFactsPhotos openFoodFacts;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Instant openFoodFactsFrom = Instant.EPOCH;

    public ExternalPhotoService(@Value("${app.product-photos.fill-enabled:false}") boolean enabled,
            ExternalProductPhotoRepository photos, OpenFoodFactsPhotos openFoodFacts) {
        this.enabled = enabled;
        this.photos = photos;
        this.openFoodFacts = openFoodFacts;
    }

    /** Osobny wątek: zapytania trwają, a zadania w tle mają wspólny. */
    @Scheduled(fixedDelayString = "${app.product-photos.fill-interval:PT1M}", initialDelayString = "PT2M")
    public void fill() {
        if (!enabled || !running.compareAndSet(false, true)) {
            return;
        }
        Thread.ofVirtual().name("external-photos").start(() -> {
            try {
                if (Instant.now().isAfter(openFoodFactsFrom) && !fillOpenFoodFacts()) {
                    openFoodFactsFrom = Instant.now().plus(PAUSE);
                }
            } catch (RuntimeException e) {
                log.warn("Zdjęcia z zapasowych źródeł: porcja nieudana", e);
            } finally {
                running.set(false);
            }
        });
    }

    /** Jedna porcja (jedno zapytanie) z Open Food Facts; {@code false}: serwis zawiódł, trzeba poczekać. */
    public boolean fillOpenFoodFacts() {
        List<String> codes = due(ExternalPhotoSource.OPEN_FOOD_FACTS, OpenFoodFactsPhotos.BATCH);
        if (codes.isEmpty()) {
            return true;
        }
        try {
            Map<String, Photo> found = openFoodFacts.find(codes);
            photos.saveAll(codes.stream()
                    .map(code -> result(code, ExternalPhotoSource.OPEN_FOOD_FACTS, found.get(code))).toList());
            log.info("Zdjęcia z Open Food Facts: {} z {} kodów", found.size(), codes.size());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException e) {
            log.warn("Zdjęcia z Open Food Facts: {}", e.getMessage());
            return false;
        }
    }

    private List<String> due(ExternalPhotoSource source, int size) {
        Instant now = Instant.now();
        return photos.findDue(source.name(), now.minus(FOUND_TTL), now.minus(MISSING_TTL), size);
    }

    private static ExternalProductPhoto result(String code, ExternalPhotoSource source, Photo photo) {
        return new ExternalProductPhoto(code, source, photo == null ? null : photo.url(),
                photo == null ? null : photo.thumbnailUrl(), Instant.now());
    }
}
