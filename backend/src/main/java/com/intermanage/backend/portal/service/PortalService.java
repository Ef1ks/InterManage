package com.intermanage.backend.portal.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.agent.component.AgentHours;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.entity.StoreAgent;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.AgentStreamService;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.CompressedUploads;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.SecretCipher;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.leaflet.service.LeafletService;
import com.intermanage.backend.loyalty.service.LoyaltyService;
import com.intermanage.backend.portal.component.PortalPages;
import com.intermanage.backend.portal.component.PortalSchedule;
import com.intermanage.backend.portal.dto.PortalApi;
import com.intermanage.backend.portal.dto.PortalSettingsRequest;
import com.intermanage.backend.portal.dto.PortalSettingsResponse;
import com.intermanage.backend.portal.entity.PortalAccount;
import com.intermanage.backend.portal.entity.PortalFile;
import com.intermanage.backend.portal.entity.PortalTask;
import com.intermanage.backend.portal.entity.PortalTaskKind;
import com.intermanage.backend.portal.entity.PortalTaskStatus;
import com.intermanage.backend.portal.mapper.PortalMapper;
import com.intermanage.backend.portal.repository.PortalAccountRepository;
import com.intermanage.backend.portal.repository.PortalFileRepository;
import com.intermanage.backend.portal.repository.PortalTaskRepository;
import com.intermanage.backend.pricecheck.service.IncidentService;
import com.intermanage.backend.produceorder.dto.ProduceLeaflets;
import com.intermanage.backend.produceorder.service.ProduceLeafletService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Raporty ze stron WWW portalu Grupy Muszkieterów pobierane przez głównego agenta sklepu (portal wpuszcza konto sklepu
 * tylko z adresu IP sklepu). Serwer planuje sprawdzenia ({@link PortalTask}), mówi agentowi, które strony i pliki
 * otworzyć, a pobrane pliki zapisuje ({@link PortalFile}, każdy raz) i wczytuje:
 * <ul>
 * <li>incydenty ({@link IncidentService}) po każdym zakończeniu dostawy z bazy (makro {@code BASE_CLOSE}),</li>
 * <li>wierność ({@link LoyaltyService}) tylko z „Sprawdź teraz”, do porównania z wiernością liczoną u nas,</li>
 * <li>utrzymywanie cen ({@link LeafletService}, „Opracowanie gazetki”) od poniedziałku do czwartku co ok. 2 godziny
 * ({@link PortalSchedule#networkSlots}) dla całej sieci jednym sklepem,
 * wczytywane do każdego sklepu z logowaniem do portalu,</li>
 * <li>zapowiedzi gazetki warzyw ({@link ProduceLeafletService}, lista IMC w SOWA) raz dziennie jednym sklepem z
 * kontem SOWA.</li>
 * </ul>
 * Planowanie tylko na produkcji ({@code app.portal.schedule-enabled}); ręczne „Sprawdź teraz” działa wszędzie.
 */
@Service
public class PortalService {

    private static final Logger log = LoggerFactory.getLogger(PortalService.class);

    public static final String MIN_AGENT_VERSION = "1.20.0";
    /** Agent, który umie się zalogować do SOWA. */
    public static final String MIN_SOWA_AGENT_VERSION = "1.21.0";
    private static final List<PortalTaskStatus> OPEN = List.of(PortalTaskStatus.WAITING, PortalTaskStatus.RUNNING);
    /** Agent, który zaczął i nie skończył w tym czasie, już nie skończy (zamknięty komputer, restart). */
    private static final Duration RUNNING_LIMIT = Duration.ofMinutes(30);
    /** Sprawdzenie, którego żaden agent nie wziął przez tyle godzin, przepada (jutro będzie nowe). */
    private static final Duration WAITING_LIMIT = Duration.ofHours(8);
    /** Najwięcej plików w jednym sprawdzeniu (pierwsze sprawdzenie bierze zaległe z kilku tygodni). */
    private static final int MAX_FILES = 40;
    /** Strony gazetek do przejrzenia: od tygodnia wstecz do pięciu tygodni naprzód. */
    private static final int LEAFLET_WEEKS_BACK = 1;
    private static final int LEAFLET_WEEKS_AHEAD = 5;
    /** Bezpiecznik: lista IMC sięga wstecz bez końca, a zwykle kończymy na pierwszej stronie z samymi zakończonymi. */
    private static final int MAX_PRODUCE_PAGES = 10;
    private static final Pattern INCIDENT_FILE = Pattern.compile("(?i)^(\\d+)_\\d{6}_\\d{6}_.*INCYDENTY\\.xlsx$");
    private static final Pattern LOYALTY_FILE = Pattern.compile("(?i)^(\\d+)_\\d{6}_\\d{6}_.*Wiernosc\\.xls$");

    /** Pliki zaproponowane agentowi w trwającym sprawdzeniu: klucz pliku → nazwa (inne plik odrzucamy). */
    private final AgentHours hours;
    private final Map<UUID, Map<String, String>> offered = new ConcurrentHashMap<>();

    private final PortalAccountRepository accounts;
    private final PortalTaskRepository tasks;
    private final PortalFileRepository files;
    private final StoreRepository stores;
    private final StoreAgentRepository agents;
    private final AppUserRepository users;
    private final SecretCipher cipher;
    private final PortalPages pages;
    private final PortalMapper mapper;
    private final AgentStreamService stream;
    private final IncidentService incidents;
    private final LoyaltyService loyalty;
    private final LeafletService leaflets;
    private final ProduceLeafletService produceLeaflets;
    private final TransactionTemplate transaction;
    private final boolean scheduleEnabled;

    public PortalService(AgentHours hours, PortalAccountRepository accounts, PortalTaskRepository tasks,
            PortalFileRepository files,
            StoreRepository stores, StoreAgentRepository agents, AppUserRepository users, SecretCipher cipher,
            PortalPages pages, PortalMapper mapper, AgentStreamService stream, IncidentService incidents,
            LoyaltyService loyalty, LeafletService leaflets, ProduceLeafletService produceLeaflets,
            TransactionTemplate transaction,
            @Value("${app.portal.schedule-enabled}") boolean scheduleEnabled) {
        this.hours = hours;
        this.accounts = accounts;
        this.tasks = tasks;
        this.files = files;
        this.stores = stores;
        this.agents = agents;
        this.users = users;
        this.cipher = cipher;
        this.pages = pages;
        this.mapper = mapper;
        this.stream = stream;
        this.incidents = incidents;
        this.loyalty = loyalty;
        this.leaflets = leaflets;
        this.produceLeaflets = produceLeaflets;
        this.transaction = transaction;
        this.scheduleEnabled = scheduleEnabled;
    }

    // ---------- ustawienia sklepu

    @Transactional(readOnly = true)
    public PortalSettingsResponse settings(UUID storeId) {
        PortalAccount account = accounts.findById(storeId).orElse(null);
        return new PortalSettingsResponse(account != null, account == null ? null : account.getLogin(),
                account != null && account.isEnabled(), account == null ? null : account.getUpdatedAt(),
                account == null || account.getUpdatedBy() == null ? null : account.getUpdatedBy().getDisplayName(),
                agentReady(storeId, MIN_AGENT_VERSION), MIN_AGENT_VERSION,
                account == null ? null : account.getSowaLogin(),
                agentReady(storeId, MIN_SOWA_AGENT_VERSION), MIN_SOWA_AGENT_VERSION,
                tasks.findByStoreIdOrderByCreatedAtDesc(storeId, Limit.of(20)).stream().map(mapper::toResponse)
                        .toList());
    }

    private boolean agentReady(UUID storeId, String minimum) {
        return agents.findByStore(storeId).stream()
                .filter(agent -> agent.getDeletedAt() == null)
                .map(StoreAgent::getLastVersion)
                .anyMatch(version -> atLeast(version, minimum));
    }

    @Transactional
    public PortalSettingsResponse save(UUID storeId, PortalSettingsRequest request, UUID userId) {
        stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        String password = request.password() == null || request.password().isBlank() ? null : request.password();
        PortalAccount account = accounts.findById(storeId).orElseGet(() -> new PortalAccount(storeId));
        if (account.getPassword() == null && password == null) {
            throw ApiException.badRequest("Podaj hasło do portalu");
        }
        if (password != null && !cipher.available()) {
            throw ApiException.conflict("Serwer nie ma klucza do szyfrowania haseł (APP_SECRET_KEY)");
        }
        account.update(request.login().strip(), password == null ? null : cipher.encrypt(password),
                request.enabled(), users.getReferenceById(userId));
        if (request.sowaLogin() != null) {
            updateSowa(account, request);
        }
        accounts.save(account);
        return settings(storeId);
    }

    private void updateSowa(PortalAccount account, PortalSettingsRequest request) {
        String login = request.sowaLogin().isBlank() ? null : request.sowaLogin().strip();
        String password = login == null || request.sowaPassword() == null || request.sowaPassword().isBlank() ? null
                : request.sowaPassword();
        if (login != null && password == null && account.getSowaPassword() == null) {
            throw ApiException.badRequest("Podaj hasło do SOWA");
        }
        if (password != null && !cipher.available()) {
            throw ApiException.conflict("Serwer nie ma klucza do szyfrowania haseł (APP_SECRET_KEY)");
        }
        account.updateSowa(login, password == null ? null : cipher.encrypt(password));
    }

    /** „Sprawdź teraz” z Ustawień sklepu: sprawdzenie od razu (także na becie i lokalnie). */
    @Transactional
    public PortalSettingsResponse checkNow(UUID storeId, PortalTaskKind kind) {
        PortalAccount account = accounts.findById(storeId).orElse(null);
        if (account == null || !account.isEnabled()) {
            throw ApiException.conflict("Najpierw zapisz i włącz logowanie do portalu");
        }
        if (kind == PortalTaskKind.PRODUCE_LEAFLETS && !account.hasSowa()) {
            throw ApiException.conflict("Najpierw zapisz logowanie do SOWA");
        }
        tasks.lock("portal:" + storeId);
        if (tasks.existsByStoreIdAndKindAndStatusIn(storeId, kind, OPEN)) {
            throw ApiException.conflict("To sprawdzenie już czeka albo trwa");
        }
        tasks.save(new PortalTask(storeId, kind, "Sprawdź teraz", Instant.now()));
        signalAfterCommit(storeId);
        return settings(storeId);
    }

    /** Stan pobierania formularzy warzyw, wspólnego dla wszystkich sklepów. */
    @Transactional(readOnly = true)
    public ProduceLeaflets.Check produceCheck() {
        boolean running = tasks.existsByKindAndStatusIn(PortalTaskKind.PRODUCE_LEAFLETS, OPEN);
        return tasks.findFirstByKindOrderByCreatedAtDesc(PortalTaskKind.PRODUCE_LEAFLETS)
                .map(task -> new ProduceLeaflets.Check(running, task.getFinishedAt(),
                        task.getStatus() == PortalTaskStatus.FAILED ? task.getMessage() : null))
                .orElse(new ProduceLeaflets.Check(false, null, null));
    }

    /**
     * „Odśwież” w Zamówieniu warzyw: formularze są wspólne, więc pobiera je ten sklep, a gdy nie ma konta SOWA albo jego
     * komputer jest wyłączony, inny. Nieudane odczyty PDF-ów powtarzają się przy tym same.
     */
    @Transactional
    public void refreshProduce(UUID storeId) {
        tasks.lock("portal:network");
        if (tasks.existsByKindAndStatusIn(PortalTaskKind.PRODUCE_LEAFLETS, OPEN)) {
            return;
        }
        List<UUID> withSowa = accounts.findByEnabledTrue().stream().filter(PortalAccount::hasSowa)
                .map(PortalAccount::getStoreId).toList();
        if (withSowa.isEmpty()) {
            throw ApiException.conflict("Najpierw zapisz logowanie do SOWA w Ustawieniach sklepu, w Agencie sklepu");
        }
        UUID source = withSowa.stream().filter(stream::storeConnected)
                .filter(id -> agentReady(id, MIN_SOWA_AGENT_VERSION))
                .min(Comparator.comparing(id -> !id.equals(storeId)))
                .orElseThrow(() -> ApiException.conflict("Żaden komputer sklepu z logowaniem do SOWA nie jest teraz "
                        + "połączony (potrzebny ARetilo " + MIN_SOWA_AGENT_VERSION + " lub nowszy)"));
        tasks.save(new PortalTask(source, PortalTaskKind.PRODUCE_LEAFLETS, "Odśwież w Zamówieniu warzyw", Instant.now()));
        signalAfterCommit(source);
    }

    // ---------- planowanie

    /** Co minutę: nowe sprawdzenia (tylko produkcja), przeterminowane do zamknięcia i sygnał dla agentów. */
    @Scheduled(initialDelayString = "PT90S", fixedDelayString = "PT1M")
    public void tick() {
        try {
            expire();
            if (scheduleEnabled) {
                plan(Instant.now());
            }
            signalDue();
        } catch (RuntimeException e) {
            log.warn("Planowanie sprawdzeń portalu nie powiodło się", e);
        }
    }

    void plan(Instant now) {
        ZonedDateTime local = now.atZone(StoreTime.ZONE);
        LocalDate today = local.toLocalDate();
        Instant dayStart = today.atStartOfDay(StoreTime.ZONE).toInstant();
        List<PortalAccount> enabled = accounts.findByEnabledTrue();
        // Wierności z portalu już nie pobieramy sami (liczymy ją z naszych danych, LoyaltyCalculationService);
        // „Sprawdź teraz” zostaje do porównania z oficjalnym raportem.
        LocalTime slot = PortalSchedule.networkDay(today)
                ? PortalSchedule.lastNetworkSlot(today, local.toLocalTime()) : null;
        if (slot != null) {
            planNetwork(PortalTaskKind.PRICE_MAINTENANCE, today, slot, now, enabled.stream()
                    .map(PortalAccount::getStoreId).filter(stream::storeConnected).toList());
        }
        LocalTime produceSlot = PortalSchedule.produceSlot(today);
        if (!local.toLocalTime().isBefore(produceSlot)) {
            planNetwork(PortalTaskKind.PRODUCE_LEAFLETS, today, produceSlot, now, enabled.stream()
                    .filter(PortalAccount::hasSowa).map(PortalAccount::getStoreId).filter(stream::storeConnected)
                    .filter(storeId -> agentReady(storeId, MIN_SOWA_AGENT_VERSION)).toList());
        }
    }

    /** Sprawdzenie dla całej sieci jednym losowym sklepem z podanych. */
    private void planNetwork(PortalTaskKind kind, LocalDate today, LocalTime slot, Instant now,
            List<UUID> candidates) {
        if (candidates.isEmpty()) {
            return;
        }
        Instant slotStart = today.atTime(slot).atZone(StoreTime.ZONE).toInstant();
        transaction.executeWithoutResult(status -> {
            tasks.lock("portal:network");
            // Jedno sprawdzenie na godzinę z harmonogramu (powstałe po niej) i żadne, gdy inne czeka.
            if (tasks.existsByKindAndCreatedAtGreaterThanEqual(kind, slotStart)
                    || tasks.existsByKindAndStatusIn(kind, OPEN)) {
                return;
            }
            UUID storeId = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
            tasks.save(new PortalTask(storeId, kind, "Sprawdzenie o " + slot, now));
        });
    }

    /** Po zakończeniu dostawy z bazy: incydenty sklepu za kilka minut (portal wystawia je w dniu dostawy). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (!scheduleEnabled || event.kind() != AgentMacroKind.BASE_CLOSE
                || event.status() != AgentMacroStatus.DONE) {
            return;
        }
        try {
            queueIncidents(event.storeId(), "Po zakończeniu dostawy z bazy");
        } catch (RuntimeException e) {
            log.warn("Nie udało się zaplanować pobrania incydentów sklepu {}", event.storeId(), e);
        }
    }

    void queueIncidents(UUID storeId, String reason) {
        transaction.executeWithoutResult(status -> {
            PortalAccount account = accounts.findById(storeId).orElse(null);
            if (account == null || !account.isEnabled()) {
                return;
            }
            tasks.lock("portal:" + storeId);
            if (tasks.existsByStoreIdAndKindAndStatusIn(storeId, PortalTaskKind.INCIDENTS,
                    List.of(PortalTaskStatus.WAITING))) {
                return;
            }
            Instant due = Instant.now().plusSeconds(ThreadLocalRandom.current().nextInt(180, 600));
            tasks.save(new PortalTask(storeId, PortalTaskKind.INCIDENTS, reason, due));
        });
    }

    private void expire() {
        Instant now = Instant.now();
        transaction.executeWithoutResult(status -> {
            for (PortalTask task : tasks.findByStatusIn(OPEN)) {
                if (task.getStatus() == PortalTaskStatus.RUNNING
                        && task.getStartedAt().isBefore(now.minus(RUNNING_LIMIT))) {
                    task.finish(false, "Komputer sklepu nie dokończył sprawdzenia");
                    offered.remove(task.getId());
                } else if (task.getStatus() == PortalTaskStatus.WAITING
                        && task.getDueAt().isBefore(now.minus(WAITING_LIMIT))) {
                    task.finish(false, "Żaden komputer sklepu nie wziął sprawdzenia przez "
                            + WAITING_LIMIT.toHours() + " godzin (agent wyłączony albo starszy niż "
                            + MIN_AGENT_VERSION + ")");
                }
            }
        });
    }

    private void signalDue() {
        Instant now = Instant.now();
        Set<UUID> running = new HashSet<>();
        Set<UUID> due = new HashSet<>();
        for (PortalTask task : transaction.execute(status -> tasks.findByStatusIn(OPEN))) {
            if (task.getStatus() == PortalTaskStatus.RUNNING) {
                running.add(task.getStoreId());
            } else if (!task.getDueAt().isAfter(now)) {
                due.add(task.getStoreId());
            }
        }
        due.removeAll(running);
        due.forEach(stream::signalPortal);
    }

    private void signalAfterCommit(UUID storeId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                stream.signalPortal(storeId);
            }
        });
    }

    // ---------- agent

    /** Następne sprawdzenie dla głównego agenta sklepu; jedno naraz w sklepie. */
    @Transactional
    public PortalApi.Next next(StoreAgentService.AgentContext agent) {
        if (!agent.leader() || !hours.open(Instant.now())) {
            return new PortalApi.Next(null);
        }
        tasks.lock("portal:" + agent.storeId());
        if (tasks.findByStoreIdAndStatusIn(agent.storeId(), List.of(PortalTaskStatus.RUNNING)).stream()
                .anyMatch(task -> !task.getAgentId().equals(agent.agentId()))) {
            return new PortalApi.Next(null);
        }
        // Ten sam agent pyta znowu (np. po ponownym uruchomieniu): przerwane sprawdzenie nie wróci.
        tasks.findByStoreIdAndStatusIn(agent.storeId(), List.of(PortalTaskStatus.RUNNING))
                .forEach(task -> task.finish(false, "Przerwane na komputerze sklepu"));
        PortalTask task = tasks.findFirstByStoreIdAndStatusAndDueAtLessThanEqualOrderByDueAtAsc(agent.storeId(),
                PortalTaskStatus.WAITING, Instant.now()).orElse(null);
        if (task == null) {
            return new PortalApi.Next(null);
        }
        PortalAccount account = accounts.findById(agent.storeId()).orElse(null);
        if (account == null || !account.isEnabled()) {
            task.finish(false, "Sklep nie ma włączonego logowania do portalu");
            return new PortalApi.Next(null);
        }
        boolean sowa = task.getKind() == PortalTaskKind.PRODUCE_LEAFLETS;
        if (sowa && !account.hasSowa()) {
            task.finish(false, "Sklep nie ma zapisanego logowania do SOWA");
            return new PortalApi.Next(null);
        }
        task.start(agent.agentId());
        offered.put(task.getId(), new ConcurrentHashMap<>());
        log.info("Sprawdzenie portalu {} w sklepie {} na komputerze {}", task.getKind(), agent.storeNumber(),
                agent.agentName());
        return new PortalApi.Next(new PortalApi.Task(task.getId(), task.getKind().name(), account.getLogin(),
                cipher.decrypt(account.getPassword()), sowa ? account.getSowaLogin() : null,
                sowa ? cipher.decrypt(account.getSowaPassword()) : null,
                List.of(PortalApi.Step.page(task.getKind().startUrl()))));
    }

    /** Strona odczytana przez agenta: serwer wybiera z niej strony i pliki do pobrania. */
    @Transactional
    public PortalApi.Steps page(StoreAgentService.AgentContext agent, UUID taskId, String url, String html) {
        PortalTask task = running(agent, taskId);
        task.pageRead();
        if (pages.loggedOut(html)) {
            throw ApiException.conflict("Portal pokazał stronę logowania zamiast raportów");
        }
        Store store = stores.findById(task.getStoreId()).orElseThrow();
        Map<String, String> wanted = new LinkedHashMap<>();
        List<PortalApi.Step> next = new ArrayList<>();
        switch (task.getKind()) {
            case INCIDENTS -> pages.reportFiles(html).stream()
                    .filter(file -> file.path().contains("/wykazincydentow/") && sameStore(store, INCIDENT_FILE,
                            file.fileName()))
                    .forEach(file -> wanted.put(file.path(), file.fileName() + "\n" + file.url()));
            case LOYALTY -> pages.reportFiles(html).stream()
                    .filter(file -> sameStore(store, LOYALTY_FILE, file.fileName()))
                    .forEach(file -> wanted.put(file.path(), file.fileName() + "\n" + file.url()));
            case PRICE_MAINTENANCE -> {
                if (url.equals(task.getKind().startUrl())) {
                    LocalDate today = LocalDate.now(StoreTime.ZONE);
                    int from = PortalSchedule.weekKey(today.minusWeeks(LEAFLET_WEEKS_BACK));
                    int to = PortalSchedule.weekKey(today.plusWeeks(LEAFLET_WEEKS_AHEAD));
                    pages.leafletPages(html).stream()
                            .filter(page -> {
                                int key = PortalSchedule.weekKey(page.year(), page.number());
                                return key >= from && key <= to;
                            })
                            .forEach(page -> next.add(PortalApi.Step.page(page.url())));
                } else {
                    pages.namedFiles(html).stream()
                            .filter(file -> ReportText.normalize(file.name()).startsWith("utrzymywanie cen")
                                    && file.name().toLowerCase(Locale.ROOT).endsWith(".xlsx"))
                            .forEach(file -> wanted.put(file.id(), file.name() + "\n" + file.url()));
                }
            }
            case PRODUCE_LEAFLETS -> producePage(agent.storeId(), url, html, wanted, next);
        }
        if (!wanted.isEmpty()) {
            Collection<String> known = task.getKind().network()
                    ? files.findNetworkKeys(task.getKind(), wanted.keySet())
                    : files.findStoreKeys(task.getKind(), task.getStoreId(), wanted.keySet());
            Map<String, String> offers = offered.computeIfAbsent(taskId, id -> new ConcurrentHashMap<>());
            for (Map.Entry<String, String> entry : wanted.entrySet()) {
                if (known.contains(entry.getKey()) || offers.containsKey(entry.getKey())
                        || offers.size() >= MAX_FILES) {
                    continue;
                }
                String[] nameAndUrl = entry.getValue().split("\n", 2);
                offers.put(entry.getKey(), nameAndUrl[0]);
                next.add(PortalApi.Step.file(nameAndUrl[1], entry.getKey()));
            }
        }
        return new PortalApi.Steps(next);
    }

    /**
     * Lista zamówień IMC: zapis formularzy, PDF-y jeszcze nieodczytanych i następna strona listy. Dalsze strony to coraz
     * starsze zamówienia: zamknięte, ale trwające lub przed startem, bierzemy, a zakończonych nie czytamy.
     */
    private void producePage(UUID storeId, String url, String html, Map<String, String> wanted,
            List<PortalApi.Step> next) {
        if (pages.sowaLoggedOut(html)) {
            throw ApiException.conflict("SOWA pokazała stronę logowania zamiast listy zamówień (agent musi mieć wersję "
                    + MIN_SOWA_AGENT_VERSION + " lub nowszą)");
        }
        if (!pages.produceList(html)) {
            throw ApiException.conflict("Portal nie pokazał listy zamówień IMC");
        }
        Map<String, PortalPages.ProduceForm> forms = new LinkedHashMap<>();
        List<PortalPages.ProduceForm> all = pages.produceForms(html);
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        all.stream().filter(form -> !form.validTo().isBefore(today)).forEach(form -> forms.put(form.number() + "-"
                + Integer.toHexString(form.title().hashCode()), form));
        List<ProduceLeafletService.Listed> listed = new ArrayList<>();
        forms.forEach((key, form) -> listed.add(new ProduceLeafletService.Listed(key, form.number(), form.title(),
                form.promotional(), form.validFrom(), form.validTo(), form.orderUntil(), form.dispatches())));
        Set<String> unread = listed.isEmpty() ? Set.of() : produceLeaflets.remember(listed);
        forms.forEach((key, form) -> {
            if (unread.contains(key)) {
                wanted.put(key, "IMC " + form.number() + ".pdf\n" + form.url());
            }
        });
        // PDF już mamy, ale poprzednim razem się nie odczytał (np. model nie odpowiadał).
        List<UUID> again = new ArrayList<>(unread.isEmpty() ? List.of()
                : files.findFailedNetworkFiles(PortalTaskKind.PRODUCE_LEAFLETS, unread));
        // Odczytane, zanim odczyt znał korekty ceny bazowej: uzupełnienie z zapisanego PDF-a.
        Set<String> uncorrected = forms.isEmpty() ? Set.of() : produceLeaflets.needingCorrections(forms.keySet());
        if (!uncorrected.isEmpty()) {
            again.addAll(files.findNetworkFiles(PortalTaskKind.PRODUCE_LEAFLETS, uncorrected));
        }
        if (!again.isEmpty()) {
            Thread.ofVirtual().name("portal-import").start(() -> again.forEach(id -> importFile(id, storeId)));
        }
        int page = PortalPages.producePageNumber(url);
        String following = pages.nextProducePage(html, page);
        // Link „następna” jest też na ostatniej stronie, więc idziemy dalej tylko ze strony z formularzami.
        boolean allEnded = !all.isEmpty() && forms.isEmpty();
        if (following != null && html.contains("imc-pdf") && !allEnded && page + 1 < MAX_PRODUCE_PAGES) {
            next.add(PortalApi.Step.page(following));
        }
    }

    /** Plik pobrany przez agenta: zapis (raz) i wczytanie w tle. */
    public void file(StoreAgentService.AgentContext agent, UUID taskId, String key,
            MultipartFile upload) {
        Map<String, String> offers = offered.get(taskId);
        String fileName = offers == null ? null : offers.get(key);
        if (fileName == null) {
            throw ApiException.conflict("Serwer nie prosił o ten plik");
        }
        byte[] content;
        try {
            content = CompressedUploads.unpacked(upload, 30L * 1024 * 1024).getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku");
        }
        if (content.length == 0) {
            throw ApiException.badRequest("Portal oddał pusty plik " + fileName);
        }
        if (pages.loggedOut(new String(content, 0, Math.min(content.length, 200_000),
                StandardCharsets.ISO_8859_1))) {
            throw ApiException.conflict("Portal oddał stronę logowania zamiast pliku " + fileName);
        }
        boolean pdf = new String(content, 0, Math.min(content.length, 1024), StandardCharsets.ISO_8859_1)
                .contains("%PDF-");
        PortalFile saved = transaction.execute(status -> {
            PortalTask task = running(agent, taskId);
            if (task.getKind() == PortalTaskKind.PRODUCE_LEAFLETS && !pdf) {
                throw ApiException.conflict("Portal oddał stronę zamiast pliku " + fileName);
            }
            UUID owner = task.getKind().network() ? null : task.getStoreId();
            Collection<String> known = task.getKind().network()
                    ? files.findNetworkKeys(task.getKind(), List.of(key))
                    : files.findStoreKeys(task.getKind(), owner, List.of(key));
            if (!known.isEmpty()) {
                return null;
            }
            task.fileSaved();
            return files.saveAndFlush(new PortalFile(owner, task.getKind(), key, fileName, content, taskId));
        });
        offers.remove(key);
        if (saved != null) {
            UUID fileId = saved.getId();
            UUID storeId = agent.storeId();
            Thread.ofVirtual().name("portal-import").start(() -> importFile(fileId, storeId));
        }
    }

    @Transactional
    public void finish(StoreAgentService.AgentContext agent, UUID taskId, PortalApi.Finish request) {
        PortalTask task = running(agent, taskId);
        String message = request.message();
        if (Boolean.TRUE.equals(request.ok())) {
            String summary = task.getFilesNew() == 0 ? "Bez nowych plików" : "Nowe pliki: " + task.getFilesNew();
            message = message == null || message.isBlank() ? summary : summary + ". " + message;
        }
        task.finish(Boolean.TRUE.equals(request.ok()), message);
        offered.remove(taskId);
        log.info("Sprawdzenie portalu {} w sklepie {}: {}", task.getKind(), agent.storeNumber(), task.getMessage());
    }

    private PortalTask running(StoreAgentService.AgentContext agent, UUID taskId) {
        PortalTask task = tasks.findById(taskId).filter(found -> found.getStoreId().equals(agent.storeId()))
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego sprawdzenia portalu"));
        if (task.getStatus() != PortalTaskStatus.RUNNING || !agent.agentId().equals(task.getAgentId())) {
            throw ApiException.conflict("To sprawdzenie portalu już się skończyło");
        }
        return task;
    }

    private static boolean sameStore(Store store, Pattern pattern, String fileName) {
        Matcher matcher = pattern.matcher(fileName);
        return matcher.matches() && store.hasNumber(matcher.group(1));
    }

    // ---------- wczytanie pobranych plików

    /** Wczytuje plik do modułu; błąd zostaje przy pliku (widać go w logach i w bazie), plik się nie gubi. */
    void importFile(UUID fileId, UUID agentStoreId) {
        PortalFile file = transaction.execute(status -> files.findById(fileId).orElse(null));
        if (file == null) {
            return;
        }
        List<String> errors = new ArrayList<>();
        try {
            switch (file.getKind()) {
                case INCIDENTS -> incidents.importReport(file.getStoreId(),
                        new CompressedUploads.BytesFile("file", file.getFileName(), file.getContent()), null);
                case LOYALTY -> loyalty.importReport(file.getStoreId(), file.getFileName(), file.getContent(),
                        file.getId(), null);
                case PRODUCE_LEAFLETS -> produceLeaflets.importPdf(file.getSourceKey(), file.getContent());
                case PRICE_MAINTENANCE -> {
                    for (PortalAccount account : accounts.findByEnabledTrue()) {
                        try {
                            leaflets.upload(account.getStoreId(), new CompressedUploads.BytesFile("file",
                                    file.getFileName(), file.getContent()), null);
                        } catch (RuntimeException e) {
                            errors.add(storeLabel(account.getStoreId()) + ": " + e.getMessage());
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            errors.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        String error = errors.isEmpty() ? null : String.join("\n", errors);
        if (error != null) {
            log.warn("Plik z portalu {} ({}) nie wczytał się: {}", file.getFileName(), file.getKind(), error);
        }
        transaction.executeWithoutResult(status -> files.findById(fileId).ifPresent(saved -> saved.imported(error)));
    }

    private String storeLabel(UUID storeId) {
        return stores.findById(storeId).map(Store::getNumber).orElse(storeId.toString());
    }

    static boolean atLeast(String version, String minimum) {
        if (version == null || version.isBlank()) {
            return false;
        }
        String[] have = version.strip().replaceFirst("^v", "").split("\\.");
        String[] need = minimum.split("\\.");
        for (int i = 0; i < need.length; i++) {
            int a = i < have.length ? number(have[i]) : 0;
            int b = number(need[i]);
            if (a != b) {
                return a > b;
            }
        }
        return true;
    }

    private static int number(String part) {
        String digits = part.replaceAll("\\D.*$", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits);
    }
}
