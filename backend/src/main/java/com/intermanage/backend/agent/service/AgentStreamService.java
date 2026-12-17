package com.intermanage.backend.agent.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.intermanage.backend.agent.component.AgentMachineStates;
import com.intermanage.backend.agent.component.AgentRemoteHelp;
import com.intermanage.backend.agent.dto.AgentApi;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.store.service.StoreFileQueueService;

/**
 * Jedno stałe połączenie agenta z serwerem (agent od 1.18.0, {@code GET /api/store-agent/stream}, Server-Sent Events)
 * zamiast dwóch long pollingów (pliki i makra). Serwer pisze do agenta:
 * <ul>
 * <li>{@code ping} {@code {leader}} od razu i co 20 s: podtrzymuje połączenie (Cloudflare zrywa bezczynne po 100 s),
 * a przy okazji odświeża kontakt agenta i dzierżawę głównego agenta ({@link StoreAgentService#keepAlive}) i przedłuża
 * zgłoszony stan komputera ({@link AgentMachineStates#keepAlive}); agent bez pingu przez minutę łączy się od nowa,</li>
 * <li>{@code files} {@code {}}: w kolejce sklepu są pliki, agent bierze je {@code POST /file-queue/claim},</li>
 * <li>{@code macro} {@code {offer, remoteHelp}}: makro zaproponowane temu komputerowi albo prośba o AnyDeska,</li>
 * <li>{@code data} {@code {dataUpdate}}: stan dzisiejszych danych sklepu, po połączeniu i co minutę,</li>
 * <li>{@code portal} {@code {}}: czeka sprawdzenie stron portalu Grupy Muszkieterów ({@code PortalService}).</li>
 * </ul>
 * Stan komputera agent zgłasza krótkim żądaniem tylko przy zmianie ({@code POST /machine-state}). Jedno połączenie na
 * agenta: nowe zamyka poprzednie. Backend jest jeden, więc połączenia są w pamięci. Zapis do połączenia idzie w tle,
 * kolejką jak w {@code LiveEvents}: zawieszone połączenie wstrzymuje tylko siebie.
 */
@Service
public class AgentStreamService {

    private static final Logger log = LoggerFactory.getLogger(AgentStreamService.class);
    public static final long PING_MILLIS = 20_000;
    /**
     * Połączenie zamykamy co 4 godziny (agent łączy się od razu od nowa), żeby nie wisiało w nieskończoność. Rzadko, bo
     * każde nowe połączenie to wpis w logach sieci sklepu (zapora, SentinelOne).
     */
    private static final long STREAM_MILLIS = Duration.ofHours(4).toMillis();
    /** Stan komputera obowiązuje tyle od ostatniego pingu (trzy pingi i zapas). */
    public static final Duration STATE_VALID = Duration.ofSeconds(70);
    /** Co który ping idzie stan dzisiejszych danych (co minutę). */
    private static final int DATA_EVERY = 3;

    @FunctionalInterface
    private interface Write {
        void to(SseEmitter emitter) throws IOException;
    }

    private final class Connection {
        private final StoreAgentService.AgentContext agent;
        private final SseEmitter emitter;
        private final ConcurrentLinkedQueue<Write> writes = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean draining = new AtomicBoolean();
        private final AtomicBoolean pinging = new AtomicBoolean();
        private final AtomicLong pings = new AtomicLong();

        private Connection(StoreAgentService.AgentContext agent, SseEmitter emitter) {
            this.agent = agent;
            this.emitter = emitter;
        }

        boolean open() {
            return connections.get(agent.agentId()) == this;
        }

        void enqueue(Write write) {
            writes.add(write);
            if (draining.compareAndSet(false, true)) {
                Thread.ofVirtual().name("agent-stream-write").start(this::drain);
            }
        }

        void send(String name, Object data) {
            enqueue(emitter -> emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON)));
        }

        private void drain() {
            for (;;) {
                Write write;
                while ((write = writes.poll()) != null) {
                    if (!open()) {
                        writes.clear();
                        continue;
                    }
                    try {
                        write.to(emitter);
                    } catch (IOException | IllegalStateException e) {
                        close();
                    }
                }
                draining.set(false);
                if (writes.isEmpty() || !draining.compareAndSet(false, true)) {
                    return;
                }
            }
        }

        void close() {
            if (connections.remove(agent.agentId(), this)) {
                writes.clear();
                Thread.ofVirtual().name("agent-stream-close").start(emitter::complete);
            }
        }
    }

    private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
    private final StoreAgentService agents;
    private final AgentMacroService macros;
    private final AgentMachineStates states;
    private final AgentRemoteHelp remoteHelp;
    private final AgentDataFreshnessService freshness;
    private final StoreFileQueueService fileQueue;
    /** Koniec okna ostatniego sprawdzenia wygasłych przydziałów ({@link #signalExpiredClaims}). */
    private volatile Instant claimsCheckedUntil = Instant.now();

    public AgentStreamService(StoreAgentService agents, AgentMacroService macros, AgentMachineStates states,
            AgentRemoteHelp remoteHelp, AgentDataFreshnessService freshness, StoreFileQueueService fileQueue) {
        this.fileQueue = fileQueue;
        this.agents = agents;
        this.macros = macros;
        this.states = states;
        this.remoteHelp = remoteHelp;
        this.freshness = freshness;
    }

    public SseEmitter subscribe(StoreAgentService.AgentContext agent) {
        SseEmitter emitter = new SseEmitter(STREAM_MILLIS);
        Connection connection = new Connection(agent, emitter);
        states.reconnected(agent.agentId());
        Connection previous = connections.put(agent.agentId(), connection);
        if (previous != null) {
            // Agent połączył się od nowa (zerwane łącze, ponowne uruchomienie): stare połączenie już nic nie dostanie.
            previous.writes.clear();
            Thread.ofVirtual().name("agent-stream-close").start(previous.emitter::complete);
        }
        Runnable remove = () -> connections.remove(agent.agentId(), connection);
        emitter.onCompletion(remove);
        emitter.onTimeout(() -> {
            remove.run();
            emitter.complete();
        });
        emitter.onError(error -> remove.run());
        // Pierwsze wiadomości od razu: agent wie, że połączenie działa, i dostaje to, co na niego czeka.
        connection.enqueue(sse -> sse.send(SseEmitter.event().reconnectTime(5_000)));
        connection.send("ping", new AgentApi.StreamPing(agent.leader()));
        connection.send("files", Map.of());
        connection.enqueue(sse -> {
            AgentMacroApi.PollResponse offered = macro(connection.agent);
            if (offered != null) {
                sse.send(SseEmitter.event().name("macro").data(offered, MediaType.APPLICATION_JSON));
            }
        });
        connection.enqueue(sse -> sse.send(SseEmitter.event().name("data")
                .data(data(connection.agent), MediaType.APPLICATION_JSON)));
        return emitter;
    }

    /**
     * Stan komputera zgłoszony przy zmianie: obowiązuje, dopóki pingi strumienia go przedłużają. Odpowiedź niesie
     * makro i prośbę o AnyDeska jak wiadomość {@code macro} (agent nie zaczyna drugi raz tego, co już robi).
     */
    public AgentMacroApi.PollResponse reportState(StoreAgentService.AgentContext agent,
            AgentMacroApi.MachineState request) {
        remoteHelp.report(agent.agentId(), request.anydeskId(), request.anydeskReady());
        AgentMacroApi.Offer offer = macros.report(agent, request.state(), STATE_VALID).offer();
        return new AgentMacroApi.PollResponse(offer, null,
                remoteHelp.pending(agent.agentId(), request.remoteHelpHandled(), Instant.now()));
    }

    /** Czy agent ma otwarty strumień (testy, diagnostyka). */
    public boolean connected(UUID agentId) {
        return connections.containsKey(agentId);
    }

    /** Czy któryś agent sklepu ma otwarty strumień. */
    public boolean storeConnected(UUID storeId) {
        return connections.values().stream().anyMatch(connection -> connection.agent.storeId().equals(storeId));
    }

    /**
     * Sygnał {@code portal} dla agentów sklepu (agent od 1.20.0): czeka sprawdzenie portalu, główny agent bierze je
     * {@code POST /portal/next}. Starsze agenty nieznaną wiadomość pomijają.
     */
    public void signalPortal(UUID storeId) {
        connections.values().stream().filter(connection -> connection.agent.storeId().equals(storeId))
                .forEach(connection -> connection.send("portal", Map.of()));
    }

    @Scheduled(fixedDelay = PING_MILLIS, initialDelay = PING_MILLIS)
    public void ping() {
        // Każde połączenie we własnym wątku: zapytania do bazy jednego agenta nie wstrzymują pozostałych.
        connections.values().forEach(connection -> {
            if (connection.pinging.compareAndSet(false, true)) {
                Thread.ofVirtual().name("agent-stream-ping").start(() -> {
                    try {
                        ping(connection);
                    } finally {
                        connection.pinging.set(false);
                    }
                });
            }
        });
    }

    private void ping(Connection connection) {
        StoreAgentService.AgentContext agent = connection.agent;
        Boolean leader;
        try {
            leader = agents.keepAlive(agent.agentId(), agent.storeId());
        } catch (RuntimeException e) {
            log.warn("Ping strumienia agenta sklepu {} nie odświeżył kontaktu", agent.storeNumber(), e);
            leader = agent.leader();
        }
        if (leader == null) {
            // Klucz usunięty w Ustawieniach sklepu: agent przy ponownym połączeniu dostanie 403.
            connection.close();
            return;
        }
        states.keepAlive(agent.agentId(), Instant.now(), STATE_VALID);
        connection.send("ping", new AgentApi.StreamPing(leader));
        if (connection.pings.incrementAndGet() % DATA_EVERY == 0) {
            connection.send("data", data(agent));
        }
    }

    /** Po zatwierdzeniu pliku w kolejce: sygnał dla wszystkich agentów sklepu (plik bierze pierwszy chętny). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onFileQueued(StoreFileQueueService.FileQueued event) {
        connections.values().stream().filter(connection -> connection.agent.storeId().equals(event.storeId()))
                .forEach(connection -> connection.send("files", Map.of()));
    }

    /**
     * Przydział pliku wygasł bez zapisu (agent albo przeglądarka nie zdążyli): plik znowu czeka, więc agenci sklepu
     * dostają sygnał {@code files}, jak po dodaniu pliku. Dzięki temu zapasowe pytanie agenta o pliki
     * ({@code fileClaimSeconds}) może być rzadkie: przydział wygasły wraca do agenta po minucie, a nie po kilku.
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void signalExpiredClaims() {
        Instant from = claimsCheckedUntil;
        Instant to = Instant.now();
        claimsCheckedUntil = to;
        if (connections.isEmpty()) {
            return;
        }
        try {
            Set<UUID> stores = Set.copyOf(fileQueue.storesWithClaimsExpired(from, to));
            if (stores.isEmpty()) {
                return;
            }
            connections.values().stream().filter(connection -> stores.contains(connection.agent.storeId()))
                    .forEach(connection -> connection.send("files", Map.of()));
        } catch (RuntimeException e) {
            log.warn("Nie udało się sprawdzić wygasłych przydziałów plików", e);
        }
    }

    /** Po zatwierdzeniu: makro zaproponowane komputerowi idzie do niego od razu. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOffered(AgentMacroService.MacroOffered event) {
        pushMacro(event.agentId());
    }

    /** Komputer włączony z powrotem: pliki, które czekały bez żadnego komputera, bierze od razu. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPauseChanged(StoreAgentService.AgentPauseChanged event) {
        Connection connection = connections.get(event.agentId());
        if (!event.paused() && connection != null) {
            connection.send("files", Map.of());
        }
    }

    /** Prośba o uruchomienie AnyDeska idzie do agenta od razu. */
    @EventListener
    public void onRemoteHelp(AgentMacroWaitService.RemoteHelpRequested event) {
        pushMacro(event.agentId());
    }

    private void pushMacro(UUID agentId) {
        Connection connection = connections.get(agentId);
        if (connection == null) {
            return;
        }
        // Treść odczytuje wątek zapisu, nie wątek żądania, które zleciło makro.
        connection.enqueue(sse -> {
            AgentMacroApi.PollResponse offered = macro(connection.agent);
            if (offered != null) {
                sse.send(SseEmitter.event().name("macro").data(offered, MediaType.APPLICATION_JSON));
            }
        });
    }

    /** Makro zaproponowane agentowi i czekająca prośba o AnyDeska; {@code null}, gdy nie ma żadnego. */
    private AgentMacroApi.PollResponse macro(StoreAgentService.AgentContext agent) {
        try {
            AgentMacroApi.Offer offer = macros.offered(agent).offer();
            UUID help = remoteHelp.pending(agent.agentId(), null, Instant.now());
            return offer == null && help == null ? null : new AgentMacroApi.PollResponse(offer, null, help);
        } catch (RuntimeException e) {
            log.warn("Nie udało się przekazać makra agentowi sklepu {}", agent.storeNumber(), e);
            return null;
        }
    }

    private AgentApi.StreamData data(StoreAgentService.AgentContext agent) {
        try {
            return new AgentApi.StreamData(freshness.today(agent.storeId()));
        } catch (RuntimeException e) {
            log.warn("Nie udało się sprawdzić aktualności danych sklepu {}", agent.storeNumber(), e);
            return new AgentApi.StreamData(null);
        }
    }
}
