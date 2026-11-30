package com.intermanage.backend.basedelivery.component;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.intermanage.backend.basedelivery.service.BaseDeliveryPortalService;
import com.intermanage.backend.mea.service.MeaService;

/**
 * Bony z bazy w tle: co {@code app.base-delivery.portal-interval} każdy sklep z kluczem API MEA dostaje nowe bony
 * z portalu ({@link BaseDeliveryPortalService#fetchNew}), a pracownik tylko je wczytuje. Tylko na produkcji (razem
 * z {@code app.mea.sync-enabled}), bo lokalny backend z bazą produkcyjną w .env pisałby do niej. Przebieg na wirtualnym
 * wątku, najwyżej jeden naraz.
 */
@Component
public class BasePortalFetchJob {

    private static final Logger log = LoggerFactory.getLogger(BasePortalFetchJob.class);

    private final MeaService mea;
    private final BaseDeliveryPortalService portal;
    private final boolean enabled;
    private final AtomicBoolean running = new AtomicBoolean();

    public BasePortalFetchJob(MeaService mea, BaseDeliveryPortalService portal,
            @Value("${app.mea.sync-enabled}") boolean enabled) {
        this.mea = mea;
        this.portal = portal;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${app.base-delivery.portal-interval}")
    public void schedule() {
        if (enabled && running.compareAndSet(false, true)) {
            Thread.ofVirtual().name("base-portal-fetch").start(() -> {
                try {
                    run();
                } finally {
                    running.set(false);
                }
            });
        }
    }

    /** Jeden przebieg po wszystkich sklepach z kluczem; błąd jednego sklepu nie zatrzymuje pozostałych. */
    public int run() {
        int fetched = 0;
        for (var storeId : mea.configuredStores()) {
            try {
                int count = portal.fetchNew(storeId);
                if (count > 0) {
                    log.info("Bony z bazy sklepu {}: pobrano w tle {}", storeId, count);
                }
                fetched += count;
            } catch (RuntimeException exception) {
                log.warn("Bony z bazy sklepu {}: portal niedostępny: {}", storeId, exception.getMessage());
            }
        }
        return fetched;
    }
}
