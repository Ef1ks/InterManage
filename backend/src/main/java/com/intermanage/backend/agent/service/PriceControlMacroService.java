package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.PriceControlFile;
import com.intermanage.backend.dataentry.component.PriceControlMacro;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.repository.DataEntryPriceControlFileRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.entity.StoreFileQueueItem;
import com.intermanage.backend.store.repository.StoreFileQueueRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;

/**
 * Zmiana cen, która pojawiła się w folderze sklepu (zapisał ją agent albo główny agent zobaczył ją w folderze), sama
 * wchodzi do Mercalys: makro idzie na komputer preferowany (sklep bez preferowanego: dowolny wolny, jak inne makra), okno
 * agenta pokazuje zapowiedź i rusza po {@link AgentMacroService#COUNTDOWN_SECONDS} s bez ruchu.
 *
 * <p>Gdy komputer jest wyłączony, zablokowany albo zajęty innym makrem, zmiana czeka w bazie, najwyżej
 * {@link DataEntryPriceControlFile#MACRO_WAIT}; po „Anuluj” kolejna próba jest po {@link #RETRY_AFTER}. Wczytanie
 * potwierdza jak dotąd folder (końcówka .TraiteN), więc zmiana wprowadzona w tym czasie ręcznie wypada z kolejki.
 *
 * <p>Historia Mercalys pokazuje tylko datę i minutę, a makro bierze pierwszy (najnowszy) wiersz z minutą pliku albo
 * następną. Plik, po którym w tej albo następnej minucie powstał inny, nie idzie więc do makra, tylko zapisuje się
 * ponownie z nową godziną, gdy przez pełną minutę nie było innej zmiany ({@link #putAside}). Udane makro, po którym
 * program sklepu pliku nie przetworzył, też kończy się ponownym zapisem, a po drugim takim {@link NotLoaded}.
 */
@Service
public class PriceControlMacroService {

    private static final Logger log = LoggerFactory.getLogger(PriceControlMacroService.class);
    static final Duration RETRY_AFTER = Duration.ofMinutes(10);
    /** Plik zobaczony w folderze liczy się tylko świeży: starszy mógł zostać celowo albo ma już nowsze ceny. */
    private static final Duration FRESH_IN_FOLDER = Duration.ofMinutes(30);

    /** Zmiana nazwy w folderze dochodzi do serwera najpóźniej z przeglądem agenta (co 5 minut). */
    static final Duration SEEN_AFTER = Duration.ofMinutes(7);
    /** Starszych makr już nie sprawdzamy: ktoś mógł w tym czasie zmienić ceny ręcznie. */
    private static final Duration CHECK_WINDOW = Duration.ofHours(1);
    private static final int MAX_RESAVES = 1;
    private static final String PROTO_LABEL = "Protokoły, zmiany cen, etykiety i zamówienia";
    private static final DateTimeFormatter NAME_MINUTE = DateTimeFormatter.ofPattern("uuuuMMdd_HHmm");

    /** Zmiana cen nie weszła do programu sklepu mimo udanych makr i ponownego zapisu. */
    public record NotLoaded(UUID storeId, UUID fileId) {
    }

    private final StoreFileQueueService fileQueue;
    private final ApplicationEventPublisher events;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentService agents;
    private final StoreAgentFeatureService features;
    private final StoreFileQueueRepository queue;
    private final DataEntryPriceControlFileRepository files;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final Duration delay;

    public PriceControlMacroService(AgentMacroService macros, AgentMacroJobRepository jobs, StoreAgentService agents,
            StoreAgentFeatureService features,
            StoreFileQueueRepository queue, DataEntryPriceControlFileRepository files, LiveEvents live,
            TransactionTemplate transaction, StoreFileQueueService fileQueue, ApplicationEventPublisher events,
            @Value("${app.agent.price-control-macro.enabled:true}") boolean enabled,
            @Value("${app.agent.price-control-macro.delay:PT2S}") Duration delay) {
        this.fileQueue = fileQueue;
        this.events = events;
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.features = features;
        this.queue = queue;
        this.files = files;
        this.live = live;
        this.transaction = transaction;
        this.enabled = enabled;
        this.delay = delay;
    }

    /** W transakcji zapisu agenta: zmiana cen czeka na makro (zostaje w bazie, więc restart serwera jej nie gubi). */
    @EventListener
    public void onSaved(StoreFileQueueService.FileSavedByAgent event) {
        if (!enabled || !DefaultFolders.PROTO.equals(event.folderKey())
                || !on(event.storeId())) {
            return;
        }
        StoreFileQueueItem item = queue.findById(event.id()).orElseThrow();
        if (PriceControlMacro.time(item.getFileName()) == null) {
            return; // protokół, etykiety, zamówienie
        }
        files.findByStoreIdAndFileName(event.storeId(), item.getFileName())
                .forEach(DataEntryPriceControlFile::requestMacro);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterSaved(StoreFileQueueService.FileSavedByAgent event) {
        if (enabled && DefaultFolders.PROTO.equals(event.folderKey())) {
            later(event.storeId());
        }
    }

    /**
     * Główny agent widzi w folderze pliki z .traite0 (nazwy bez końcówki, małymi literami): zmiana zapisana z
     * przeglądarki albo ręcznie też sama wchodzi do Mercalys. Przegląd folderu powtarza nazwy, więc liczą się tylko
     * świeże i jeszcze niezlecone.
     */
    public void seenWaiting(UUID storeId, Collection<String> baseNames) {
        Instant oldest = Instant.now().minus(FRESH_IN_FOLDER);
        Set<String> fresh = baseNames.stream().filter(name -> {
            LocalDateTime time = PriceControlMacro.time(name);
            return time != null && time.atZone(StoreTime.ZONE).toInstant().isAfter(oldest);
        }).collect(Collectors.toSet());
        if (!enabled || fresh.isEmpty() || !agents.enabled(storeId) || !on(storeId)) {
            return;
        }
        Boolean requested = transaction.execute(status -> {
            List<UUID> ids = files.findPending(storeId).stream()
                    .filter(file -> file.getMacroRequestedAt() == null && fresh.contains(baseName(file.getFileName())))
                    .map(DataEntryPriceControlFileRepository.Summary::getId).toList();
            if (!ids.isEmpty()) {
                files.findByStoreIdAndIdIn(storeId, ids).forEach(DataEntryPriceControlFile::requestMacro);
            }
            return !ids.isEmpty();
        });
        if (Boolean.TRUE.equals(requested)) {
            later(storeId);
        }
    }

    /** Koniec makra sklepu: niepodjęte zmiany cen wracają do czekania, a czekające mogą ruszyć. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (!enabled) {
            return;
        }
        if (event.kind() != AgentMacroKind.PRICE_CONTROL || event.status() != AgentMacroStatus.NO_COMPUTER) {
            later(event.storeId());
            return;
        }
        Thread.ofVirtual().name("price-control-put-off-" + event.storeId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> {
                    Instant retryAt = Instant.now().plus(RETRY_AFTER);
                    files.findByMacroJobId(event.jobId()).forEach(file -> file.putOffMacro(retryAt));
                    if (!on(event.storeId())) {
                        files.cancelWaitingForMacro(event.storeId());
                    }
                });
                live.publish(event.storeId(), "price-control", Map.of("action", "macro"));
            } catch (RuntimeException e) {
                log.warn("Zmiany cen sklepu {} nie wróciły do czekania na makro", event.storeId(), e);
            }
        });
    }

    /** Automat wyłączony w sklepie: czekające zmiany zostają do wprowadzenia ręcznie. */
    @EventListener
    public void onSwitchedOff(StoreAgentFeatureService.SwitchedOff event) {
        if (event.feature() == AgentFeature.PRICE_CONTROL_MACRO) {
            files.cancelWaitingForMacro(event.storeId());
            live.publish(event.storeId(), "price-control", Map.of("action", "macro"));
        }
    }

    /** Zmiany, które czekają na komputer (włączony, odblokowany, bez innego makra). */
    @Scheduled(fixedDelayString = "${app.agent.price-control-macro.check-interval:PT20S}", initialDelayString = "PT1M")
    public void dispatchWaiting() {
        if (enabled) {
            Instant now = Instant.now();
            files.findStoresWaitingForMacro(now.minus(DataEntryPriceControlFile.MACRO_WAIT), now)
                    .forEach(this::tryDispatch);
        }
    }

    /** Udane makra, po których program sklepu nie przetworzył pliku (np. wiersz innego pliku z tej samej minuty). */
    @Scheduled(fixedDelayString = "${app.agent.price-control-macro.check-interval:PT20S}", initialDelayString = "PT1M")
    public void checkNotLoaded() {
        if (!enabled) {
            return;
        }
        try {
            transaction.executeWithoutResult(status -> {
                Instant now = Instant.now();
                files.lockNotLoadedAfterMacro(now.minus(CHECK_WINDOW), now.minus(SEEN_AFTER))
                        .forEach(this::notLoaded);
            });
        } catch (RuntimeException e) {
            log.warn("Sprawdzenie zmian cen po makrach", e);
        }
    }

    private void notLoaded(DataEntryPriceControlFile file) {
        UUID storeId = file.getStoreId();
        // Bez przeglądu folderu zmian cen serwer nie wie, czy program sklepu przetworzył plik.
        if (!on(storeId) || !features.isOn(storeId, AgentFeature.PRICE_CONTROL_FILES)) {
            return;
        }
        if (file.getMacroResaves() < MAX_RESAVES) {
            putAside(file, true);
            return;
        }
        file.macroFailed();
        log.warn("Zmiana cen {} sklepu {} nie weszła mimo udanych makr", file.getFileName(), storeId);
        events.publishEvent(new NotLoaded(storeId, file.getId()));
    }

    /** Czy makro trafiłoby w historii w wiersz innego, nowszego pliku (ta sama albo następna minuta w nazwie). */
    private boolean isShadowed(DataEntryPriceControlFile file) {
        LocalDateTime time = PriceControlMacro.time(file.getFileName());
        return time != null && files.findOtherNames(file.getStoreId(), file.getId(),
                List.of(NAME_MINUTE.format(time), NAME_MINUTE.format(time.plusMinutes(1)))).stream()
                .anyMatch(other -> other.compareToIgnoreCase(file.getFileName()) > 0);
    }

    /**
     * Ponowny zapis pliku z nową godziną; agent zapisze go w folderze i zmiana znów poczeka na makro. Dopiero gdy w tej
     * i poprzedniej minucie nie było innej zmiany, inaczej zostaje do następnego sprawdzenia. Ceny artykułów z nowszych
     * zmian wypadają z pliku, żeby starsza ich nie cofnęła; gdy nie zostaje żadna, zmiana jest załatwiona.
     */
    private void putAside(DataEntryPriceControlFile file, boolean afterMacro) {
        UUID storeId = file.getStoreId();
        Set<String> newer = files.findByStoreIdAndCreatedAtAfterAndDeletedAtIsNull(storeId, file.getCreatedAt())
                .stream().filter(other -> !other.getId().equals(file.getId()))
                .flatMap(other -> PriceControlFile.linesOf(other.getContent()).stream())
                .map(PriceControlFile::eanOf).collect(Collectors.toSet());
        List<String> left = PriceControlFile.linesOf(file.getContent()).stream()
                .filter(line -> !newer.contains(PriceControlFile.eanOf(line))).toList();
        if (left.isEmpty()) {
            file.superseded();
            live.publish(storeId, "price-control", Map.of("action", "processed", "at", Instant.now()));
            return;
        }
        LocalDateTime now = LocalDateTime.now(StoreTime.ZONE);
        if (!files.findOtherNames(storeId, file.getId(),
                List.of(NAME_MINUTE.format(now.minusMinutes(1)), NAME_MINUTE.format(now))).isEmpty()) {
            return;
        }
        String previous = file.getFileName();
        file.resaved(PriceControlFile.renewed(previous), afterMacro);
        fileQueue.add(storeId, DefaultFolders.PROTO, PROTO_LABEL, null, null, file.getFileName(),
                PriceControlFile.content(left), file.getCreatedBy() == null ? null : file.getCreatedBy().getId());
        log.info("Zmiana cen {} sklepu {} zapisana ponownie jako {}", previous, storeId, file.getFileName());
        live.publish(storeId, "price-control", Map.of("action", "macro"));
    }

    private boolean on(UUID storeId) {
        return features.isOn(storeId, AgentFeature.PRICE_CONTROL_MACRO);
    }

    private void later(UUID storeId) {
        Thread.ofVirtual().name("price-control-macro-" + storeId).start(() -> {
            try {
                Thread.sleep(delay);
                tryDispatch(storeId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void tryDispatch(UUID storeId) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId));
        } catch (ApiException e) {
            // W sklepie trwa inne makro: zmiany dalej czekają.
            log.debug("Makro zmian cen sklepu {} jeszcze nie ruszyło: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Makro zmian cen sklepu {}", storeId, e);
        }
    }

    private void dispatch(UUID storeId) {
        Instant now = Instant.now();
        // Najpierw komputer: w nocy zmiany czekają bez zakładania zleceń, których nikt nie weźmie.
        if (!on(storeId) || !macros.canRun(storeId, AgentMacroKind.PRICE_CONTROL)) {
            return;
        }
        List<DataEntryPriceControlFile> waiting = files.lockWaitingForMacro(storeId,
                now.minus(DataEntryPriceControlFile.MACRO_WAIT), now);
        // Najpierw podział, potem ponowne zapisy: nowa nazwa jednej nie zmienia oceny pozostałych.
        Map<Boolean, List<DataEntryPriceControlFile>> shadowed = waiting.stream()
                .collect(Collectors.partitioningBy(this::isShadowed));
        shadowed.get(true).forEach(file -> putAside(file, false));
        waiting = shadowed.get(false);
        if (waiting.isEmpty()) {
            return;
        }
        // Zmiana z automatu dostaw z bazy nie ma autora i też idzie (zlecenie bez osoby).
        UUID userId = waiting.stream().map(DataEntryPriceControlFile::getCreatedBy).filter(Objects::nonNull)
                .reduce((first, last) -> last).map(AppUser::getId).orElse(null);
        run(storeId, waiting, userId);
    }

    /** Ponowienie makra, które się nie udało: tylko zmiany, których program sklepu jeszcze nie wczytał. */
    public AgentMacroApi.Job retry(UUID storeId, UUID jobId, UUID userId) {
        return transaction.execute(status -> {
            AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId)
                    .filter(found -> found.getKind() == AgentMacroKind.PRICE_CONTROL)
                    .orElseThrow(() -> ApiException.notFound("Nie znaleziono makra"));
            List<DataEntryPriceControlFile> left = files.findByMacroJobId(jobId).stream()
                    .filter(file -> !file.isLoaded() && !file.isDeleted())
                    .sorted(Comparator.comparing(DataEntryPriceControlFile::getFileName)).toList();
            if (job.getStatus() == AgentMacroStatus.OFFERED || job.getStatus() == AgentMacroStatus.RUNNING
                    || left.isEmpty()) {
                throw ApiException.conflict("Te zmiany cen są już wprowadzone albo wprowadza je inne makro");
            }
            return run(storeId, left, userId);
        });
    }

    private AgentMacroApi.Job run(UUID storeId, List<DataEntryPriceControlFile> list, UUID userId) {
        AgentMacroApi.Job job = macros.priceControl(storeId, list.stream()
                .map(file -> new PriceControlMacro.File(file.getFileName(), file.getLineCount(), title(file))).toList(),
                userId);
        list.forEach(file -> file.assignMacro(job.id()));
        live.publish(storeId, "price-control", Map.of("action", "macro"));
        return job;
    }

    private static String title(DataEntryPriceControlFile file) {
        String supplier = file.getSupplierName() != null ? file.getSupplierName()
                : file.getSupplierCode() != null ? file.getSupplierCode() : "bez dostawcy";
        return file.getInvoiceNumber() == null || file.getInvoiceNumber().isBlank() ? supplier
                : supplier + " · " + file.getInvoiceNumber();
    }

    private static String baseName(String fileName) {
        return fileName.replaceFirst("(?i)\\.traite\\d+$", "").toLowerCase(Locale.ROOT);
    }
}
