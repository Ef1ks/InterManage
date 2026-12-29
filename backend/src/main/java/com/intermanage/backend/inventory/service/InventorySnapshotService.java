package com.intermanage.backend.inventory.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.inventory.entity.InventorySnapshot;
import com.intermanage.backend.inventory.entity.StoreInventory;
import com.intermanage.backend.inventory.repository.InventorySnapshotRepository;
import com.intermanage.backend.inventory.repository.StoreInventoryRepository;
import com.intermanage.backend.product.entity.ProductImport;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.service.ProductImportService;

/**
 * Zatrzymanie stanów inwentury. Kartoteka trzyma tylko stan z ostatniego raportu, więc pierwszy raport z dnia
 * zatrzymania (albo pierwszy późniejszy) jest od razu kopiowany i kolejne raporty nie zmieniają różnic. Do tego czasu
 * porównanie bierze stan z ostatniego raportu.
 */
@Service
public class InventorySnapshotService {

    private static final Logger log = LoggerFactory.getLogger(InventorySnapshotService.class);

    private final InventorySnapshotRepository snapshots;
    private final StoreInventoryRepository inventories;
    private final ProductImportRepository imports;
    private final TransactionTemplate transaction;
    private final LiveEvents live;

    public InventorySnapshotService(InventorySnapshotRepository snapshots, StoreInventoryRepository inventories,
            ProductImportRepository imports, TransactionTemplate transaction, LiveEvents live) {
        this.snapshots = snapshots;
        this.inventories = inventories;
        this.imports = imports;
        this.transaction = transaction;
        this.live = live;
    }

    /** Błąd nie może zepsuć zakończonego importu. */
    @EventListener
    public void afterCatalogImport(ProductImportService.CatalogImported event) {
        try {
            transaction.executeWithoutResult(status -> inventories.findOpen(event.storeId())
                    .filter(this::freezeWhenReady)
                    .ifPresent(inventory -> live.publish(event.storeId(), "inventory",
                            Map.of("id", inventory.getId().toString()))));
        } catch (RuntimeException e) {
            log.warn("Zatrzymanie stanów inwentury sklepu {}", event.storeId(), e);
        }
    }

    /** Prawda, gdy stany właśnie się zatrzymały. */
    boolean freezeWhenReady(StoreInventory inventory) {
        return inventory.getSnapshot() == null && latestReport(inventory.getStoreId())
                .filter(report -> !report.toLocalDate().isBefore(inventory.getStockDate())).isPresent()
                && freeze(inventory, false);
    }

    /** Kopiuje stany z ostatniego raportu; fałsz, gdy sklep nie ma jeszcze kartoteki. */
    boolean freeze(StoreInventory inventory, boolean closing) {
        LocalDateTime report = latestReport(inventory.getStoreId()).orElse(null);
        if (report == null) {
            return false;
        }
        InventorySnapshot snapshot = snapshots.saveAndFlush(new InventorySnapshot(inventory.getId(),
                inventory.getStockDate(), report, closing));
        int articles = snapshots.copyStocks(snapshot.getId(), inventory.getStoreId());
        inventory.freeze(snapshot);
        log.info("Inwentura {} sklepu {}: zatrzymane stany {} artykułów z raportu {}", inventory.getNumber(),
                inventory.getStoreId(), articles, report);
        return true;
    }

    void freezeOnClose(StoreInventory inventory) {
        if (inventory.getSnapshot() == null) {
            freeze(inventory, true);
        }
    }

    void releaseClosing(StoreInventory inventory) {
        if (inventory.getSnapshot() != null && inventory.getSnapshot().isClosing()) {
            inventory.freeze(null);
            freezeWhenReady(inventory);
        }
    }

    /** Po zmianie dnia: stany zatrzymane wcześniej na ten dzień albo żadne. */
    void reattach(StoreInventory inventory) {
        inventory.freeze(snapshots.findFirstByInventoryIdAndStockDateAndClosingFalseOrderByCreatedAtDesc(
                inventory.getId(), inventory.getStockDate()).orElse(null));
    }

    List<InventorySnapshotRepository.Compared> compare(StoreInventory inventory, Instant from, Instant to) {
        return snapshots.compare(inventory.getStoreId(), inventory.getId(),
                inventory.getSnapshot() == null ? null : inventory.getSnapshot().getId(), from, to);
    }

    /** Z którego raportu są pokazywane stany; puste bez kartoteki. */
    LocalDateTime reportAt(StoreInventory inventory) {
        return inventory.getSnapshot() != null ? inventory.getSnapshot().getReportAt()
                : latestReport(inventory.getStoreId()).orElse(null);
    }

    private Optional<LocalDateTime> latestReport(UUID storeId) {
        return imports.findLatest(storeId, Limit.of(1)).stream().findFirst().map(InventorySnapshotService::reportTime);
    }

    private static LocalDateTime reportTime(ProductImport report) {
        return report.getReportGeneratedAt() != null ? report.getReportGeneratedAt()
                : LocalDateTime.ofInstant(report.getImportedAt(), StoreTime.ZONE);
    }
}
