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
import com.intermanage.backend.agent.component.StoreMinutes;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.repository.StoreAgentFeatureRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.importguide.service.ReportMacroService;
import com.intermanage.backend.staff.component.ScheduleCalendar;

/**
 * Sprzedaż za trwający dzień z Mercalys co godzinę, w sklepach z funkcją {@link AgentFeature#SALES_TODAY_MACRO}: chwilę
 * po minucie sklepu ({@link StoreMinutes}), po cenach na kasy i raporcie z Marketu. Zawsze ustępuje innym makrom: gdy
 * coś czeka albo trwa, próbuje co minutę, a po godzinie idzie już tylko jedno, nowsze pobranie. Plik wgrywa agent jak
 * każdy raport sprzedaży ({@code SalesImportService}).
 */
@Service
public class TodaySalesMacroService {

    private static final Logger log = LoggerFactory.getLogger(TodaySalesMacroService.class);
    /** Makra z minuty sklepu zlecają się w tej samej chwili: sprzedaż czeka, aż będą w kolejce. */
    static final Duration AFTER_MINUTE = Duration.ofMinutes(2);
    static final Duration RETRY_AFTER = Duration.ofMinutes(15);
    /** Tyle błędów z rzędu jednego dnia i automat czeka do jutra. */
    static final int MAX_FAILURES = 3;

    private final AgentHours hours;
    private final AgentMacroService macros;
    private final ReportMacroService reportMacros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentFeatureRepository features;
    private final DailyDataUpdateService dailyUpdates;
    private final StoreMinutes minutes;
    private final MacroFailureNotifier notifier;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final LocalTime from;
    private final LocalTime to;

    public TodaySalesMacroService(AgentHours hours, AgentMacroService macros,
            ReportMacroService reportMacros,
            AgentMacroJobRepository jobs, StoreAgentFeatureRepository features, DailyDataUpdateService dailyUpdates,
            StoreMinutes minutes, MacroFailureNotifier notifier, TransactionTemplate transaction,
            @Value("${app.agent.sales-today.enabled:true}") boolean enabled,
            @Value("${app.agent.sales-today.from:07:00}") LocalTime from,
            @Value("${app.agent.sales-today.to:23:00}") LocalTime to) {
        this.hours = hours;
        this.macros = macros;
        this.reportMacros = reportMacros;
        this.jobs = jobs;
        this.features = features;
        this.dailyUpdates = dailyUpdates;
        this.minutes = minutes;
        this.notifier = notifier;
        this.transaction = transaction;
        this.enabled = enabled;
        this.from = from;
        this.to = to;
    }

    @Scheduled(fixedDelayString = "${app.agent.sales-today.check-interval:PT1M}", initialDelayString = "PT3M")
    public void tick() {
        if (enabled) {
            features.findStoreIdsSwitchedOn(AgentFeature.SALES_TODAY_MACRO)
                    .forEach(storeId -> tryDispatch(storeId, Instant.now()));
        }
    }

    /** Próba w jednym sklepie (publiczna dla testów). */
    public void tryDispatch(UUID storeId, Instant now) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId, now));
        } catch (ApiException e) {
            log.debug("Sprzedaż za dziś w sklepie {} jeszcze nie ruszyła: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Sprzedaż za dziś w sklepie {}", storeId, e);
        }
    }

    private void dispatch(UUID storeId, Instant now) {
        ZonedDateTime local = now.atZone(StoreTime.ZONE);
        LocalDate today = local.toLocalDate();
        LocalTime time = local.toLocalTime();
        int minute = minutes.of(storeId);
        if (ScheduleCalendar.isClosed(today) || time.isBefore(from.plusMinutes(minute).plus(AFTER_MINUTE))
                || !time.isBefore(to)) {
            return;
        }
        List<AgentMacroJob> todays = todays(storeId, today);
        if (!due(todays, now, minute) || failuresInRow(todays) >= MAX_FAILURES) {
            return;
        }
        // Rano pierwsza jest codzienna aktualizacja danych, a w ciągu dnia każde inne makro.
        if (jobs.findPending(storeId).stream().anyMatch(job -> !hours.waitsForMorning(job.getKind(),
                job.getStatus(), now))
                || dailyUpdates.due(storeId)
                || !macros.canRun(storeId, AgentMacroKind.SALES_TODAY)) {
            return;
        }
        ReportSaveMacro.TodaySales macro = reportMacros.todaySales(storeId, today);
        if (macro.problem() != null) {
            log.debug("Sprzedaż za dziś w sklepie {}: {}", storeId, macro.problem());
            return;
        }
        macros.salesToday(storeId, macro.macro(), null);
    }

    private static boolean due(List<AgentMacroJob> todays, Instant now, int minute) {
        AgentMacroJob last = todays.isEmpty() ? null : todays.getLast();
        if (last == null) {
            return true;
        }
        if (last.getStatus() == AgentMacroStatus.NO_COMPUTER || last.getStatus() == AgentMacroStatus.CANCELLED) {
            return !last.getCreatedAt().plus(RETRY_AFTER).isAfter(now);
        }
        return last.getCreatedAt().isBefore(StoreMinutes.last(now.minus(AFTER_MINUTE), minute));
    }

    /** Dzisiejsze zlecenia automatu od najstarszego. */
    private List<AgentMacroJob> todays(UUID storeId, LocalDate today) {
        return jobs.findByStoreIdAndKindAndCreatedByIsNullAndCreatedAtAfter(storeId, AgentMacroKind.SALES_TODAY,
                today.atStartOfDay(StoreTime.ZONE).toInstant()).stream()
                .sorted(Comparator.comparing(AgentMacroJob::getCreatedAt)).toList();
    }

    private static int failuresInRow(List<AgentMacroJob> todays) {
        int failures = 0;
        for (AgentMacroJob job : todays.reversed()) {
            if (job.getStatus() == AgentMacroStatus.DONE) {
                break;
            }
            if (job.getStatus() == AgentMacroStatus.FAILED) {
                failures++;
            }
        }
        return failures;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.SALES_TODAY) {
            return;
        }
        Thread.ofVirtual().name("sales-today-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> notifyWhenStopped(event.storeId(), event.jobId()));
            } catch (RuntimeException e) {
                log.warn("Koniec sprzedaży za dziś {}", event.jobId(), e);
            }
        });
    }

    private void notifyWhenStopped(UUID storeId, UUID jobId) {
        AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId).orElseThrow();
        if (job.getStatus() == AgentMacroStatus.FAILED && job.getCreatedBy() == null
                && failuresInRow(todays(storeId, LocalDate.now(StoreTime.ZONE))) == MAX_FAILURES) {
            notifier.notify(job.getStore(), job.getKind(), "Sprzedaż za dziś się nie pobiera", job.getResultMessage(),
                    "Automat czeka do jutra. Możesz spróbować wcześniej w raporcie „Sprzedaż dzisiaj”.");
        }
    }

    /** „Pobierz teraz” z raportu. */
    @Transactional
    public AgentMacroApi.Job runNow(UUID storeId, UUID userId) {
        if (jobs.findPending(storeId).stream().anyMatch(job -> job.getKind() == AgentMacroKind.SALES_TODAY)) {
            throw ApiException.conflict("Sprzedaż za dziś już się pobiera");
        }
        ReportSaveMacro.TodaySales macro = reportMacros.todaySales(storeId, LocalDate.now(StoreTime.ZONE));
        if (macro.problem() != null) {
            throw ApiException.conflict("Raport sprzedaży w Imporcie danych: " + macro.problem());
        }
        return macros.salesToday(storeId, macro.macro(), userId);
    }
}
