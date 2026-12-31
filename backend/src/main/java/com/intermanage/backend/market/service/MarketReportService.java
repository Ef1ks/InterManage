package com.intermanage.backend.market.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.DailyDataUpdateService;
import com.intermanage.backend.agent.service.MacroFailureNotifier;
import com.intermanage.backend.agent.service.StoreAgentFeatureService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.market.component.MarketMacro;
import com.intermanage.backend.market.dto.MarketDaysRequest;
import com.intermanage.backend.market.dto.MarketStatus;
import com.intermanage.backend.market.entity.MarketAccount;
import com.intermanage.backend.market.entity.MarketReport;
import com.intermanage.backend.market.entity.MarketReportDay;
import com.intermanage.backend.market.repository.MarketAccountRepository;
import com.intermanage.backend.market.repository.MarketReportDayRepository;
import com.intermanage.backend.staff.component.ScheduleCalendar;

/**
 * Kiedy sklep pobiera raporty z programu kasowego Market (funkcja {@link AgentFeature#MARKET_REPORTS_MACRO} i zapisane
 * logowanie). Sprzedaż godzinowa za dziś idzie co godzinę w minucie sklepu ({@link StoreMinutes}), razem z cenami na
 * kasy. Poprzednie dni (sprzedaż godzinowa do końca dnia i zmiany cen na kasie) idą rano po wszystkich innych makrach:
 * po codziennej aktualizacji danych i {@link #QUIET} bez żadnego makra w sklepie. Automat pilnuje ostatnich
 * {@value #DAYS_BACK} dni, starsze zleca osoba w Imporcie danych. Dni idą paczkami, żeby komputer nie był zajęty na
 * długo, a sprzedaż godzinowa ma pierwszeństwo.
 */
@Service
public class MarketReportService {

    private static final Logger log = LoggerFactory.getLogger(MarketReportService.class);
    static final String HOURLY = "hourly";
    static final String DAYS = "days";
    public static final int DAYS_BACK = 28;
    /** Raportów w jednym makrze: raport zmian cen wczytuje się nawet kilka minut. */
    static final int BATCH = 8;
    static final Duration QUIET = Duration.ofMinutes(3);
    static final Duration RETRY_AFTER = Duration.ofMinutes(15);
    private static final int MAX_REQUEST_DAYS = 366;
    private static final Set<AgentMacroStatus> NOT_TAKEN = Set.of(AgentMacroStatus.NO_COMPUTER,
            AgentMacroStatus.CANCELLED);

    private final AgentHours hours;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentRepository agents;
    private final StoreAgentFeatureRepository features;
    private final StoreAgentFeatureService featureSwitches;
    private final DailyDataUpdateService dailyUpdates;
    private final MarketAccountRepository accounts;
    private final MarketReportDayRepository days;
    private final MarketImportService imports;
    private final StoreMinutes minutes;
    private final MacroFailureNotifier notifier;
    private final AppUserRepository users;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final LocalTime hourlyFrom;
    private final LocalTime hourlyTo;
    private final LocalTime daysFrom;

    public MarketReportService(AgentHours hours, AgentMacroService macros, AgentMacroJobRepository jobs,
            StoreAgentRepository agents,
            StoreAgentFeatureRepository features, StoreAgentFeatureService featureSwitches,
            DailyDataUpdateService dailyUpdates, MarketAccountRepository accounts, MarketReportDayRepository days,
            MarketImportService imports, StoreMinutes minutes, MacroFailureNotifier notifier, AppUserRepository users,
            TransactionTemplate transaction,
            @Value("${app.agent.market-reports.enabled:true}") boolean enabled,
            @Value("${app.agent.market-reports.hourly-from:07:00}") LocalTime hourlyFrom,
            @Value("${app.agent.market-reports.hourly-to:23:00}") LocalTime hourlyTo,
            @Value("${app.agent.market-reports.days-from:06:20}") LocalTime daysFrom) {
        this.hours = hours;
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.features = features;
        this.featureSwitches = featureSwitches;
        this.dailyUpdates = dailyUpdates;
        this.accounts = accounts;
        this.days = days;
        this.imports = imports;
        this.minutes = minutes;
        this.notifier = notifier;
        this.users = users;
        this.transaction = transaction;
        this.enabled = enabled;
        this.hourlyFrom = hourlyFrom;
        this.hourlyTo = hourlyTo;
        this.daysFrom = daysFrom;
    }

    // --- Automat ---

    @Scheduled(fixedDelayString = "${app.agent.market-reports.check-interval:PT1M}", initialDelayString = "PT3M")
    public void tick() {
        if (enabled) {
            features.findStoreIdsSwitchedOn(AgentFeature.MARKET_REPORTS_MACRO)
                    .forEach(storeId -> tryDispatch(storeId, Instant.now()));
        }
    }

    /** Próba w jednym sklepie (publiczna dla testów). */
    public void tryDispatch(UUID storeId, Instant now) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId, now));
        } catch (ApiException e) {
            log.debug("Raporty z Marketu w sklepie {} jeszcze nie ruszyły: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Raporty z Marketu w sklepie {}", storeId, e);
        }
    }

    private void dispatch(UUID storeId, Instant now) {
        ZonedDateTime local = now.atZone(StoreTime.ZONE);
        LocalDate today = local.toLocalDate();
        MarketAccount account = accounts.findById(storeId).orElse(null);
        if (account == null || account.pausedOn(today) || jobs.existsActive(storeId, AgentMacroKind.MARKET_REPORTS)) {
            return;
        }
        releaseEnded(storeId);
        List<AgentMacroJob> todays = jobs.findByStoreIdAndKindAndCreatedByIsNullAndCreatedAtAfter(storeId,
                AgentMacroKind.MARKET_REPORTS, today.atStartOfDay(StoreTime.ZONE).toInstant());
        LocalTime time = local.toLocalTime();
        if (!ScheduleCalendar.isClosed(today) && hourlyDue(latest(todays, HOURLY), now, time, minutes.of(storeId))) {
            if (macros.canRun(storeId, AgentMacroKind.MARKET_REPORTS)) {
                hourly(storeId, today, null);
            }
            return;
        }
        if (!time.isBefore(daysFrom) && time.isBefore(hourlyTo) && quiet(storeId, now)
                && retryDue(latest(todays, DAYS), now)) {
            watchLastDays(storeId, today);
            List<MarketReportDay> waiting = days.findWaiting(storeId, today, MarketReportDay.MAX_ATTEMPTS);
            if (!waiting.isEmpty() && macros.canRun(storeId, AgentMacroKind.MARKET_REPORTS)) {
                pastDays(storeId, waiting.subList(0, Math.min(BATCH, waiting.size())));
            }
        }
    }

    private boolean hourlyDue(AgentMacroJob last, Instant now, LocalTime time, int minute) {
        if (time.isBefore(hourlyFrom.plusMinutes(minute)) || !time.isBefore(hourlyTo)) {
            return false;
        }
        if (last == null) {
            return true;
        }
        return last.getCreatedAt().isBefore(StoreMinutes.last(now, minute)) && retryDue(last, now);
    }

    /** Makro, którego nikt nie podjął, wraca po {@link #RETRY_AFTER}; tak samo dni po błędzie. */
    private static boolean retryDue(AgentMacroJob last, Instant now) {
        return last == null || last.getStatus() == AgentMacroStatus.DONE
                || !last.getCreatedAt().plus(RETRY_AFTER).isAfter(now);
    }

    private static AgentMacroJob latest(List<AgentMacroJob> list, String reference) {
        return list.stream().filter(job -> reference.equals(job.getReference()))
                .max(java.util.Comparator.comparing(AgentMacroJob::getCreatedAt)).orElse(null);
    }

    /** Po wszystkich: aktualizacja danych zrobiona i od chwili nie ma w sklepie żadnego makra. */
    private boolean quiet(UUID storeId, Instant now) {
        return !agents.isUpdating(storeId) && !dailyUpdates.due(storeId) && jobs.findPending(storeId).stream()
                .allMatch(job -> hours.waitsForMorning(job.getKind(), job.getStatus(), now))
                && !jobs.anyRunningSince(storeId, now.minus(QUIET));
    }

    /** Ostatnie dni, których jeszcze nie ma na liście; święta są zamknięte. */
    private void watchLastDays(UUID storeId, LocalDate today) {
        LocalDate from = today.minusDays(DAYS_BACK);
        Set<String> known = new HashSet<>();
        days.findByStoreIdAndDayBetween(storeId, from, today).forEach(day -> known.add(day.getReport() + "/" + day.getDay()));
        List<MarketReportDay> missing = new ArrayList<>();
        from.datesUntil(today).filter(day -> !ScheduleCalendar.isClosed(day)).forEach(day -> {
            for (MarketReport report : MarketReport.values()) {
                if (!known.contains(report + "/" + day)) {
                    missing.add(new MarketReportDay(storeId, report, day, null));
                }
            }
        });
        if (!missing.isEmpty()) {
            days.saveAllAndFlush(missing);
        }
    }

    private AgentMacroApi.Job hourly(UUID storeId, LocalDate today, UUID userId) {
        return macros.marketReports(storeId, "Sprzedaż godzinowa z Marketu",
                MarketMacro.build(List.of(new MarketMacro.Item(MarketReport.HOURLY_SALES, today))), HOURLY, 1, userId);
    }

    private void pastDays(UUID storeId, List<MarketReportDay> batch) {
        AgentMacroApi.Job job = macros.marketReports(storeId, "Raporty z Marketu za poprzednie dni (" + batch.size() + ")",
                MarketMacro.build(batch.stream().map(day -> new MarketMacro.Item(day.getReport(), day.getDay())).toList()),
                DAYS, batch.size(), null);
        batch.forEach(day -> day.taken(job.id()));
    }

    // --- Koniec makra ---

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.MARKET_REPORTS) {
            return;
        }
        Thread.ofVirtual().name("market-reports-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> settle(event.storeId(), event.jobId()));
            } catch (RuntimeException e) {
                log.warn("Koniec raportów z Marketu {}", event.jobId(), e);
            }
        });
    }

    /** Dni bez danych, dni nieudane i licznik makr, które nic nie pobrały. */
    void settle(UUID storeId, UUID jobId) {
        AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId).orElseThrow();
        List<MarketMacro.Item> empty = MarketMacro.emptyItems(job.getResultCodes());
        empty.forEach(item -> imports.saveEmpty(storeId, item));
        days.findByJobId(jobId).forEach(day -> day.missed(!NOT_TAKEN.contains(job.getStatus()), job.getResultMessage()));
        MarketAccount account = accounts.findById(storeId).orElse(null);
        if (job.getStatus() == AgentMacroStatus.FAILED && account != null && job.getStartedAt() != null
                && (account.getLastImportAt() == null || account.getLastImportAt().isBefore(job.getStartedAt()))
                && account.failed(LocalDate.now(StoreTime.ZONE))) {
            notifier.notify(job.getStore(), job.getKind(), "Raporty z Marketu się nie pobierają", job.getResultMessage(),
                    "Automat czeka do jutra. Po poprawieniu zapisz logowanie do Marketu jeszcze raz albo kliknij "
                            + "„Pobierz teraz”.");
        }
    }

    /** Restart serwera między końcem makra a {@link #settle}: dni nie mogą czekać na makro, którego już nie ma. */
    private void releaseEnded(UUID storeId) {
        days.findTakenJobIds(storeId).stream()
                .filter(id -> jobs.findByIdAndStoreId(id, storeId).filter(job -> !job.getStatus().ended()).isEmpty())
                .forEach(id -> settle(storeId, id));
    }

    // --- Strona ---

    /** „Pobierz teraz”: sprzedaż godzinowa za dziś. */
    @Transactional
    public AgentMacroApi.Job runNow(UUID storeId, UUID userId) {
        if (!accounts.existsById(storeId)) {
            throw ApiException.conflict("Najpierw zapisz logowanie do Marketu w Ustawieniach sklepu");
        }
        if (jobs.findPending(storeId).stream().anyMatch(job -> job.getKind() == AgentMacroKind.MARKET_REPORTS)) {
            throw ApiException.conflict("Raporty z Marketu już się pobierają");
        }
        return hourly(storeId, LocalDate.now(StoreTime.ZONE), userId);
    }

    /** Dni z Importu danych: trafiają do kolejki automatu, także pobrane wcześniej (dane zostają do nowego pobrania). */
    @Transactional
    public MarketStatus request(UUID storeId, MarketDaysRequest request, UUID userId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        if (!accounts.existsById(storeId) || !featureSwitches.isOn(storeId, AgentFeature.MARKET_REPORTS_MACRO)) {
            throw ApiException.conflict("Najpierw włącz raporty z Marketu w Ustawieniach sklepu → Agent sklepu");
        }
        if (request.to().isBefore(request.from())) {
            throw ApiException.badRequest("Koniec okresu jest przed początkiem");
        }
        if (!request.to().isBefore(today)) {
            throw ApiException.badRequest("Wybierz dni do wczoraj, dzisiejsza sprzedaż pobiera się co godzinę");
        }
        if (request.from().plusDays(MAX_REQUEST_DAYS).isBefore(request.to())) {
            throw ApiException.badRequest("Wybierz najwyżej rok");
        }
        AppUser user = users.getReferenceById(userId);
        for (MarketReport report : Set.copyOf(request.reports())) {
            List<MarketReportDay> known = days.findByStoreIdAndReportAndDayBetween(storeId, report, request.from(),
                    request.to());
            Set<LocalDate> knownDays = new HashSet<>();
            known.forEach(day -> {
                knownDays.add(day.getDay());
                if (!day.isComplete() || request.again()) {
                    day.request(user);
                }
            });
            days.saveAll(request.from().datesUntil(request.to().plusDays(1))
                    .filter(day -> !knownDays.contains(day) && !ScheduleCalendar.isClosed(day))
                    .map(day -> new MarketReportDay(storeId, report, day, user)).toList());
        }
        days.flush();
        return status(storeId);
    }

    @Transactional(readOnly = true)
    public MarketStatus status(UUID storeId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        MarketAccount account = accounts.findById(storeId).orElse(null);
        List<MarketStatus.ReportStatus> reports = new ArrayList<>();
        for (MarketReport report : MarketReport.values()) {
            MarketReportDayRepository.Summary summary = days.summary(storeId, report, today,
                    MarketReportDay.MAX_ATTEMPTS);
            reports.add(new MarketStatus.ReportStatus(report, summary.getFirstDay(), summary.getLastDay(),
                    summary.getLastImportedAt(), summary.getWaiting(),
                    days.findFailed(storeId, report, today, MarketReportDay.MAX_ATTEMPTS).stream()
                            .map(day -> new MarketStatus.FailedDay(day.getDay(), day.getLastError())).toList()));
        }
        return new MarketStatus(account != null, account == null ? null : account.getLogin(),
                account == null ? null : account.getUpdatedAt(),
                account == null || account.getUpdatedBy() == null ? null : account.getUpdatedBy().getDisplayName(),
                featureSwitches.isOn(storeId, AgentFeature.MARKET_REPORTS_MACRO),
                account != null && account.pausedOn(today), minutes.of(storeId), MarketMacro.PLAYER_VERSION,
                MarketMacro.AGENT_VERSION, reports);
    }
}
