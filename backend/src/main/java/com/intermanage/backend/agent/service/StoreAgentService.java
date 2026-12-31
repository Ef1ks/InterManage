package com.intermanage.backend.agent.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.component.AgentHours;
import com.intermanage.backend.agent.component.AgentLimits;
import com.intermanage.backend.agent.component.AgentRemoteHelp;
import com.intermanage.backend.agent.dto.AgentApi;
import com.intermanage.backend.agent.dto.AgentStatusResponse;
import com.intermanage.backend.agent.dto.StoreAgentResponse;
import com.intermanage.backend.agent.dto.StoreAgentsResponse;
import com.intermanage.backend.agent.entity.StoreAgent;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.StoreAgentSettings;
import com.intermanage.backend.agent.mapper.StoreAgentMapper;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.agent.repository.StoreAgentSettingsRepository;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.download.dto.AgentUpdateInfo;
import com.intermanage.backend.download.service.DownloadService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.dto.ProtoSettingsResponse;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreFileLocationService;
import com.intermanage.backend.store.service.StoreProtoSettingsService;

/**
 * Agent sklepu: klucze (pokazywane raz, w bazie SHA-256, jak czytniki kart), wybór sklepu „praca z folderami przez
 * agenta / przez przeglądarkę”, stan online i konfiguracja, którą agent dostaje przy starcie ({@link #hello}).
 *
 * <p>Foldery zapisu to ścieżki sklepu ({@code folder:<klucz>} w {@code store_file_locations}), folder plików PROTO
 * i plików nowych artykułów z ustawień plików PROTO oraz znane domyślne ścieżki. Pilnowane foldery: pliki cen z kasy
 * (TRACEART, z podfolderem BACKUP), zmiany cen CTRLPRIX w folderze plików PROTO, dziennik ATHOS i foldery raportów
 * Importu danych ({@link AgentReportService}).
 *
 * <p>Kilku agentów w sklepie (agent na każdym komputerze): pliki z kolejki zapisuje każdy, a pilnowanie folderów
 * i aktualizację danych z Mercalys tylko główny agent. Główny ma dzierżawę na serwerze ({@code store_agent_leaders},
 * {@link #LEADER_LEASE}), przedłużaną każdym jego żądaniem i pingiem jego strumienia ({@link AgentStreamService}, co 20 s);
 * po wygaśnięciu przejmuje ją pierwszy zgłaszający się agent, a agent preferowany odbiera ją niepreferowanemu od razu.
 */
@Service
public class StoreAgentService {

    /** Agent jest online, gdy kontakt był w tym czasie (utrzymuje go ping strumienia, a agent sprzed 1.18.0 czekanie na pliki). */
    public static final Duration ONLINE_WINDOW = Duration.ofSeconds(60);
    public static final int LONG_POLL_SECONDS = 25;
    /** Dzierżawa głównego agenta: tyle bez żadnego żądania i rolę przejmuje inny agent sklepu. */
    public static final Duration LEADER_LEASE = ONLINE_WINDOW;

    public static final String TRACEART = "TRACEART";
    public static final String CTRLPRIX = "CTRLPRIX";
    public static final String ATHOS = "ATHOS";

    private static final String PROTO_FOLDER_KEY = "deli-order-proto";
    private static final String PRODUCT_FILE_KEY = "data-entry-product-file";
    private static final String FOLDER_PREFIX = "folder:";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Agent po kluczu: kto i w którym sklepie; {@code leader}: główny agent sklepu (dzierżawa przy tym żądaniu). */
    public record AgentContext(UUID agentId, UUID storeId, String storeNumber, String storeName, String agentName,
            boolean preferred, boolean leader) {
    }

    /** Komputer wyłączono na jakiś czas ({@code paused}) albo włączono z powrotem (w transakcji zmiany). */
    public record AgentPauseChanged(UUID storeId, UUID agentId, boolean paused) {
    }

    private final StoreAgentRepository agents;
    private final StoreAgentSettingsRepository settings;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final StoreFileLocationService locations;
    private final StoreProtoSettingsService protoSettings;
    private final StoreAgentMapper mapper;
    private final LiveEvents live;
    private final AgentReportService reports;

    private final DownloadService downloads;
    private final StoreAgentFeatureService features;
    private final AgentMacroJobRepository macroJobs;
    private final AgentDataFreshnessService freshness;
    private final AgentRemoteHelp remoteHelp;
    private final AgentHours hours;
    private final ApplicationEventPublisher events;

    public StoreAgentService(StoreAgentRepository agents, StoreAgentSettingsRepository settings,
            StoreRepository stores, AppUserRepository users, StoreFileLocationService locations,
            StoreProtoSettingsService protoSettings, StoreAgentMapper mapper, LiveEvents live,
            AgentReportService reports, DownloadService downloads, StoreAgentFeatureService features,
            AgentMacroJobRepository macroJobs, AgentDataFreshnessService freshness, AgentRemoteHelp remoteHelp,
            ApplicationEventPublisher events, AgentHours hours) {
        this.hours = hours;
        this.events = events;
        this.remoteHelp = remoteHelp;
        this.freshness = freshness;
        this.macroJobs = macroJobs;
        this.features = features;
        this.downloads = downloads;
        this.agents = agents;
        this.settings = settings;
        this.stores = stores;
        this.users = users;
        this.locations = locations;
        this.protoSettings = protoSettings;
        this.mapper = mapper;
        this.live = live;
        this.reports = reports;
    }

    @Transactional(readOnly = true)
    public StoreAgentsResponse list(UUID storeId) {
        Instant now = Instant.now();
        UUID leader = agents.findLeader(storeId).orElse(null);
        return new StoreAgentsResponse(enabled(storeId), agents.findByStore(storeId).stream()
                .map(agent -> {
                    boolean online = online(agent, now);
                    AgentRemoteHelp.Info help = remoteHelp.get(agent.getId()).orElse(null);
                    return mapper.toResponse(agent, online,
                            agent.getDeletedAt() == null && agent.getId().equals(leader), null,
                            help == null ? null : help.anydeskId(), online && help != null && help.ready());
                })
                .toList(), downloads.agentUpdate().map(AgentUpdateInfo::version).orElse(null));
    }

    @Transactional
    public StoreAgentsResponse add(UUID storeId, String name, UUID actorId) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > 100) {
            throw ApiException.badRequest("Podaj nazwę agenta (do 100 znaków), np. „Komputer biuro”");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String key = "ima_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        StoreAgent agent = agents.saveAndFlush(new StoreAgent(store, trimmed, hash(key),
                users.getReferenceById(actorId)));
        StoreAgentsResponse current = list(storeId);
        return new StoreAgentsResponse(current.enabled(), current.agents().stream()
                .map(item -> item.id().equals(agent.getId()) ? withKey(item, key) : item).toList(),
                current.latestVersion());
    }

    @Transactional
    public StoreAgentsResponse remove(UUID storeId, UUID agentId, UUID actorId) {
        StoreAgent agent = agents.findById(agentId)
                .filter(found -> found.getDeletedAt() == null && found.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono agenta"));
        agent.markDeleted(users.getReferenceById(actorId));
        agents.releaseLeader(storeId, agentId);
        live.publish(storeId, "agent", Map.of("action", "removed"));
        return list(storeId);
    }

    /**
     * Agent preferowany na głównego (np. komputer w biurze, nie kasa): odbiera rolę niepreferowanemu przy swoim
     * najbliższym żądaniu. Preferowany jest najwyżej jeden w sklepie, więc włączenie zdejmuje poprzedniego.
     */
    @Transactional
    public StoreAgentsResponse setPreferred(UUID storeId, UUID agentId, boolean preferred) {
        agents.findById(agentId)
                .filter(found -> found.getDeletedAt() == null && found.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono agenta"));
        if (preferred) {
            agents.clearPreferred(storeId);
        }
        agents.setPreferred(agentId, preferred);
        live.publish(storeId, "agent", Map.of("action", "preferred"));
        return list(storeId);
    }

    /**
     * Wyłącza komputer na jakiś czas albo włącza go z powrotem. Klucz działa dalej i komputer utrzymuje kontakt, ale nie
     * dostaje plików, makr ani roli głównego agenta; wybory sklepu (preferowany, komputer dla makr) zostają i wracają
     * po włączeniu. Makro, które już na nim trwa, kończy się normalnie, a czekające przejmują inne komputery.
     */
    @Transactional
    public StoreAgentsResponse setPaused(UUID storeId, UUID agentId, boolean paused, UUID actorId) {
        StoreAgent agent = agents.findById(agentId)
                .filter(found -> found.getDeletedAt() == null && found.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono agenta"));
        if (agent.isPaused() == paused) {
            return list(storeId);
        }
        if (paused) {
            agent.pause(users.getReferenceById(actorId));
        } else {
            agent.unpause();
        }
        agents.saveAndFlush(agent);
        if (paused) {
            agents.releaseLeader(storeId, agentId);
        }
        events.publishEvent(new AgentPauseChanged(storeId, agentId, paused));
        live.publish(storeId, "agent", Map.of("action", paused ? "paused" : "unpaused"));
        return list(storeId);
    }

    /** Oznacza komputer jako powolny; działa od następnego makra, trwające kończy się na starych limitach. */
    @Transactional
    public StoreAgentsResponse setSlow(UUID storeId, UUID agentId, boolean slow) {
        StoreAgent agent = agents.findById(agentId)
                .filter(found -> found.getDeletedAt() == null && found.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono agenta"));
        agent.markSlow(slow);
        agents.saveAndFlush(agent);
        live.publish(storeId, "agent", Map.of("action", "slow"));
        return list(storeId);
    }

    @Transactional(readOnly = true)
    public boolean slow(UUID agentId) {
        return agents.findById(agentId).map(StoreAgent::isSlow).orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean paused(UUID agentId) {
        return agents.findById(agentId).map(StoreAgent::isPaused).orElse(false);
    }

    @Transactional
    public StoreAgentsResponse restore(UUID storeId, UUID agentId) {
        StoreAgent agent = agents.findById(agentId)
                .filter(found -> found.getDeletedAt() != null && found.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono agenta"));
        agent.restore();
        live.publish(storeId, "agent", Map.of("action", "restored"));
        return list(storeId);
    }

    /** Wybór sklepu: pliki i foldery przez agenta ({@code true}) albo jak dotąd przez przeglądarkę. */
    @Transactional
    public StoreAgentsResponse setEnabled(UUID storeId, boolean enabled, UUID actorId) {
        StoreAgentSettings value = settings.findById(storeId).orElseGet(() -> new StoreAgentSettings(storeId));
        value.update(enabled, users.getReferenceById(actorId));
        settings.save(value);
        live.publish(storeId, "agent", Map.of("action", "settings", "enabled", enabled));
        return list(storeId);
    }

    @Transactional(readOnly = true)
    public boolean enabled(UUID storeId) {
        return settings.findById(storeId).map(StoreAgentSettings::isEnabled).orElse(false);
    }

    /** Stan agenta sklepu dla przeglądarki (najświeższy kontakt wśród aktywnych agentów, bez wyłączonych). */
    @Transactional(readOnly = true)
    public AgentStatusResponse status(UUID storeId) {
        boolean enabled = enabled(storeId);
        Instant now = Instant.now();
        // Główny agent (to on pilnuje folderów), bez niego agent z najświeższym kontaktem.
        UUID leader = agents.findLeader(storeId).orElse(null);
        List<StoreAgent> active = agents.findByStore(storeId).stream()
                .filter(agent -> agent.getDeletedAt() == null && !agent.isPaused()).toList();
        StoreAgent best = active.stream()
                .filter(agent -> agent.getId().equals(leader) && online(agent, now))
                .findFirst()
                .orElseGet(() -> active.stream()
                        .max((a, b) -> compare(a.getLastSeenAt(), b.getLastSeenAt()))
                        .orElse(null));
        if (best == null) {
            return new AgentStatusResponse(enabled, false, false, false, null, null, null, null, List.of(),
                    List.of());
        }
        boolean online = online(best, now);
        return new AgentStatusResponse(enabled, true, online, enabled && online && hours.open(now), best.getName(),
                best.getLastVersion(), best.getMachineName(), best.getLastSeenAt(),
                features.isOn(storeId, AgentFeature.FILE_SAVING) ? List.copyOf(folders(storeId).keySet()) : List.of(),
                watches(storeId).stream().map(AgentApi.Watch::kind).toList());
    }

    /**
     * Agent po kluczu z nagłówka; każde żądanie odświeża kontakt i dzierżawę głównego agenta (albo przejmuje ją, gdy
     * wygasła). Nieznany albo usunięty klucz = 403.
     */
    @Transactional
    public AgentContext authenticate(String key) {
        StoreAgent agent = (key == null || key.isBlank() ? java.util.Optional.<StoreAgent>empty()
                : agents.findByKeyHash(hash(key.strip())))
                .filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.forbidden("Nieznany klucz agenta sklepu"));
        agents.touch(agent.getId());
        Store store = agent.getStore();
        boolean leader = claimLeader(agent, store.getId());
        return new AgentContext(agent.getId(), store.getId(), store.getNumber(), store.getName(), agent.getName(),
                agent.isPreferred(), leader);
    }

    /**
     * Ping strumienia agenta ({@link AgentStreamService}): to samo co żądanie agenta, czyli kontakt i dzierżawa
     * głównego agenta. Zwraca, czy agent jest głównym; {@code null}, gdy klucz usunięto (strumień się zamyka).
     */
    @Transactional
    public Boolean keepAlive(UUID agentId, UUID storeId) {
        StoreAgent agent = agents.findById(agentId).filter(found -> found.getDeletedAt() == null).orElse(null);
        if (agent == null) {
            return null;
        }
        agents.touch(agentId);
        return claimLeader(agent, storeId);
    }

    /** Wyłączony komputer nie bierze roli głównego agenta, nawet gdy sklep nie ma innego. */
    private boolean claimLeader(StoreAgent agent, UUID storeId) {
        return !agent.isPaused()
                && !agents.claimLeader(storeId, agent.getId(), (int) LEADER_LEASE.toSeconds()).isEmpty();
    }

    @Transactional
    public AgentApi.HelloResponse hello(AgentContext agent, AgentApi.Hello request) {
        agents.hello(agent.agentId(), cut(request.version(), 50), cut(request.machineName(), 100),
                cut(request.user(), 100));
        return new AgentApi.HelloResponse(agent.storeId(), agent.storeNumber(), agent.storeName(), agent.agentName(),
                enabled(agent.storeId()), folders(agent.storeId()), watches(agent.storeId()), LONG_POLL_SECONDS,
                agent.leader(), agent.preferred(), hours.open(Instant.now()) ? downloads.agentUpdate().orElse(null) : null,
                features.isOn(agent.storeId(), AgentFeature.PRODUCT_FILE_CLEANUP), AgentLimits.VALUES,
                locations.get(agent.storeId()).locations().get(DefaultFolders.MERCALYS),
                freshness.today(agent.storeId()));
    }

    /**
     * Początek aktualizacji danych z Mercalys: automatyczną (start komputera, przejęcie roli) robi tylko główny agent,
     * a każdą najwyżej jeden komputer sklepu naraz (inaczej 409, agent kończy bez okna).
     */
    @Transactional
    public void startUpdate(AgentContext agent, boolean automatic) {
        if (!hours.allows(AgentMacroKind.DATA_UPDATE, Instant.now())) {
            throw ApiException.conflict("Agent ma przerwę: " + hours.reason(AgentMacroKind.DATA_UPDATE));
        }
        if (automatic && !agent.leader()) {
            throw ApiException.conflict("Dane z Mercalys aktualizuje główny agent sklepu");
        }
        // Aktualizacja zlecona ze strony idzie jako makro na komputerze sklepu: druga naraz drukowałaby to samo.
        if (macroJobs.existsActive(agent.storeId(), AgentMacroKind.DATA_UPDATE)) {
            throw ApiException.conflict("Dane z Mercalys aktualizuje teraz makro zlecone ze strony");
        }
        if (agents.startUpdate(agent.storeId(), agent.agentId()) == 0) {
            throw ApiException.conflict("Dane z Mercalys aktualizuje teraz inny komputer sklepu");
        }
    }

    /** Koniec aktualizacji danych (udanej albo nie): inny komputer może ją znów uruchomić. */
    @Transactional
    public void finishUpdate(AgentContext agent) {
        agents.finishUpdate(agent.storeId(), agent.agentId());
    }

    /** To samo z wynikiem z komputera: powiadomienie dla osób w sklepie (agent sprzed 1.13.0 wyniku nie podaje). */
    @Transactional
    public void updateFinished(AgentContext agent, AgentApi.UpdateFinished result) {
        if (agents.finishUpdate(agent.storeId(), agent.agentId()) == 0) {
            return;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("action", "update-finished");
        fields.put("computer", agent.agentName());
        fields.put("ok", result == null ? null : result.ok());
        fields.put("message", result == null ? null : cut(result.message(), 600));
        live.publish(agent.storeId(), "agent", fields);
    }

    /** Foldery zapisu sklepu: klucz folderu przeglądarki → ścieżka na dysku. */
    @Transactional(readOnly = true)
    public Map<String, String> folders(UUID storeId) {
        Map<String, String> folders = new LinkedHashMap<>();
        ProtoSettingsResponse proto = protoSettings.get(storeId);
        folders.put(PROTO_FOLDER_KEY, proto.folderPath());
        if (proto.productFileFolderPath() != null && !proto.productFileFolderPath().isBlank()) {
            folders.put(PRODUCT_FILE_KEY, proto.productFileFolderPath());
        }
        locations.get(storeId).locations().forEach((key, value) -> {
            if (key.startsWith(FOLDER_PREFIX) && value != null && !value.isBlank() && looksLikeFolder(value)) {
                folders.put(key.substring(FOLDER_PREFIX.length()), value.strip());
            }
        });
        // Foldery tylko do odczytu (pilnowane), nie do zapisu.
        folders.remove("price-files");
        folders.remove("price-files:" + storeId);
        folders.remove("mea-athos:" + storeId);
        return folders;
    }

    /** Foldery do pilnowania. */
    @Transactional(readOnly = true)
    public List<AgentApi.Watch> watches(UUID storeId) {
        Map<String, String> values = locations.get(storeId).locations();
        String proto = protoSettings.get(storeId).folderPath();
        Set<AgentFeature> off = features.off(storeId);
        List<AgentApi.Watch> watches = new ArrayList<>();
        // Folder cen z kasy: ścieżka sklepu z ustawień (front zapisuje ją pod `folder:price-files`), bez niej folder PROTO.
        String traceart = firstFolder(values.get(FOLDER_PREFIX + "price-files"),
                values.get(FOLDER_PREFIX + "price-files:" + storeId), proto);
        if (!off.contains(AgentFeature.PRICE_FILES)) {
            watches.add(new AgentApi.Watch(TRACEART, traceart, true, "^TRACEART_\\d{8}_\\d{6}(_.*)?$"));
        }
        if (!off.contains(AgentFeature.PRICE_CONTROL_FILES)) {
            watches.add(new AgentApi.Watch(CTRLPRIX, proto, true, "^CTRLPRIX_.+\\.traite\\d+$"));
        }
        String athos = values.get(FOLDER_PREFIX + "mea-athos:" + storeId);
        if (athos != null && looksLikeFolder(athos) && !off.contains(AgentFeature.ATHOS)) {
            watches.add(new AgentApi.Watch(ATHOS, athos.strip(), false, "^Histo\\.Log$"));
        }
        // Raporty Importu danych (tylko przy pracy przez agenta): agent wgrywa je sam i usuwa wgrane następnego dnia.
        watches.addAll(reports.watches(storeId));
        return watches;
    }

    private static String firstFolder(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank() && looksLikeFolder(value)) {
                return value.strip();
            }
        }
        return values[values.length - 1];
    }

    public static boolean online(StoreAgent agent, Instant now) {
        return agent.getDeletedAt() == null && agent.getLastSeenAt() != null
                && agent.getLastSeenAt().isAfter(now.minus(ONLINE_WINDOW));
    }

    /** Ścieżka folderu (dysk z literą albo ścieżka sieciowa), a nie podpowiedź z wielokropkiem. */
    private static boolean looksLikeFolder(String value) {
        String path = value.strip();
        return !path.contains("…") && (path.matches("^[A-Za-z]:\\\\.*") || path.startsWith("\\\\"));
    }

    private static int compare(Instant a, Instant b) {
        if (a == null) {
            return b == null ? 0 : -1;
        }
        return b == null ? 1 : a.compareTo(b);
    }

    private static StoreAgentResponse withKey(StoreAgentResponse item, String key) {
        return new StoreAgentResponse(item.id(), item.name(), item.createdAt(), item.createdBy(), item.lastSeenAt(),
                item.lastVersion(), item.machineName(), item.machineUser(), item.online(), item.preferred(),
                item.leader(), item.deletedAt(), key, item.anydeskId(), item.remoteHelp(),
                item.pausedAt(), item.pausedBy(), item.slow());
    }

    private static String cut(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip();
        return text.length() > max ? text.substring(0, max) : text;
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
