package com.intermanage.backend.admin.component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.scheduling.support.ScheduledTaskObservationContext;
import org.springframework.stereotype.Component;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;

/**
 * Liczy wykonania zadań w tle ({@code @Scheduled}) od startu backendu: ile razy, ile z błędem, jak długo ostatnio i
 * najdłużej, ostatni błąd. Spring obserwuje każde wykonanie (Micrometer Observation), a ten handler dostaje jego start
 * i koniec. Ostatnie wykonanie i następny termin podaje sam Spring ({@code ScheduledTaskHolder}).
 */
@Component
public class ScheduledJobMonitor implements ObservationHandler<ScheduledTaskObservationContext> {

    private static final String STARTED = ScheduledJobMonitor.class.getName() + ".started";

    /** Liczniki jednego zadania; klucz to {@code Klasa.metoda}. */
    public static final class Stats {
        private long runs;
        private long failures;
        private long lastDurationMs;
        private long maxDurationMs;
        private Instant lastFinishedAt;
        private Instant lastFailureAt;
        private String lastError;

        synchronized void finished(long durationMs, Throwable error) {
            runs++;
            lastDurationMs = durationMs;
            maxDurationMs = Math.max(maxDurationMs, durationMs);
            lastFinishedAt = Instant.now();
            if (error != null) {
                failures++;
                lastFailureAt = lastFinishedAt;
                lastError = error.getClass().getSimpleName() + (error.getMessage() == null ? ""
                        : ": " + error.getMessage());
            }
        }

        public synchronized Snapshot snapshot() {
            return new Snapshot(runs, failures, runs == 0 ? null : lastDurationMs, runs == 0 ? null : maxDurationMs,
                    lastFinishedAt, lastFailureAt, lastError);
        }
    }

    public record Snapshot(long runs, long failures, Long lastDurationMs, Long maxDurationMs, Instant lastFinishedAt,
            Instant lastFailureAt, String lastError) {
    }

    private final Map<String, Stats> stats = new ConcurrentHashMap<>();

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof ScheduledTaskObservationContext;
    }

    @Override
    public void onStart(ScheduledTaskObservationContext context) {
        context.put(STARTED, System.nanoTime());
    }

    @Override
    public void onStop(ScheduledTaskObservationContext context) {
        Long started = context.get(STARTED);
        if (started == null) {
            return;
        }
        long durationMs = (System.nanoTime() - started) / 1_000_000;
        stats.computeIfAbsent(key(context.getMethod().getDeclaringClass().getName(), context.getMethod().getName()),
                k -> new Stats()).finished(durationMs, context.getError());
    }

    /** Liczniki zadania ({@code Klasa.metoda}, jak w opisie zadania Springa) albo {@code null} przed pierwszym wykonaniem. */
    public Snapshot of(String key) {
        Stats found = stats.get(key);
        return found == null ? null : found.snapshot();
    }

    /** Klasa bez przyrostka pośrednika ({@code $$SpringCGLIB$$0}) i metoda. */
    public static String key(String className, String method) {
        int proxy = className.indexOf("$$");
        return (proxy < 0 ? className : className.substring(0, proxy)) + "." + method;
    }
}
