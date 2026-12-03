package com.intermanage.backend.agent.component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Pomoc zdalna przez IntermanageDesk (AnyDesk pod naszą nazwą w Dokumentach; agent od 1.16.0, AutoJob od 0.91). Działa
 * na komputerze sklepu tylko po uruchomieniu, więc „Połącz zdalnie” prosi komputer o jego uruchomienie: agent odbiera
 * prośbę w czekaniu na makra i zostawia AutoJob plik {@code makra\anydesk.start} (agent sam programów nie uruchamia, patrz SentinelOne).
 *
 * <p>Agent przy każdym czekaniu na makra podaje ID AnyDeska (z {@code system.conf}) i czy AutoJob umie go uruchomić.
 * Tylko w pamięci (backend jest jeden): po restarcie wraca przy następnym zgłoszeniu, najpóźniej po ok. minucie.
 * Prośba ma własny znacznik, który agent odsyła po wykonaniu, więc zgubiona odpowiedź nie gubi prośby, a wykonana nie
 * wraca drugi raz.
 */
@Component
public class AgentRemoteHelp {

    /** Tyle prośba czeka na agenta: później człowiek i tak kliknie jeszcze raz. */
    public static final Duration REQUEST_VALID = Duration.ofMinutes(2);
    /** ID AnyDeska: same cyfry (np. 123 456 789 zapisane bez spacji). */
    private static final Pattern ID = Pattern.compile("^\\d{6,12}$");

    /** Co agent zgłosił: ID AnyDeska ({@code null} = nieznane) i czy AutoJob go uruchomi. */
    public record Info(String anydeskId, boolean ready) {
    }

    private record Request(UUID token, Instant validUntil) {
    }

    private final Map<UUID, Info> infos = new ConcurrentHashMap<>();
    private final Map<UUID, Request> requests = new ConcurrentHashMap<>();

    public void report(UUID agentId, String anydeskId, Boolean ready) {
        String id = anydeskId == null ? null : anydeskId.replace(" ", "").strip();
        infos.put(agentId, new Info(id != null && ID.matcher(id).matches() ? id : null, Boolean.TRUE.equals(ready)));
    }

    public Optional<Info> get(UUID agentId) {
        return Optional.ofNullable(infos.get(agentId));
    }

    /** Nowa prośba o uruchomienie AnyDeska (zastępuje poprzednią). */
    public UUID request(UUID agentId, Instant now) {
        UUID token = UUID.randomUUID();
        requests.put(agentId, new Request(token, now.plus(REQUEST_VALID)));
        return token;
    }

    /**
     * Prośba do przekazania agentowi, który zgłosił wykonanie {@code handled}: ta sama już wykonana = brak. Wykonaną
     * zdejmujemy.
     */
    public UUID pending(UUID agentId, UUID handled, Instant now) {
        Request request = requests.get(agentId);
        if (request == null) {
            return null;
        }
        if (!request.validUntil().isAfter(now) || request.token().equals(handled)) {
            requests.remove(agentId, request);
            return null;
        }
        return request.token();
    }
}
