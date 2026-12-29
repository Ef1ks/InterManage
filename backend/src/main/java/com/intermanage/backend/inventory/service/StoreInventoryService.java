package com.intermanage.backend.inventory.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.collector.dto.CollectorFileDtos;
import com.intermanage.backend.collector.repository.CollectorFileLineRepository;
import com.intermanage.backend.collector.service.CollectorFileService;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.inventory.component.InventoryComparison;
import com.intermanage.backend.inventory.component.InventoryComparisonPdf;
import com.intermanage.backend.inventory.dto.InventoryDtos;
import com.intermanage.backend.inventory.entity.StoreInventory;
import com.intermanage.backend.inventory.mapper.StoreInventoryMapper;
import com.intermanage.backend.inventory.repository.StoreInventoryRepository;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Inwentura prowadzona w Mercalys. Należą do niej wszystkie pliki inwentaryzacji sklepu wgrane od początku liczenia do
 * zakończenia (po {@code collector_files.loaded_at}). Zmiana numeru w trakcie działa od następnego pliku, bo makro
 * bierze numer przy zleceniu ({@link InventoryLoadService}).
 */
@Service
public class StoreInventoryService {

    private static final int HISTORY = 100;
    private static final int MAX_PAGE = 200;
    private static final int MAX_DAYS_AHEAD = 60;
    /** Koniec zakresu trwającej inwentury (zapytanie nie sprawdza wtedy pustej wartości). */
    private static final Instant OPEN_END = Instant.parse("9999-01-01T00:00:00Z");
    private static final String ONE_AT_A_TIME = "W sklepie trwa już inwentura. Najpierw ją zakończ.";

    private final StoreInventoryRepository inventories;
    private final CollectorFileService files;
    private final CollectorFileLineRepository lines;
    private final AppUserRepository users;
    private final StoreInventoryMapper mapper;
    private final LiveEvents live;
    private final InventorySnapshotService snapshots;
    private final NomenclatureRepository nomenclatures;
    private final StoreRepository stores;
    private final InventoryComparisonPdf pdf;

    public StoreInventoryService(StoreInventoryRepository inventories, CollectorFileService files,
            CollectorFileLineRepository lines, AppUserRepository users, StoreInventoryMapper mapper, LiveEvents live,
            InventorySnapshotService snapshots, NomenclatureRepository nomenclatures, StoreRepository stores,
            InventoryComparisonPdf pdf) {
        this.inventories = inventories;
        this.files = files;
        this.lines = lines;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.snapshots = snapshots;
        this.nomenclatures = nomenclatures;
        this.stores = stores;
        this.pdf = pdf;
    }

    @Transactional(readOnly = true)
    public List<InventoryDtos.Inventory> list(UUID storeId) {
        return inventories.findLatest(storeId, Limit.of(HISTORY)).stream().map(mapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public Optional<StoreInventory> open(UUID storeId) {
        return inventories.findOpen(storeId);
    }

    @Transactional(readOnly = true)
    public InventoryDtos.Current current(UUID storeId) {
        return new InventoryDtos.Current(inventories.findOpen(storeId).map(mapper::toResponse).orElse(null));
    }

    /** „48 testowa-inw” na ekran kolektora; puste, gdy żadna nie trwa. */
    @Transactional(readOnly = true)
    public String label(UUID storeId) {
        return inventories.findOpen(storeId).map(found -> found.getNumber()
                + (found.getName() == null ? "" : " " + found.getName())).orElse("");
    }

    @Transactional
    public InventoryDtos.Inventory create(UUID storeId, InventoryDtos.SaveRequest request, UUID actorId) {
        if (inventories.findOpen(storeId).isPresent()) {
            throw ApiException.conflict(ONE_AT_A_TIME);
        }
        checkStart(request.startedAt());
        return save(new StoreInventory(storeId, request.number(), request.name(), request.startedAt(),
                stockDate(request), users.getReferenceById(actorId)), true);
    }

    @Transactional
    public InventoryDtos.Inventory update(UUID storeId, UUID id, InventoryDtos.SaveRequest request) {
        StoreInventory inventory = find(storeId, id);
        if (!inventory.isOpen()) {
            throw ApiException.conflict("Ta inwentura jest zakończona. Otwórz ją ponownie, żeby coś zmienić.");
        }
        checkStart(request.startedAt());
        LocalDate stockDate = stockDate(request);
        boolean moved = !stockDate.equals(inventory.getStockDate());
        inventory.update(request.number(), request.name(), request.startedAt(), stockDate);
        if (moved) {
            snapshots.reattach(inventory);
        }
        return save(inventory, moved);
    }

    @Transactional
    public InventoryDtos.Inventory close(UUID storeId, UUID id, UUID actorId) {
        StoreInventory inventory = find(storeId, id);
        if (inventory.isOpen()) {
            // Po zakończeniu Mercalys wyrównuje stany do policzonych, więc następny raport skasowałby różnice.
            snapshots.freezeOnClose(inventory);
            inventory.close(users.getReferenceById(actorId));
        }
        return save(inventory);
    }

    @Transactional
    public InventoryDtos.Inventory reopen(UUID storeId, UUID id) {
        StoreInventory inventory = find(storeId, id);
        if (!inventory.isOpen()) {
            if (inventories.findOpen(storeId).isPresent()) {
                throw ApiException.conflict(ONE_AT_A_TIME);
            }
            inventory.reopen();
            snapshots.releaseClosing(inventory);
        }
        return save(inventory);
    }

    @Transactional
    public InventoryDtos.Inventory freeze(UUID storeId, UUID id) {
        StoreInventory inventory = find(storeId, id);
        if (!inventory.isOpen()) {
            throw ApiException.conflict("Ta inwentura jest zakończona.");
        }
        if (inventory.getSnapshot() == null && !snapshots.freeze(inventory, false)) {
            throw ApiException.conflict("Sklep nie ma jeszcze kartoteki. Najpierw wgraj raport w Imporcie danych.");
        }
        return save(inventory);
    }

    @Transactional(readOnly = true)
    public InventoryDtos.Details details(UUID storeId, UUID id) {
        StoreInventory inventory = find(storeId, id);
        List<CollectorFileDtos.Response> found = new ArrayList<>();
        if (inventory.isOpen()) {
            found.addAll(files.waitingInventories(storeId));
        }
        found.addAll(files.loadedInventories(storeId, inventory.getStartedAt(), end(inventory)));
        return new InventoryDtos.Details(mapper.toResponse(inventory), snapshots.reportAt(inventory), found);
    }

    @Transactional(readOnly = true)
    public InventoryDtos.Articles articles(UUID storeId, UUID id, InventoryDtos.Filter filter, int offset, int limit) {
        StoreInventory inventory = find(storeId, id);
        List<InventoryComparison.Row> found = InventoryComparison.filter(rows(inventory), filter);
        List<InventoryComparison.Row> page = found.stream().skip(Math.max(offset, 0))
                .limit(Math.clamp(limit, 1, MAX_PAGE)).toList();
        List<String> codes = page.stream().filter(row -> row.counted() != null).map(InventoryComparison.Row::code)
                .toList();
        Map<String, List<InventoryDtos.Part>> parts = codes.isEmpty() ? Map.of()
                : lines.findInventoryParts(storeId, inventory.getStartedAt(), end(inventory), codes).stream()
                        .collect(Collectors.groupingBy(CollectorFileLineRepository.CountedPart::getCode,
                                Collectors.mapping(part -> new InventoryDtos.Part(part.getFileId(),
                                        InventoryComparison.plain(part.getQuantity())), Collectors.toList())));
        return new InventoryDtos.Articles(page.stream()
                .map(row -> mapper.toArticle(row, parts.getOrDefault(row.code(), List.of()))).toList(),
                found.size(), InventoryComparison.summary(found));
    }

    @Transactional(readOnly = true)
    public List<InventoryDtos.NomenclatureResult> nomenclatures(UUID storeId, UUID id) {
        return InventoryComparison.byNomenclature(rows(find(storeId, id)), names(storeId));
    }

    @Transactional(readOnly = true)
    public byte[] pdf(UUID storeId, UUID id, InventoryDtos.Filter filter, String printedBy) {
        StoreInventory inventory = find(storeId, id);
        List<InventoryComparison.Row> found = InventoryComparison.filter(rows(inventory), filter);
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        return pdf.pdf(new InventoryComparisonPdf.Sheet(store.getNumber() + " " + store.getName(),
                inventory.getNumber(), inventory.getName(), snapshots.reportAt(inventory),
                inventory.getSnapshot() != null, filter, names(storeId), found, printedBy));
    }

    private List<InventoryComparison.Row> rows(StoreInventory inventory) {
        return InventoryComparison.rows(snapshots.compare(inventory, inventory.getStartedAt(), end(inventory)));
    }

    private Map<String, String> names(UUID storeId) {
        return nomenclatures.findAllByStore(storeId).stream()
                .collect(Collectors.toMap(Nomenclature::getCode,
                        item -> item.getName().replaceFirst("^\\d+_", "").strip(), (first, second) -> first));
    }

    private static Instant end(StoreInventory inventory) {
        return inventory.isOpen() ? OPEN_END : inventory.getClosedAt();
    }

    private static LocalDate stockDate(InventoryDtos.SaveRequest request) {
        LocalDate date = request.stockDate() != null ? request.stockDate()
                : LocalDate.ofInstant(request.startedAt(), StoreTime.ZONE);
        if (date.isAfter(LocalDate.now(StoreTime.ZONE).plusDays(MAX_DAYS_AHEAD))) {
            throw ApiException.badRequest("Dzień zatrzymania stanów jest za daleko. Sprawdź datę.");
        }
        return date;
    }

    private static void checkStart(Instant startedAt) {
        if (startedAt.isAfter(Instant.now())) {
            throw ApiException.badRequest("Początek liczenia nie może być w przyszłości");
        }
    }

    private InventoryDtos.Inventory save(StoreInventory inventory) {
        return save(inventory, false);
    }

    /** {@code freeze}: zatrzymuje stany od razu, gdy raport z wybranego dnia już jest. */
    private InventoryDtos.Inventory save(StoreInventory inventory, boolean freeze) {
        StoreInventory saved;
        try {
            saved = inventories.saveAndFlush(inventory);
        } catch (DataIntegrityViolationException e) {
            // Dwie osoby naraz: druga trwająca inwentura sklepu.
            throw ApiException.conflict(ONE_AT_A_TIME);
        }
        if (freeze) {
            snapshots.freezeWhenReady(saved);
        }
        live.publish(saved.getStoreId(), "inventory", Map.of("id", saved.getId().toString()));
        return mapper.toResponse(saved);
    }

    private StoreInventory find(UUID storeId, UUID id) {
        return inventories.findById(id).filter(found -> found.getStoreId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono inwentury"));
    }
}
