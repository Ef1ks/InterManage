package com.intermanage.backend.agent.component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Stan komputerów z agentem, zgłaszany przez agenta przy czekaniu na makra (od 1.9.0 przy każdej zmianie i co kilkadziesiąt
 * sekund, starszy agent co 3 s): ile sekund nikt nie ruszał myszy ani klawiatury, czy ekran jest zablokowany, czy działa
 * odtwarzacz makr i czy komputer wykonuje już makro.
 * Tylko w pamięci (backend jest jeden): po restarcie stan wraca przy następnym zgłoszeniu. Wersja odtwarzacza jest też
 * w bazie ({@code store_agents.player_version}), żeby wymogi wersji działały bez zgłoszenia po restarcie.
 */
@Component
public class AgentMachineStates {

    /** Stan bez odświeżenia tyle po zapowiedzianym czasie = agent nie czeka na makra (wyłączony, brak sieci). */
    public static final Duration FRESH = Duration.ofSeconds(20);

    /**
     * @param idleSeconds bezczynność w chwili zgłoszenia
     * @param playerVersion wersja odtwarzacza, np. {@code 0.65} ({@code null} = agent sprzed 1.8.0)
     * @param validUntil do kiedy stan obowiązuje bez kolejnego zgłoszenia
     */
    public record State(int idleSeconds, boolean locked, boolean playerRunning, boolean busy, String playerVersion,
            Instant reportedAt, Instant validUntil) {

        /** Odtwarzacz w wersji co najmniej {@code 0.<minor>}. */
        public boolean playerAtLeast(int minor) {
            return playerAtLeast(0, minor);
        }

        /** Odtwarzacz w wersji co najmniej {@code <major>.<minor>} (AutoJob od 1.00; 1.01 = 1 i 1). */
        public boolean playerAtLeast(int major, int minor) {
            return versionAtLeast(playerVersion, major, minor);
        }

        State unlocked() {
            return new State(idleSeconds, false, playerRunning, busy, playerVersion, reportedAt, validUntil);
        }

        public boolean fresh(Instant now) {
            return validUntil.isAfter(now);
        }

        /** Ruch przy komputerze agent zgłasza od razu, więc między zgłoszeniami bezczynność tylko rośnie. */
        public int idleAt(Instant now) {
            return idleSeconds + (int) Math.clamp(Duration.between(reportedAt, now).toSeconds(), 0, 3600);
        }
    }

    /** Wersja odtwarzacza co najmniej {@code <major>.<minor>} ({@code null} i nieczytelna = nie). */
    public static boolean versionAtLeast(String version, int major, int minor) {
        if (version == null || !version.matches("\\d{1,4}\\.\\d{1,5}(\\..*)?")) {
            return false;
        }
        String[] parts = version.split("\\.");
        int playerMajor = Integer.parseInt(parts[0]);
        return playerMajor > major || playerMajor == major && Integer.parseInt(parts[1]) >= minor;
    }

    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    /** Ostatni kontakt komputera: zgłoszenie stanu albo ping jego strumienia (agent od 1.18.0). */
    private final Map<UUID, Instant> seen = new ConcurrentHashMap<>();
    /** Komputery, które połączyły się od nowa i jeszcze nie zgłosiły stanu (stary stan mógł przedłużyć ping). */
    private final Set<UUID> reconnected = ConcurrentHashMap.newKeySet();
    /** Kiedy komputer oddał wynik ostatniego makra. */
    private final Map<UUID, Instant> finished = new ConcurrentHashMap<>();
    private final Instant startedAt = Instant.now();

    /** Zwraca poprzedni, jeszcze ważny stan ({@code null}: komputer milczał albo właśnie połączył się od nowa). */
    public State report(UUID agentId, int idleSeconds, boolean locked, boolean playerRunning, boolean busy,
            String playerVersion, Instant now, Duration validFor) {
        State previous = states.put(agentId, new State(Math.max(0, idleSeconds), locked, playerRunning, busy,
                playerVersion, now, now.plus(validFor)));
        seen.put(agentId, now);
        boolean afterReconnect = reconnected.remove(agentId);
        return afterReconnect || previous == null || !previous.fresh(now) ? null : previous;
    }

    /** Agent otworzył nowy strumień: jego następne zgłoszenie liczy się jak pierwsze. */
    public void reconnected(UUID agentId) {
        reconnected.add(agentId);
    }

    /**
     * Strumień agenta żyje (ping co 20 s): zgłoszony stan obowiązuje dalej, bo agent zgłasza tylko zmiany. Bez
     * zgłoszonego stanu nic się nie dzieje (agent zgłosi go zaraz po połączeniu).
     */
    public void keepAlive(UUID agentId, Instant now, Duration validFor) {
        State state = states.computeIfPresent(agentId, (key, current) -> current.validUntil().isAfter(now.plus(validFor))
                ? current
                : new State(current.idleSeconds(), current.locked(), current.playerRunning(), current.busy(),
                        current.playerVersion(), current.reportedAt(), now.plus(validFor)));
        if (state != null) {
            seen.put(agentId, now);
        }
    }

    /**
     * Od kiedy komputer milczy: ostatnie zgłoszenie albo ping jego strumienia, a bez zgłoszenia start serwera. Restart (wdrożenie) w trakcie makra
     * nie może go uznać za zgubione, zanim agent zdąży się odezwać.
     */
    public Instant lastSeen(UUID agentId) {
        State state = agentId == null ? null : states.get(agentId);
        if (state == null) {
            return startedAt;
        }
        Instant last = seen.get(agentId);
        return last != null && last.isAfter(state.reportedAt()) ? last : state.reportedAt();
    }

    /** Czy komputer milczy dłużej, niż zapowiedział (po starcie serwera dopiero po {@link #FRESH}). */
    public boolean silent(UUID agentId, Instant now) {
        State state = agentId == null ? null : states.get(agentId);
        return state == null ? !startedAt.plus(FRESH).isAfter(now) : !state.fresh(now);
    }

    public Optional<State> get(UUID agentId) {
        return Optional.ofNullable(states.get(agentId));
    }

    /** Komputer oddał wynik makra: zgłoszenie „zajęty” sprzed tej chwili już nie obowiązuje przy przydziale. */
    public void macroFinished(UUID agentId, Instant now) {
        finished.put(agentId, now);
    }

    /**
     * Stan do przydziału makra. Agent zgłasza „wolny” dopiero do 2 s po wysłaniu wyniku, a makro zlecone zaraz po
     * poprzednim szło przez to na inny komputer. Automaty ({@code canRun}) dalej czekają na zgłoszenie agenta
     * ({@link #get}), żeby nie wyprzedzały makr, które idą jedno po drugim.
     */
    public Optional<State> forOffer(UUID agentId) {
        return get(agentId).map(state -> {
            Instant end = finished.get(agentId);
            return !state.busy() || end == null || !end.isAfter(state.reportedAt()) ? state
                    : new State(state.idleSeconds(), state.locked(), state.playerRunning(), false,
                            state.playerVersion(), state.reportedAt(), state.validUntil());
        });
    }
}
