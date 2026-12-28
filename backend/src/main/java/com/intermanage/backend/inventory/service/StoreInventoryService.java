package com.intermanage.backend.inventory.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.collector.dto.CollectorFileDtos;
import com.intermanage.backend.collector.repository.CollectorFileLineRepository;
import com.intermanage.backend.collector.service.CollectorFileService;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.inventory.dto.InventoryDtos;
import com.intermanage.backend.inventory.entity.StoreInventory;
import com.intermanage.backend.inventory.mapper.StoreInventoryMapper;
import com.intermanage.backend.inventory.repository.StoreInventoryRepository;

/**
 * Inwentura prowadzona w Mercalys. Należą do niej wszystkie pliki inwentaryzacji sklepu wgrane od początku liczenia do
 * zakończenia (po {@code collector_files.loaded_at}). Zmiana numeru w trakcie działa od następnego pliku, bo makro
 * bierze numer przy zleceniu ({@link InventoryLoadService}).
 */
@Service
public class StoreInventoryService {

    private static final int HISTORY = 100;
    private static final int MAX_PAGE = 200;
    /** Koniec zakresu trwającej inwentury (zapytanie nie sprawdza wtedy pustej wartości). */
    private static final Instant OPEN_END = Instant.parse("9999-01-01T00:00:00Z");
    private static final String ONE_AT_A_TIME = "W sklepie trwa już inwentura. Najpierw ją zakończ.";

    private final StoreInventoryRepository inventories;
    private final CollectorFileService files;
    private final CollectorFileLineRepository lines;
    private final AppUserRepository users;
    private final StoreInventoryMapper mapper;
    private final LiveEvents live;

    public StoreInventoryService(StoreInventoryRepository inventories, CollectorFileService files,
            CollectorFileLineRepository lines, AppUserRepository users, StoreInventoryMapper mapper, LiveEvents live) {
        this.inventories = inventories;
        this.files = files;
        this.lines = lines;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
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
                users.getReferenceById(actorId)));
    }

    @Transactional
    public InventoryDtos.Inventory update(UUID storeId, UUID id, InventoryDtos.SaveRequest request) {
        StoreInventory inventory = find(storeId, id);
        if (!inventory.isOpen()) {
            throw ApiException.conflict("Ta inwentura jest zakończona. Otwórz ją ponownie, żeby coś zmienić.");
        }
        checkStart(request.startedAt());
        inventory.update(request.number(), request.name(), request.startedAt());
        return save(inventory);
    }

    @Transactional
    public InventoryDtos.Inventory close(UUID storeId, UUID id, UUID actorId) {
        StoreInventory inventory = find(storeId, id);
        if (inventory.isOpen()) {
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
        return new InventoryDtos.Details(mapper.toResponse(inventory), found);
    }

    /** Suma po EAN-ie bez zer wiodących; {@code search}: fragment nazwy, EAN-u albo ITM8. */
    @Transactional(readOnly = true)
    public InventoryDtos.Articles articles(UUID storeId, UUID id, String search, int offset, int limit) {
        StoreInventory inventory = find(storeId, id);
        int size = Math.clamp(limit, 1, MAX_PAGE);
        String text = "%" + search.strip().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                + "%";
        Page<CollectorFileLineRepository.Counted> page = lines.countInventory(storeId, inventory.getStartedAt(),
                end(inventory), text, PageRequest.of(Math.max(offset, 0) / size, size));
        if (page.isEmpty()) {
            return new InventoryDtos.Articles(List.of(), page.getTotalElements());
        }
        Map<String, List<InventoryDtos.Part>> parts = lines.findInventoryParts(storeId, inventory.getStartedAt(),
                        end(inventory), page.stream().map(CollectorFileLineRepository.Counted::getCode).toList())
                .stream().collect(Collectors.groupingBy(CollectorFileLineRepository.CountedPart::getCode,
                        Collectors.mapping(part -> new InventoryDtos.Part(part.getFileId(), plain(part.getQuantity())),
                                Collectors.toList())));
        return new InventoryDtos.Articles(page.stream().map(row -> new InventoryDtos.Article(row.getEan(),
                row.getItm8(), row.getName(), plain(row.getQuantity()), parts.getOrDefault(row.getCode(), List.of())))
                .toList(), page.getTotalElements());
    }

    private static Instant end(StoreInventory inventory) {
        return inventory.isOpen() ? OPEN_END : inventory.getClosedAt();
    }

    private static BigDecimal plain(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static void checkStart(Instant startedAt) {
        if (startedAt.isAfter(Instant.now())) {
            throw ApiException.badRequest("Początek liczenia nie może być w przyszłości");
        }
    }

    private InventoryDtos.Inventory save(StoreInventory inventory) {
        StoreInventory saved;
        try {
            saved = inventories.saveAndFlush(inventory);
        } catch (DataIntegrityViolationException e) {
            // Dwie osoby naraz: druga trwająca inwentura sklepu.
            throw ApiException.conflict(ONE_AT_A_TIME);
        }
        live.publish(saved.getStoreId(), "inventory", Map.of("id", saved.getId().toString()));
        return mapper.toResponse(saved);
    }

    private StoreInventory find(UUID storeId, UUID id) {
        return inventories.findById(id).filter(found -> found.getStoreId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono inwentury"));
    }
}
