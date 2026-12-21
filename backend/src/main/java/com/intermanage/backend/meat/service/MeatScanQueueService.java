package com.intermanage.backend.meat.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.meat.component.MeatScanReader;
import com.intermanage.backend.meat.dto.MeatScanJob;
import com.intermanage.backend.meat.dto.MeatScanResult;
import com.intermanage.backend.meat.entity.MeatDeliveryScan;
import com.intermanage.backend.meat.repository.MeatDeliveryScanRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Odczyt zdjęć WZ w tle: telefon wysyła zdjęcie i od razu robi następne, a AI czyta je na serwerze (najwyżej
 * {@link #PARALLEL} naraz). Gotowy odczyt czeka w kolejce osoby, która wysłała zdjęcie, aż ktoś go sprawdzi i zapisze
 * dokument ({@code POST} z {@code scanId}) albo odrzuci (znacznik, „Przywróć”). Odczyt przerwany restartem serwera
 * rusza od nowa po starcie.
 */
@Service
public class MeatScanQueueService {

    private static final Logger log = LoggerFactory.getLogger(MeatScanQueueService.class);
    /** Kolejka pokazuje zdjęcia z ostatnich dni: starszy nieprzejrzany odczyt nikomu już się nie przyda. */
    static final Duration QUEUE_DAYS = Duration.ofDays(3);
    static final int PARALLEL = 4;

    private final MeatDeliveryScanRepository scans;
    private final AppUserRepository users;
    private final MeatDeliveryService deliveries;
    private final MeatPurchaseSettingsService notifier;
    private final JsonMapper json;
    private final TransactionTemplate transaction;
    private final Semaphore slots = new Semaphore(PARALLEL);

    public MeatScanQueueService(MeatDeliveryScanRepository scans, AppUserRepository users,
            MeatDeliveryService deliveries, MeatPurchaseSettingsService notifier, JsonMapper json,
            PlatformTransactionManager transactionManager) {
        this.scans = scans;
        this.users = users;
        this.deliveries = deliveries;
        this.notifier = notifier;
        this.json = json;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Zapisuje zdjęcie i zleca odczyt w tle; odpowiedź od razu, ze stanem {@code READING}. */
    public MeatScanJob upload(UUID storeId, MultipartFile file, UUID userId) {
        byte[] content = ScanFiles.content(file);
        String contentType = ScanFiles.contentType(content);
        if (contentType == null) {
            throw ApiException.badRequest(MeatDeliveryService.UNSUPPORTED_FILE);
        }
        MeatScanJob job = transaction.execute(status -> {
            MeatDeliveryScan scan = new MeatDeliveryScan(storeId, ScanFiles.fileName(file, contentType), contentType,
                    content, users.getReferenceById(userId));
            scan.queue();
            scans.save(scan);
            startAfterCommit(scan.getId());
            return job(scan);
        });
        return job;
    }

    /** Moja kolejka w sklepie: czytane, gotowe do sprawdzenia i nieudane, od najnowszego. */
    public List<MeatScanJob> queue(UUID storeId, UUID userId) {
        return transaction.execute(status -> scans.findQueue(storeId, userId, Instant.now().minus(QUEUE_DAYS))
                .stream().map(this::job).toList());
    }

    /** Gotowy odczyt do sprawdzenia, z aktualnym duplikatem. */
    public MeatScanResult result(UUID storeId, UUID scanId) {
        MeatScanResult result = transaction.execute(status -> {
            MeatDeliveryScan scan = find(storeId, scanId);
            if (MeatDeliveryScan.READING.equals(scan.getStatus())) {
                throw ApiException.conflict("Dokument jest jeszcze odczytywany");
            }
            if (scan.getResult() == null) {
                throw ApiException.conflict(scan.getError() != null ? scan.getError()
                        : "Ten skan nie ma odczytu do sprawdzenia");
            }
            return parse(scan.getResult());
        });
        return deliveries.refreshDuplicate(storeId, result);
    }

    /** Ponowny odczyt nieudanego zdjęcia. */
    public MeatScanJob retry(UUID storeId, UUID scanId) {
        return transaction.execute(status -> {
            MeatDeliveryScan scan = find(storeId, scanId);
            if (MeatDeliveryScan.READING.equals(scan.getStatus())) {
                return job(scan);
            }
            if (scan.getResult() != null) {
                throw ApiException.conflict("Ten dokument jest już odczytany");
            }
            scan.queue();
            startAfterCommit(scan.getId());
            return job(scan);
        });
    }

    /** Odrzucenie z kolejki to znacznik; „Przywróć” to {@link #restore}. */
    public MeatScanJob dismiss(UUID storeId, UUID scanId, UUID userId) {
        return transaction.execute(status -> {
            MeatDeliveryScan scan = find(storeId, scanId);
            if (!scan.isDismissed()) {
                scan.dismiss(users.getReferenceById(userId));
            }
            return job(scan);
        });
    }

    public MeatScanJob restore(UUID storeId, UUID scanId) {
        return transaction.execute(status -> {
            MeatDeliveryScan scan = find(storeId, scanId);
            scan.restore();
            return job(scan);
        });
    }

    /** Odczyty przerwane restartem ruszają od nowa, w tle. */
    @EventListener(ApplicationReadyEvent.class)
    public void resumeOnStart() {
        List<UUID> reading = scans.findReading();
        if (!reading.isEmpty()) {
            log.info("Wznawiam odczyt {} zdjęć WZ mięsa", reading.size());
            reading.forEach(this::start);
        }
    }

    private void startAfterCommit(UUID scanId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                start(scanId);
            }
        });
    }

    private void start(UUID scanId) {
        Thread.ofVirtual().name("meat-scan-" + scanId).start(() -> {
            try {
                slots.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                read(scanId);
            } finally {
                slots.release();
            }
        });
    }

    /** Jeden odczyt: wynik albo błąd do pokazania w kolejce; informacja na czat po udanym odczycie. */
    void read(UUID scanId) {
        MeatScanResult result;
        try {
            result = deliveries.readStored(scanId);
        } catch (MeatScanReader.Unavailable e) {
            finish(scanId, null, MeatDeliveryService.unavailable(e));
            return;
        } catch (RuntimeException e) {
            log.warn("Nie udało się odczytać zdjęcia WZ mięsa {}", scanId, e);
            finish(scanId, null, "Nie udało się odczytać dokumentu. Spróbuj ponownie.");
            return;
        }
        finish(scanId, json.writeValueAsString(result), null);
        Owner owner = transaction.execute(status -> {
            MeatDeliveryScan scan = scans.findById(scanId).orElseThrow();
            return new Owner(scan.getStoreId(), scan.getCreatedBy() == null ? null : scan.getCreatedBy().getId());
        });
        notifier.scanned(owner.storeId(), owner.userId(), result);
    }

    private record Owner(UUID storeId, UUID userId) {
    }

    private void finish(UUID scanId, String result, String error) {
        transaction.executeWithoutResult(status -> scans.findById(scanId).ifPresent(scan -> {
            if (result != null) {
                scan.read(result);
            } else {
                scan.fail(error);
            }
        }));
    }

    private MeatDeliveryScan find(UUID storeId, UUID scanId) {
        return scans.findByIdAndStoreId(scanId, storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono skanu"));
    }

    private MeatScanResult parse(String text) {
        return json.readValue(text, MeatScanResult.class);
    }

    private MeatScanJob job(MeatDeliveryScan scan) {
        MeatScanResult result = scan.getResult() == null ? null : parse(scan.getResult());
        String supplier = result == null ? null
                : result.supplier() != null ? result.supplier().name() : result.readSupplierName();
        return new MeatScanJob(scan.getId(), scan.getStatus(), scan.getContentType(), scan.getCreatedAt(),
                scan.getError(), supplier, result == null ? null : result.documentNumber(),
                result == null ? null : result.deliveryDate(), result == null ? 0 : result.lines().size(),
                result == null ? null : result.duplicateId(), scan.isDismissed());
    }
}
