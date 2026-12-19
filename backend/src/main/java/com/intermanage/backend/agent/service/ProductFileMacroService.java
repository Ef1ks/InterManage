package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.component.ProductFileMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.entity.ProductFileExport;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.entity.StoreFileQueueItem;
import com.intermanage.backend.store.repository.StoreFileQueueRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;

/**
 * Plik nowych i zmienionych artykułów, który agent właśnie zapisał w folderze sklepu, od razu wczytuje makro na
 * komputerze sklepu (wybór komputera, odliczanie i jedno makro naraz jak przy makrach z przeglądarki). Liczy się tylko
 * zapis agenta: plik wrzucony do folderu ręcznie albo zapisany z przeglądarki makra nie uruchamia.
 *
 * <p>Pliki zapisane w odstępie {@code app.agent.product-file-macro.delay} (np. dostawa z bazy: 538 i 88110) wczytuje
 * jedno makro, a zapisane w trakcie innego makra sklepu czekają na jego koniec, najwyżej {@link #MAX_WAIT}.
 */
@Service
public class ProductFileMacroService {

    private static final Logger log = LoggerFactory.getLogger(ProductFileMacroService.class);
    /** Dłużej czekający plik ktoś zwykle wczytał już ręcznie (najdłuższe makro, kody MEA, trwa do 6 godzin). */
    static final Duration MAX_WAIT = Duration.ofHours(7);
    /** „Przed chwilą zapisany plik” w pytaniu przeglądarki ({@link #expected}). */
    private static final Duration RECENT = Duration.ofMinutes(5);

    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentService agents;
    private final StoreAgentFeatureService features;
    private final StoreFileQueueRepository queue;
    private final DataEntryProductFileService productFiles;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final Duration delay;

    public ProductFileMacroService(AgentMacroService macros, AgentMacroJobRepository jobs, StoreAgentService agents,
            StoreAgentFeatureService features,
            StoreFileQueueRepository queue, DataEntryProductFileService productFiles, LiveEvents live,
            TransactionTemplate transaction,
            @Value("${app.agent.product-file-macro.enabled:true}") boolean enabled,
            @Value("${app.agent.product-file-macro.delay:PT10S}") Duration delay) {
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.features = features;
        this.queue = queue;
        this.productFiles = productFiles;
        this.live = live;
        this.transaction = transaction;
        this.enabled = enabled;
        this.delay = delay;
    }

    /**
     * W transakcji zapisu: plik czeka na makro (zostaje w bazie, więc restart serwera go nie gubi). Sklep, w którym
     * żaden komputer nie ma jeszcze odtwarzacza z potrzebnymi poleceniami, wczytuje pliki jak dotąd, ręcznie.
     */
    @EventListener
    public void onSaved(StoreFileQueueService.FileSavedByAgent event) {
        if (!enabled || !DefaultFolders.PRODUCT_FILE.equals(event.folderKey())
                || !on(event.storeId())
                || !macros.anyPlayer(event.storeId(), ProductFileMacro.PLAYER_MINOR)) {
            return;
        }
        StoreFileQueueItem item = queue.findById(event.id()).orElseThrow();
        ProductFileExport export = productFiles.exported(event.storeId(), item.getFileName(), item.getContent())
                .orElse(null);
        if (export != null && ProductFileMacro.supplierCode(export.getSupplierCode()) != null) {
            queue.requestMacro(event.id(), export.getId());
            // Kolejka w nagłówku pokazuje czekający plik od razu, a nie dopiero, gdy makro ruszy.
            live.publish(event.storeId(), "agent-macro", Map.of("id", event.id(), "kind",
                    AgentMacroKind.PRODUCT_FILES.name(), "status", "WAITING"));
        } else if (item.getCreatedBy() != null) {
            live.publish(event.storeId(), "agent-macro", Map.of("id", event.id(), "kind",
                    AgentMacroKind.PRODUCT_FILES.name(), "status", "NO_SUPPLIER", "userId", item.getCreatedBy().getId(),
                    "message", item.getFileName()));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterSaved(StoreFileQueueService.FileSavedByAgent event) {
        if (enabled && DefaultFolders.PRODUCT_FILE.equals(event.folderKey())) {
            later(event.storeId());
        }
    }

    /** Koniec makra sklepu: artykuły z plików, które wczytało, i pliki zapisane w jego trakcie. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() == AgentMacroKind.PRODUCT_FILES && event.status() == AgentMacroStatus.DONE) {
            Thread.ofVirtual().name("product-file-drafts-" + event.storeId()).start(() -> {
                try {
                    transaction.executeWithoutResult(status -> addDrafts(event.storeId(), event.jobId()));
                } catch (RuntimeException e) {
                    log.warn("Nie udało się dodać do bazy artykułów wczytanych na komputerze sklepu {}",
                            event.storeId(), e);
                }
            });
        }
        if (enabled) {
            later(event.storeId());
        }
    }

    /**
     * Makro wczytało wszystkie pliki, a stanęło dopiero na powrocie dostawców bazy na Pochodz. 1: po przywróceniu nowe
     * artykuły trafiają do bazy jak po udanym makrze.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterSuppliersRestored(AgentMacroService.SuppliersRestored event) {
        Thread.ofVirtual().name("product-file-restored-" + event.storeId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> event.jobIds().stream()
                        .map(id -> jobs.findByIdAndStoreId(id, event.storeId()).orElseThrow())
                        .filter(job -> job.getStatus() == AgentMacroStatus.FAILED && job.getStepsDone() != null
                                && job.getStepsDone() == job.getStepsTotal())
                        .forEach(job -> addDrafts(event.storeId(), job.getId())));
            } catch (RuntimeException e) {
                log.warn("Nie udało się dodać do bazy artykułów wczytanych na komputerze sklepu {}", event.storeId(),
                        e);
            }
        });
        if (enabled) {
            later(event.storeId());
        }
    }

    /** Automat wyłączony w sklepie: czekające pliki zostają do wczytania ręcznie. */
    @EventListener
    public void onSwitchedOff(StoreAgentFeatureService.SwitchedOff event) {
        if (event.feature() == AgentFeature.PRODUCT_FILE_MACRO) {
            queue.cancelWaitingForMacro(event.storeId());
        }
    }

    private boolean on(UUID storeId) {
        return features.isOn(storeId, AgentFeature.PRODUCT_FILE_MACRO);
    }

    private void later(UUID storeId) {
        Thread.ofVirtual().name("product-file-macro-" + storeId).start(() -> {
            try {
                Thread.sleep(delay);
                transaction.executeWithoutResult(status -> dispatch(storeId));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                // W sklepie ruszyło właśnie inne makro: pliki dalej czekają i ruszą po jego końcu.
                log.info("Makro nowych artykułów sklepu {} jeszcze nie ruszyło: {}", storeId, e.getMessage());
            }
        });
    }

    private void dispatch(UUID storeId) {
        if (!on(storeId)) {
            return;
        }
        List<StoreFileQueueRepository.MacroFile> files = queue.lockWaitingForMacro(storeId,
                (int) MAX_WAIT.toMinutes());
        if (files.isEmpty()) {
            return;
        }
        run(storeId, files, files.getLast().getCreatedBy());
    }

    /**
     * Czy plik zapisany przed chwilą wczyta komputer sklepu: wtedy nikogo nie trzeba pytać o nowe artykuły, bo doda je
     * koniec makra ({@link #addDrafts}). Plik, którego agent jeszcze nie zapisał, liczy się, gdy agent jest online.
     */
    @Transactional(readOnly = true)
    public boolean expected(UUID storeId, String fileName) {
        if (!enabled || !agents.enabled(storeId) || !on(storeId)
                || !macros.anyPlayer(storeId, ProductFileMacro.PLAYER_MINOR)) {
            return false;
        }
        StoreFileQueueItem item = queue.findFirstByStoreIdAndFolderKeyAndFileNameOrderByCreatedAtDesc(storeId,
                DefaultFolders.PRODUCT_FILE, fileName).orElse(null);
        if (item == null || item.getRemovedAt() != null || item.getCreatedAt().isBefore(Instant.now().minus(RECENT))) {
            return false;
        }
        if (item.getSavedAt() != null) {
            return queue.countMacroRequested(item.getId()) > 0;
        }
        return agents.status(storeId).active() && productFiles.exported(storeId, fileName, item.getContent())
                .filter(export -> ProductFileMacro.supplierCode(export.getSupplierCode()) != null).isPresent();
    }

    /** Pliki czekające na makro do kolejki w nagłówku; {@code null}, gdy nic nie czeka. */
    @Transactional(readOnly = true)
    public AgentMacroApi.WaitingFiles waiting(UUID storeId) {
        if (!enabled) {
            return null;
        }
        List<StoreFileQueueRepository.WaitingFile> files = queue.findWaitingForMacro(storeId,
                (int) MAX_WAIT.toMinutes());
        if (files.isEmpty()) {
            return null;
        }
        return new AgentMacroApi.WaitingFiles(files.size(), files.getFirst().getRequestedAt(),
                files.getLast().getRequestedBy(),
                files.stream().map(StoreFileQueueRepository.WaitingFile::getFileName).distinct().toList());
    }

    /** Makro się nie udało, a pliki wczytał człowiek: artykuły dodaje tak samo jak udane makro. */
    public void loadedByHand(UUID storeId, UUID jobId) {
        transaction.executeWithoutResult(status -> {
            unfinished(storeId, jobId);
            addDrafts(storeId, jobId);
        });
    }

    private AgentMacroJob unfinished(UUID storeId, UUID jobId) {
        AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId)
                .filter(found -> found.getKind() == AgentMacroKind.PRODUCT_FILES)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono makra"));
        if (job.getStatus() == AgentMacroStatus.OFFERED || job.getStatus() == AgentMacroStatus.RUNNING
                || job.getStatus() == AgentMacroStatus.DONE || queue.findMacroFiles(jobId).isEmpty()) {
            throw ApiException.conflict("Te pliki są już wczytane albo wczytuje je inne makro");
        }
        return job;
    }

    /** Nowe artykuły z plików makra zostają szkicami do kolejnego raportu kartoteki (jak „Tak” w przeglądarce). */
    private void addDrafts(UUID storeId, UUID jobId) {
        AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId).orElseThrow();
        Map<String, UUID> latest = new LinkedHashMap<>();
        queue.findMacroFiles(jobId).forEach(file -> latest.put(file.getFileName(), file.getExportId()));
        List<UUID> created = new ArrayList<>();
        Set<String> eans = new LinkedHashSet<>();
        // Bez osoby: pliki automatu dostaw z bazy.
        UUID userId = job.getCreatedBy() == null ? null : job.getCreatedBy().getId();
        for (ProductFileExport export : productFiles.exported(latest.values())) {
            productFiles.confirm(storeId, export, userId).ifPresent(result -> created.addAll(result.createdIds()));
            export.getArticles().forEach(article -> eans.add(article.split(";", 2)[0]));
        }
        if (userId != null) {
            live.publish(storeId, "agent-macro", Map.of("id", jobId, "kind", AgentMacroKind.PRODUCT_FILES.name(),
                    "status", "DRAFTS", "userId", userId, "draftIds", created, "eans", eans));
        }
    }

    /** Ponowne wczytanie plików makra, które nie doszło do końca (np. żaden komputer nie był wolny). */
    public AgentMacroApi.Job retry(UUID storeId, UUID jobId, UUID userId) {
        return transaction.execute(status -> {
            unfinished(storeId, jobId);
            return run(storeId, queue.findMacroFiles(jobId), userId);
        });
    }

    /**
     * Wznowienie od pliku, na którym makro stanęło: wcześniejsze pliki są już w Mercalys. Wszystkie pliki przechodzą do
     * nowego makra, więc po jego końcu nowe artykuły ze wszystkich trafiają do bazy.
     */
    public AgentMacroApi.Job resume(UUID storeId, UUID jobId, UUID userId) {
        return transaction.execute(status -> {
            unfinished(storeId, jobId);
            List<UUID> files = queue.findMacroFiles(jobId).stream().map(StoreFileQueueRepository.MacroFile::getId)
                    .toList();
            AgentMacroApi.Job job = macros.resume(storeId, jobId, userId);
            queue.assignMacro(files, job.id());
            return job;
        });
    }

    private AgentMacroApi.Job run(UUID storeId, List<StoreFileQueueRepository.MacroFile> files, UUID userId) {
        String folder = agents.folders(storeId).get(DefaultFolders.PRODUCT_FILE);
        Map<UUID, ProductFileExport> exports = productFiles.exported(files.stream()
                .map(StoreFileQueueRepository.MacroFile::getExportId).toList()).stream()
                .collect(Collectors.toMap(ProductFileExport::getId, Function.identity()));
        // Ten sam plik zapisany ponownie leży w folderze raz, w nowszej wersji.
        Map<String, ProductFileMacro.File> byPath = new LinkedHashMap<>();
        for (StoreFileQueueRepository.MacroFile file : files) {
            String path = ProductFileMacro.path(folder, file.getFileName());
            ProductFileExport export = exports.get(file.getExportId());
            byPath.put(path, new ProductFileMacro.File(path, export.getSupplierCode(), export.getArticles()));
        }
        AgentMacroApi.Job job = macros.productFiles(storeId, List.copyOf(byPath.values()), userId);
        queue.assignMacro(files.stream().map(StoreFileQueueRepository.MacroFile::getId).toList(), job.id());
        return job;
    }
}
