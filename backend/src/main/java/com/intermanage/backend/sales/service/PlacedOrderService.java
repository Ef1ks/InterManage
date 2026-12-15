package com.intermanage.backend.sales.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.sales.component.PlacedOrderParser;
import com.intermanage.backend.sales.dto.ParsedPlacedOrders;
import com.intermanage.backend.sales.dto.PlacedOrderImportResponse;
import com.intermanage.backend.sales.entity.PlacedOrderImport;
import com.intermanage.backend.sales.entity.PlacedOrderLine;
import com.intermanage.backend.sales.mapper.PlacedOrderMapper;
import com.intermanage.backend.sales.repository.PlacedOrderImportRepository;
import com.intermanage.backend.sales.repository.PlacedOrderLineRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Złożone zamówienia sklepu z raportu Mercalys. Obowiązuje ostatnio wgrany plik (okres wybiera się w Mercalys),
 * a usunięty nie odkrywa poprzedniego, żeby stare zamówienia nie wróciły po cichu.
 */
@Service
public class PlacedOrderService {

    private static final Logger log = LoggerFactory.getLogger(PlacedOrderService.class);

    private final PlacedOrderImportRepository imports;
    private final PlacedOrderLineRepository lines;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final PlacedOrderParser parser;
    private final PlacedOrderMapper mapper;

    public PlacedOrderService(PlacedOrderImportRepository imports, PlacedOrderLineRepository lines,
            StoreRepository stores, AppUserRepository users, PlacedOrderParser parser, PlacedOrderMapper mapper) {
        this.imports = imports;
        this.lines = lines;
        this.stores = stores;
        this.users = users;
        this.parser = parser;
        this.mapper = mapper;
    }

    /** Zamówione ilości do sprawdzania artykułów kartoteki. */
    public record Ordered(Map<String, BigDecimal> byItm8, Map<String, BigDecimal> byEan) {

        /**
         * Zamówiona ilość albo {@code null}. Po ITM8, a gdy artykuł zmienił ITM8, po EAN-ie producenta (kody od 2
         * nadaje sklep i wracają do obiegu przy innym towarze, więc się nie liczą).
         */
        public BigDecimal quantity(String itm8, String ean) {
            BigDecimal quantity = byItm8.get(itm8);
            return quantity != null || ean == null ? quantity : byEan.get(ean);
        }
    }

    @Transactional(readOnly = true)
    public Optional<PlacedOrderImportResponse> current(UUID storeId) {
        return newest(storeId).map(mapper::toResponse);
    }

    @Transactional(readOnly = true)
    public Ordered ordered(UUID storeId) {
        Map<String, BigDecimal> byItm8 = new HashMap<>();
        Map<String, BigDecimal> byEan = new HashMap<>();
        newest(storeId).ifPresent(current -> lines.findByOrderImportId(current.getId()).forEach(line -> {
            byItm8.put(line.getItm8(), line.getQuantity());
            if (line.getEan() != null && !line.getEan().startsWith("2")) {
                byEan.merge(line.getEan(), line.getQuantity(), BigDecimal::add);
            }
        }));
        return new Ordered(byItm8, byEan);
    }

    @Transactional
    public PlacedOrderImportResponse importReport(UUID storeId, MultipartFile file, UUID userId) {
        if (file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik do importu");
        }
        String fileName = file.getOriginalFilename() != null
                ? Path.of(file.getOriginalFilename()).getFileName().toString() : "zamowienia.xlsx";
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".xlsx") && !lowerName.endsWith(".xlsm")) {
            throw ApiException.badRequest("Obsługujemy pliki .xlsx i .xlsm. Plik .xls zapisz w Excelu jako .xlsx.");
        }
        ParsedPlacedOrders report = parse(file);
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        if (!store.hasNumber(report.storeNumber())) {
            throw ApiException.conflict("To zamówienia sklepu " + report.storeNumber() + ", a wybrany jest sklep "
                    + store.getNumber() + " (" + store.getName() + "). Przełącz sklep albo wgraj właściwy plik.");
        }
        PlacedOrderImport saved = imports.saveAndFlush(new PlacedOrderImport(store, fileName, report.generatedAt(),
                report.periodFrom(), report.periodTo(), report.lines().size(), users.getReferenceById(userId)));
        lines.saveAll(report.lines().stream()
                .map(line -> new PlacedOrderLine(saved, line.itm8(), line.ean(), line.quantity())).toList());
        log.info("Import zamówień do sklepu {} z {}: {} artykułów", storeId, fileName, report.lines().size());
        return mapper.toResponse(saved);
    }

    @Transactional
    public void remove(UUID storeId, UUID id, UUID userId) {
        PlacedOrderImport orderImport = find(storeId, id);
        if (!orderImport.isRemoved()) {
            orderImport.remove(users.getReferenceById(userId));
        }
    }

    @Transactional
    public void restore(UUID storeId, UUID id) {
        find(storeId, id).restore();
    }

    private PlacedOrderImport find(UUID storeId, UUID id) {
        return imports.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono wgranych zamówień"));
    }

    private Optional<PlacedOrderImport> newest(UUID storeId) {
        return imports.findFirstByStoreIdOrderByImportedAtDesc(storeId)
                .filter(orderImport -> !orderImport.isRemoved());
    }

    private ParsedPlacedOrders parse(MultipartFile file) {
        Path temp = null;
        try {
            temp = Files.createTempFile("placed-orders-", ".xlsx");
            file.transferTo(temp);
            return parser.parse(temp);
        } catch (InvalidReportException e) {
            throw ApiException.badRequest(e.getMessage())
                    .withProperty("rowErrors", e.errors())
                    .withProperty("rowErrorCount", e.errorCount());
        } catch (IOException e) {
            log.warn("Nie udało się odczytać pliku zamówień", e);
            throw ApiException.badRequest("Nie udało się odczytać pliku. Sprawdź, czy nie jest uszkodzony.");
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.warn("Nie udało się usunąć pliku tymczasowego {}", temp, e);
                }
            }
        }
    }
}
