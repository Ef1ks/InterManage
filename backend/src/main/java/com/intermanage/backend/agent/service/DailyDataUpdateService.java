package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.component.AgentHours;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.importguide.entity.ImportReportKind;

/**
 * Codzienna aktualizacja danych z Mercalys także bez restartu komputera: agent robi ją sam tylko przy starcie
 * (i przejęciu roli głównego), więc komputer włączony przez noc nie aktualizował danych wcale (06713, 18.12.2026).
 * Od {@code app.agent.daily-data-update.from} (6:15 czasu sklepu) serwer zleca makro {@code DATA_UPDATE} z raportami,
 * których sklep dziś nie wgrał ({@link AgentDataFreshnessService#missingToday}), gdy w sklepie włączona jest
 * {@link AgentFeature#DATA_UPDATE} i żaden komputer nie zaczął dziś własnej aktualizacji. Rusza o tej godzinie, po
 * końcu innego makra i gdy komputer się zwolnił; po starcie komputera czeka {@link #AFTER_FREE}, żeby pierwszeństwo
 * miała aktualizacja agenta (z oknem i ponawianiem). Do tego czasu inne automaty sklepu (kody MEA) czekają
 * ({@link #due}). Po zleceniu kolejne nie wcześniej niż po {@link #RETRY_AFTER}; po udanym albo
 * {@link #MAX_FAILURES} nieudanych automat czeka do jutra.
 */
@Service
public class DailyDataUpdateService {

    private static final Logger log = LoggerFactory.getLogger(DailyDataUpdateService.class);
    static final Duration AFTER_FREE = Duration.ofMinutes(2);
    static final Duration RETRY_AFTER = Duration.ofMinutes(20);
    static final int MAX_FAILURES = 2;
    /** Najwięcej zleceń dziennie (także niepodjętych i anulowanych przy komputerze). */
    static final int MAX_JOBS = 6;

    private final AgentHours hours;
    private final AgentDataUpdateService updates;
    private final AgentDataFreshnessService freshness;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentRepository agents;
    private final StoreAgentFeatureService features;
    private final TransactionTemplate transaction;
    /** Nie {@code final}: testy przesuwają godzinę startu. */
    private volatile LocalTime from;
    /** Nie {@code final}: testy włączają automat tylko na swój czas. */
    private volatile boolean enabled;

    public DailyDataUpdateService(AgentHours hours, AgentDataUpdateService updates, AgentDataFreshnessService freshness,
            AgentMacroService macros, AgentMacroJobRepository jobs, StoreAgentRepository agents,
            StoreAgentFeatureService features, TransactionTemplate transaction,
            @Value("${app.agent.daily-data-update.enabled:true}") boolean enabled,
            @Value("${app.agent.daily-data-update.from:06:15}") LocalTime from) {
        this.hours = hours;
        this.updates = updates;
        this.freshness = freshness;
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.features = features;
        this.transaction = transaction;
        this.enabled = enabled;
        this.from = from;
    }

    /** Godzina startu: każdy sklep z agentem. */
    @Scheduled(cron = "${app.agent.daily-data-update.cron:0 15 6 * * *}", zone = "Europe/Warsaw")
    public void atStartHour() {
        if (!enabled) {
            return;
        }
        agents.findActive().stream().map(agent -> agent.getStore().getId()).distinct().forEach(this::tryDispatch);
    }

    /** Koniec innego makra: komputer jest wolny. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterOtherMacro(AgentMacroService.MacroEnded event) {
        if (enabled && event.kind() != AgentMacroKind.DATA_UPDATE) {
            Thread.ofVirtual().name("daily-update-" + event.storeId()).start(() -> tryDispatch(event.storeId()));
        }
    }

    /** Komputer się włączył, odblokował albo skończył makro. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onComputerFree(AgentMacroService.ComputerFree event) {
        if (enabled) {
            Thread.ofVirtual().name("daily-update-" + event.storeId()).start(() -> {
                try {
                    Thread.sleep(AFTER_FREE);
                    tryDispatch(event.storeId());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    /** Próba zlecenia w jednym sklepie (publiczna dla testów). */
    public void tryDispatch(UUID storeId) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId, Instant.now()));
        } catch (ApiException e) {
            log.debug("Codzienna aktualizacja danych w sklepie {} jeszcze nie ruszyła: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Codzienna aktualizacja danych w sklepie {}", storeId, e);
        }
    }

    private void dispatch(UUID storeId, Instant now) {
        List<ImportReportKind> missing = missing(storeId, now);
        if (missing.isEmpty() || jobs.existsActive(storeId, AgentMacroKind.DATA_UPDATE)
                || !macros.canRun(storeId, AgentMacroKind.DATA_UPDATE)) {
            return;
        }
        updates.daily(storeId, missing).ifPresentOrElse(
                job -> log.info("Codzienna aktualizacja danych w sklepie {}: {}", storeId, missing),
                () -> log.debug("Codzienna aktualizacja danych w sklepie {}: raporty bez ustawień makra", storeId));
    }

    /**
     * Czy sklep czeka na codzienną aktualizację z serwera (albo ją właśnie robi): automaty, które rusza wolny komputer
     * (kody MEA), czekają wtedy, żeby aktualizacja szła pierwsza. Po jej końcu dostają {@code MacroEnded}.
     */
    @Transactional(readOnly = true)
    public boolean due(UUID storeId) {
        Instant now = Instant.now();
        return enabled && (jobs.existsActive(storeId, AgentMacroKind.DATA_UPDATE) || !missing(storeId, now).isEmpty());
    }

    /** Raporty do codziennej aktualizacji teraz; pusta lista = nic do zrobienia (albo jeszcze nie pora). */
    private List<ImportReportKind> missing(UUID storeId, Instant now) {
        ZonedDateTime local = now.atZone(StoreTime.ZONE);
        LocalDate today = local.toLocalDate();
        Instant midnight = today.atStartOfDay(StoreTime.ZONE).toInstant();
        if (!enabled || !hours.allows(AgentMacroKind.DATA_UPDATE, now) || local.toLocalTime().isBefore(from)
                || !features.isOn(storeId, AgentFeature.DATA_UPDATE)
                || agents.updateStartedSince(storeId, midnight) || !hasComputer(storeId)
                || !attemptsLeft(storeId, midnight, now)) {
            return List.of();
        }
        return freshness.missingToday(storeId, now);
    }

    private boolean hasComputer(UUID storeId) {
        return agents.findByStore(storeId).stream().anyMatch(agent -> agent.getDeletedAt() == null
                && !agent.isPaused());
    }

    /** Dzisiejsze zlecenia automatu: po udanym koniec, po błędach i za częstych próbach przerwa. */
    private boolean attemptsLeft(UUID storeId, Instant midnight, Instant now) {
        List<AgentMacroJob> today = jobs.findByStoreIdAndKindAndCreatedByIsNullAndCreatedAtAfter(storeId,
                AgentMacroKind.DATA_UPDATE, midnight).stream()
                // Same multikody po dopięciu kodów to nie codzienna aktualizacja.
                .filter(job -> !AgentMacroService.PRODUCT_CODES_REFERENCE.equals(job.getReference())).toList();
        if (today.size() >= MAX_JOBS || today.stream().anyMatch(job -> job.getStatus() == AgentMacroStatus.DONE)
                || today.stream().filter(job -> job.getStatus() == AgentMacroStatus.FAILED).count() >= MAX_FAILURES) {
            return false;
        }
        return today.stream().max(Comparator.comparing(AgentMacroJob::getCreatedAt))
                // Zlecenie, którego żaden komputer nie zobaczył (zajęty w ostatniej chwili), nie wstrzymuje.
                .filter(last -> last.getStatus() != AgentMacroStatus.NO_COMPUTER
                        || !last.getDeclinedAgentIds().isEmpty())
                .filter(last -> last.getCreatedAt().isAfter(now.minus(RETRY_AFTER))).isEmpty();
    }
}
