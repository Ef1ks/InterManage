package com.intermanage.backend.inventory.service;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.component.InventoryMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.collector.dto.CollectorFileDtos;
import com.intermanage.backend.collector.entity.CollectorFile;
import com.intermanage.backend.collector.service.CollectorFileService;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.InventoryFile;
import com.intermanage.backend.inventory.component.InventoryLoads;
import com.intermanage.backend.inventory.entity.StoreInventory;
import com.intermanage.backend.store.service.StoreProtoSettingsService;

/**
 * Plik inwentaryzacji wczytany do trwającej inwentury na komputerze sklepu ({@link InventoryMacro}): plik idzie do
 * kolejki plików sklepu, a makro do kolejki makr (w sklepie jedno takie naraz). Każdy plik wchodzi raz, co pilnuje
 * {@link InventoryLoads}.
 */
@Service
public class InventoryLoadService {

    private static final int TITLE = 200;
    /** Liczba kopii z poprzedniego makra (bez wydruku: brak PDFPRINTALL). */
    private static final Pattern COPIES = Pattern.compile("(?m)^PDFPRINTALL\\|[^|\\r\\n]*\\|\\d+\\|(\\d+)\\s*$");

    private final StoreInventoryService inventories;
    private final CollectorFileService files;
    private final InventoryLoads loads;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreProtoSettingsService protoSettings;

    public InventoryLoadService(StoreInventoryService inventories, CollectorFileService files, InventoryLoads loads,
            AgentMacroService macros, AgentMacroJobRepository jobs, StoreProtoSettingsService protoSettings) {
        this.inventories = inventories;
        this.files = files;
        this.loads = loads;
        this.macros = macros;
        this.jobs = jobs;
        this.protoSettings = protoSettings;
    }

    /** Ze strony: „Wgraj do Mercalys” i „Spróbuj ponownie”. */
    @Transactional
    public AgentMacroApi.Job load(UUID storeId, UUID fileId, CollectorFileDtos.LoadRequest request, UUID userId,
            String username) {
        return start(storeId, fileId, request.copies(), request.agentId(), request.confirmed(), userId, username, "");
    }

    /**
     * Z kolektora po wysłaniu listy. Plik wgrany już wcześniej (powtórzona wysyłka po urwanym potwierdzeniu) nie idzie
     * drugi raz.
     */
    @Transactional
    public void fromCollector(UUID storeId, UUID fileId, int copies, String collector) {
        if (files.lockInventory(storeId, fileId).getStatus() == CollectorFile.Status.WAITING) {
            start(storeId, fileId, copies, null, false, null, collector == null ? "" : collector,
                    collector == null ? "" : " · " + collector);
        }
    }

    /** „Spróbuj ponownie” przy ostatnich makrach: ten sam plik i ta sama liczba kopii. */
    @Transactional
    public AgentMacroApi.Job retry(UUID storeId, UUID jobId, UUID userId, String username) {
        AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId)
                .filter(found -> found.getKind() == AgentMacroKind.INVENTORY_LOAD)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono makra"));
        Matcher copies = COPIES.matcher(job.getMacro() == null ? "" : job.getMacro());
        return start(storeId, files.inventoryByFileName(storeId, job.getReference()),
                copies.find() ? Integer.parseInt(copies.group(1)) : 0, null, false, userId, username, "");
    }

    private AgentMacroApi.Job start(UUID storeId, UUID fileId, int copies, UUID agentId, boolean confirmed,
            UUID userId, String username, String suffix) {
        if (copies < 0 || copies > InventoryMacro.MAX_COPIES) {
            throw ApiException.badRequest("Liczba kopii od 0 do " + InventoryMacro.MAX_COPIES);
        }
        // Blokada pozycji: dwa kliknięcia naraz nie wczytają pliku dwa razy.
        CollectorFile file = files.lockInventory(storeId, fileId);
        StoreInventory inventory = inventories.open(storeId).orElseThrow(() -> ApiException.conflict(
                "Nie ma trwającej inwentury. Wpisz jej numer: Magazyn i dane, Inwentaryzacja."));
        if (file.getStatus() == CollectorFile.Status.LOADED) {
            if (file.getLoadedAt().isBefore(inventory.getStartedAt())) {
                throw ApiException.conflict("Ten plik wgrano przed początkiem trwającej inwentury");
            }
            switch (loads.find(storeId, file.getFileName()).again()) {
                case BLOCKED -> throw ApiException.conflict("Ta inwentaryzacja jest już wczytana albo właśnie się "
                        + "wczytuje. Drugi raz policzyłaby towar podwójnie.");
                case CONFIRM -> {
                    if (!confirmed) {
                        throw ApiException.conflict("Ten plik mógł już wejść do Mercalys. Sprawdź to w inwenturze "
                                + "i potwierdź na stronie: Magazyn i dane, Inwentaryzacja.");
                    }
                }
                case ALLOWED -> {
                }
            }
        } else {
            files.queueInventory(file, username, userId);
        }
        String macro;
        try {
            macro = InventoryMacro.build(file.getFileName(), protoSettings.get(storeId).folderPath(),
                    inventory.getNumber(), copies);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        String title = "Inwentaryzacja " + InventoryFile.station(file.getFileName()) + " do inwentury "
                + inventory.getNumber() + (copies > 0 ? " · wydruk " + copies + " kop." : " · bez wydruku") + suffix;
        AgentMacroApi.Job job = macros.inventory(storeId,
                title.length() <= TITLE ? title : title.substring(0, TITLE - 1) + "…", macro, file.getFileName(),
                agentId, userId);
        files.changed(storeId, fileId);
        return job;
    }
}
