package com.intermanage.backend.meat.service;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.intermanage.backend.intake.service.DeliveryIntakeService;
import com.intermanage.backend.meat.component.MeatScanStore;
import com.intermanage.backend.meat.entity.MeatDeliveryScan;
import com.intermanage.backend.meat.repository.MeatDeliveryScanRepository;

/**
 * Dostawy ze skanów PDF sprzed 2026-12-19 powstały bez zdjęcia; raz po starcie, w tle, dostają strony swojego skanu.
 * Nowe skany dodaje od razu {@link DeliveryIntakeService#fromScannedDocument}.
 */
@Service
public class MeatScanPhotoService {

    private static final Logger log = LoggerFactory.getLogger(MeatScanPhotoService.class);

    private final MeatDeliveryScanRepository scans;
    private final MeatScanStore scanStore;
    private final DeliveryIntakeService intake;

    public MeatScanPhotoService(MeatDeliveryScanRepository scans, MeatScanStore scanStore,
            DeliveryIntakeService intake) {
        this.scanStore = scanStore;
        this.scans = scans;
        this.intake = intake;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void fillOnStart() {
        Thread.ofVirtual().name("meat-scan-photos").start(() -> {
            try {
                int count = fillMissing();
                if (count > 0) {
                    log.info("Zdjęcia ze skanów PDF dodane do {} dostaw", count);
                }
            } catch (RuntimeException e) {
                log.warn("Nie udało się uzupełnić zdjęć dostaw ze skanów", e);
            }
        });
    }

    /** Zwraca liczbę dostaw, które dostały zdjęcia; błąd jednej nie zatrzymuje pozostałych. */
    public int fillMissing() {
        int count = 0;
        for (UUID id : scans.findWithoutDeliveryPhotos()) {
            try {
                MeatDeliveryScan scan = scans.findById(id).orElseThrow();
                if (intake.addScannedPages(id, scanStore.files(scan).stream()
                        .map(file -> new DeliveryIntakeService.ScannedFile(file.contentType(), file.content())).toList())) {
                    count++;
                }
            } catch (RuntimeException e) {
                log.warn("Nie udało się dodać skanu {} do zdjęć dostawy", id, e);
            }
        }
        return count;
    }
}
