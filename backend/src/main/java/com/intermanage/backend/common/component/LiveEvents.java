package com.intermanage.backend.common.component;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tools.jackson.databind.json.JsonMapper;

/**
 * Wiadomości na żywo dla przeglądarek (Server-Sent Events, {@code GET /api/stores/{storeId}/live}). Backend jest jeden,
 * więc połączenia są w pamięci, osobno dla każdego sklepu. Wiadomość to sam sygnał ({@code topic} i kilka pól bez
 * danych wrażliwych): przeglądarka odświeża po nim swoje zapytania. Wysyłamy ją po zatwierdzeniu transakcji, żeby
 * przeglądarka, która od razu zapyta, widziała już zmianę.
 *
 * <p>Co 20 s każde połączenie dostaje komentarz {@code :ping} (Cloudflare zrywa bezczynne po 100 s), a przy okazji
 * sprawdzamy, czy jego właściciel dalej ma dostęp ({@link Subscription#stillValid}): wygasły token, konto w tle albo
 * odebrany sklep zamykają strumień.
 *
 * <p>Zapis do połączeń idzie w tle, osobną kolejką dla każdego połączenia ({@link Subscription#enqueue}), nigdy w wątku
 * żądania ani zadania w tle. Połączenie karty zamkniętej albo odświeżonej (F5) przez Cloudflare i nginx jeszcze przez
 * chwilę wygląda na otwarte, a zapis do niego wisi do limitu czasu: wcześniej wysyłka wiadomości na czacie czekała na
 * to kilkadziesiąt sekund (autor jest członkiem rozmowy, więc sygnał szedł też do jego martwego strumienia), a ping
 * blokował wspólny wątek zadań {@code @Scheduled}.
 */
@Component
public class LiveEvents {

    private static final Logger log = LoggerFactory.getLogger(LiveEvents.class);

    /** Zapis do połączenia: wiadomość, komentarz albo zamknięcie. */
    @FunctionalInterface
    private interface Write {
        void to(SseEmitter emitter) throws IOException;
    }

    /** Jedno połączenie: kto słucha i do kiedy (ważność tokenu), z własną kolejką zapisów. */
    private static final class Subscription {
        private final UUID userId;
        private final Instant expiresAt;
        private final SseEmitter emitter;
        private final BooleanSupplier stillValid;
        private final Set<Subscription> set;
        private final ConcurrentLinkedQueue<Write> writes = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean draining = new AtomicBoolean();

        private Subscription(UUID userId, Instant expiresAt, SseEmitter emitter, BooleanSupplier stillValid,
                Set<Subscription> set) {
            this.userId = userId;
            this.expiresAt = expiresAt;
            this.emitter = emitter;
            this.stillValid = stillValid;
            this.set = set;
        }

        /** Zapis po kolei w wirtualnym wątku: zawieszone połączenie wstrzymuje tylko siebie. */
        void enqueue(Write write) {
            writes.add(write);
            if (draining.compareAndSet(false, true)) {
                Thread.ofVirtual().name("live-write").start(this::drain);
            }
        }

        private void drain() {
            for (;;) {
                Write write;
                while ((write = writes.poll()) != null) {
                    if (!set.contains(this)) {
                        // Połączenie zamknięte: dalsze zapisy przepadają (przeglądarka po ponownym połączeniu odświeża).
                        writes.clear();
                        continue;
                    }
                    try {
                        write.to(emitter);
                    } catch (IOException | IllegalStateException e) {
                        set.remove(this);
                        writes.clear();
                    }
                }
                draining.set(false);
                // Zapis dodany po opróżnieniu, a przed zdjęciem znacznika: ten wątek go jeszcze wyśle.
                if (writes.isEmpty() || !draining.compareAndSet(false, true)) {
                    return;
                }
            }
        }

        /** Usuwa połączenie z listy i zamyka je w tle. */
        void close() {
            if (set.remove(this)) {
                writes.clear();
                Thread.ofVirtual().name("live-close").start(emitter::complete);
            }
        }
    }

    private final Map<UUID, Set<Subscription>> byStore = new ConcurrentHashMap<>();
    private final JsonMapper json;

    public LiveEvents(JsonMapper json) {
        this.json = json;
    }

    /** Nowe połączenie; zamyka się samo po wygaśnięciu tokenu (najpóźniej przy kolejnym pingu). */
    public SseEmitter subscribe(UUID storeId, UUID userId, Instant expiresAt, BooleanSupplier stillValid) {
        long timeout = Math.max(1_000, expiresAt.toEpochMilli() - System.currentTimeMillis());
        SseEmitter emitter = new SseEmitter(timeout);
        Set<Subscription> set = byStore.computeIfAbsent(storeId, key -> ConcurrentHashMap.newKeySet());
        Subscription subscription = new Subscription(userId, expiresAt, emitter, stillValid, set);
        set.add(subscription);
        Runnable remove = () -> set.remove(subscription);
        emitter.onCompletion(remove);
        emitter.onTimeout(() -> {
            remove.run();
            emitter.complete();
        });
        emitter.onError(error -> remove.run());
        try {
            // Pierwsza wiadomość od razu: przeglądarka wie, że połączenie działa (i nginx wysyła nagłówki).
            emitter.send(SseEmitter.event().comment("connected"));
            emitter.send(SseEmitter.event().reconnectTime(5_000));
        } catch (IOException | IllegalStateException e) {
            remove.run();
        }
        return emitter;
    }

    /** Wysyła wiadomość wszystkim połączeniom sklepu, po zatwierdzeniu bieżącej transakcji (bez niej od razu). */
    public void publish(UUID storeId, String topic, Map<String, ?> fields) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("topic", topic);
        message.putAll(fields);
        afterCommit(() -> send(storeId, message));
    }

    /**
     * Wysyła wiadomość wskazanym kontom, w każdym sklepie, w którym mają otwarty strumień (czat nie należy do jednego
     * sklepu). Po zatwierdzeniu bieżącej transakcji.
     */
    public void publishToUsers(Collection<UUID> userIds, String topic, Map<String, ?> fields) {
        if (userIds.isEmpty()) {
            return;
        }
        Set<UUID> users = Set.copyOf(userIds);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("topic", topic);
        message.putAll(fields);
        afterCommit(() -> {
            String data = serialize(message);
            if (data == null) {
                return;
            }
            byStore.values().forEach(set -> set.stream().filter(sub -> users.contains(sub.userId))
                    .forEach(sub -> deliver(sub, data)));
        });
    }

    /** Zamyka połączenia osoby (konto przeszło do tła albo się wylogowało); przeglądarka połączy się od nowa. */
    public void closeUser(UUID userId) {
        byStore.values().forEach(set -> set.stream().filter(sub -> sub.userId.equals(userId)).toList()
                .forEach(Subscription::close));
    }

    /** Które z podanych kont mają teraz otwarty strumień (aplikacja działa w przeglądarce albo w telefonie). */
    public Set<UUID> connected(Collection<UUID> userIds) {
        Set<UUID> wanted = Set.copyOf(userIds);
        Set<UUID> result = new HashSet<>();
        byStore.values().forEach(set -> set.forEach(sub -> {
            if (wanted.contains(sub.userId)) {
                result.add(sub.userId);
            }
        }));
        return result;
    }

    /** Liczba połączeń sklepu (testy, diagnostyka). */
    public int connections(UUID storeId) {
        Set<Subscription> set = byStore.get(storeId);
        return set == null ? 0 : set.size();
    }

    @Scheduled(fixedDelay = 20_000, initialDelay = 20_000)
    void ping() {
        Instant now = Instant.now();
        byStore.values().forEach(set -> set.forEach(sub -> {
            boolean valid;
            try {
                valid = sub.expiresAt.isAfter(now) && sub.stillValid.getAsBoolean();
            } catch (RuntimeException e) {
                valid = false;
            }
            if (!valid) {
                sub.close();
                return;
            }
            sub.enqueue(emitter -> emitter.send(SseEmitter.event().comment("ping")));
        }));
    }

    private void send(UUID storeId, Map<String, Object> message) {
        Set<Subscription> set = byStore.get(storeId);
        if (set == null || set.isEmpty()) {
            return;
        }
        String data = serialize(message);
        if (data == null) {
            return;
        }
        for (Subscription sub : set) {
            deliver(sub, data);
        }
    }

    private String serialize(Map<String, Object> message) {
        try {
            return json.writeValueAsString(message);
        } catch (RuntimeException e) {
            log.warn("Nie udało się przygotować wiadomości na żywo {}", message.get("topic"), e);
            return null;
        }
    }

    private static void deliver(Subscription sub, String data) {
        sub.enqueue(emitter -> emitter.send(SseEmitter.event().data(data, MediaType.APPLICATION_JSON)));
    }

    /** Uruchamia po zatwierdzeniu bieżącej transakcji albo od razu, gdy jej nie ma. */
    public static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
