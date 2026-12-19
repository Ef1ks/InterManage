package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.Map;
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

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.entity.AgentPriceChange;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.repository.AgentPriceChangeRepository;
import com.intermanage.backend.agent.repository.StoreAgentFeatureRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserStoreRoleRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.entity.Store;

/**
 * Oczekujące etykiety w Mercalys mniej więcej co godzinę: sklep, który włączył funkcję
 * {@link AgentFeature#PENDING_LABELS_MACRO}, dostaje makro na preferowanym komputerze od
 * {@code app.agent.pending-labels-macro.from} do {@code .to} (czas sklepu). Komputer włączony później dostaje je od razu
 * (sprawdzenie co minutę), a potem co godzinę. Każdy sklep ma własne przesunięcie do {@value #SPREAD_MINUTES} min w obie
 * strony (start dnia i odstęp), żeby setka sklepów nie ruszała w tej samej minucie. Nie rusza w trakcie aktualizacji
 * danych ani gdy komputer jest zajęty; makro, którego nikt nie podjął (brak komputera, „Anuluj”), ponawia po
 * {@link #RETRY_AFTER}. Błąd od razu idzie powiadomieniem push do właścicieli aplikacji i osób z edycją agenta w sklepie
 * (toast w przeglądarce jest jak przy każdym makrze); po {@link #MAX_FAILURES} błędach w dniu automat czeka do jutra,
 * a udane „Wywołaj teraz” zeruje ten licznik.
 *
 * <p>Po zmianie cen (makro promocji, zmiana cen z folderu, makro promocji skopiowane do Schowka) automat rusza
 * wcześniej i także poza godzinami: po {@link #PRICE_QUIET} bez kolejnej zmiany, najpóźniej {@link #PRICE_LIMIT} od
 * pierwszej niewysłanej, żeby przy wprowadzaniu promocji co chwilę nie wysyłał po każdej. Taki przebieg liczy się jak
 * przebieg automatu, więc następny godzinowy jest godzinę po nim.
 */
@Service
public class PendingLabelsMacroService {

    private static final Logger log = LoggerFactory.getLogger(PendingLabelsMacroService.class);
    static final Duration EVERY = Duration.ofHours(1);
    static final Duration RETRY_AFTER = Duration.ofMinutes(15);
    static final Duration PRICE_QUIET = Duration.ofMinutes(10);
    static final Duration PRICE_LIMIT = Duration.ofMinutes(30);
    /** Zmiana starsza (np. wieczorem, gdy komputer był wyłączony) czeka już na automat godzinowy. */
    static final Duration PRICE_STALE = Duration.ofHours(12);
    /** Makra, po których udanym końcu ceny w Mercalys są inne; przecena drukuje oczekujące etykiety sama. */
    private static final Set<AgentMacroKind> PRICE_MACROS = Set.of(AgentMacroKind.PROMO_ENTRY,
            AgentMacroKind.PRICE_CONTROL, AgentMacroKind.PRO_IMPORT, AgentMacroKind.REGULAR_PRICE);
    static final int SPREAD_MINUTES = 5;
    static final int MAX_FAILURES = 2;
    private static final int MESSAGE_LENGTH = 300;
    private static final Set<AgentMacroStatus> NOT_TAKEN = Set.of(AgentMacroStatus.NO_COMPUTER,
            AgentMacroStatus.CANCELLED);

    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentRepository agents;
    private final StoreAgentFeatureRepository features;
    private final StoreAgentFeatureService featureSwitches;
    private final AppUserRepository users;
    private final UserStoreRoleRepository storeRoles;
    private final PushService push;
    private final AgentPriceChangeRepository priceChanges;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final LocalTime from;
    private final LocalTime to;

    public PendingLabelsMacroService(AgentMacroService macros, AgentMacroJobRepository jobs,
            StoreAgentRepository agents, StoreAgentFeatureRepository features,
            StoreAgentFeatureService featureSwitches, AppUserRepository users,
            UserStoreRoleRepository storeRoles, PushService push, AgentPriceChangeRepository priceChanges,
            TransactionTemplate transaction,
            @Value("${app.agent.pending-labels-macro.enabled:true}") boolean enabled,
            @Value("${app.agent.pending-labels-macro.from:06:00}") LocalTime from,
            @Value("${app.agent.pending-labels-macro.to:15:00}") LocalTime to) {
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.features = features;
        this.featureSwitches = featureSwitches;
        this.users = users;
        this.storeRoles = storeRoles;
        this.push = push;
        this.priceChanges = priceChanges;
        this.transaction = transaction;
        this.enabled = enabled;
        this.from = from;
        this.to = to;
    }

    @Scheduled(fixedDelayString = "${app.agent.pending-labels-macro.check-interval:PT1M}", initialDelayString = "PT3M")
    public void dispatchHourly() {
        if (!enabled) {
            return;
        }
        LocalTime now = LocalTime.now(StoreTime.ZONE);
        features.findStoreIdsSwitchedOn(AgentFeature.PENDING_LABELS_MACRO)
                .forEach(storeId -> tryDispatch(storeId, inHours(storeId, now)));
    }

    /** Godziny pracy automatu; start dnia przesunięty o 0..2×{@value #SPREAD_MINUTES} min według sklepu. */
    boolean inHours(UUID storeId, LocalTime now) {
        return !now.isBefore(from.plusMinutes(shift(storeId) + SPREAD_MINUTES)) && now.isBefore(to);
    }

    private void tryDispatch(UUID storeId, boolean hourly) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId, Instant.now(), hourly));
        } catch (ApiException e) {
            // W sklepie trwa inne makro: kolejna próba przy następnym sprawdzeniu.
            log.debug("Oczekujące etykiety w sklepie {} jeszcze nie ruszyły: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Oczekujące etykiety w sklepie {}", storeId, e);
        }
    }

    /**
     * Sklep z włączoną funkcją: makro, gdy minął odstęp od ostatniego makra z automatu i komputer może je wziąć
     * ({@code now}: chwila sprawdzenia). Trwające „Wywołaj teraz” wstrzymuje automat do swojego końca, ale odstępu nie
     * przesuwa. Zmiana cen czekająca na wysyłkę ({@link #priceRun}) uruchamia je bez względu na odstęp.
     */
    public void dispatch(UUID storeId, Instant now) {
        dispatch(storeId, now, true);
    }

    /** {@code hourly}: w godzinach automatu; poza nimi rusza tylko po zmianie cen. */
    public void dispatch(UUID storeId, Instant now, boolean hourly) {
        AgentMacroJob latest = jobs.findFirstByStoreIdAndKindOrderByCreatedAtDesc(storeId,
                AgentMacroKind.PENDING_LABELS).orElse(null);
        if (active(latest)) {
            return;
        }
        boolean hourlyDue = hourly && due(lastAutomatic(storeId), now, shift(storeId));
        Instant price = hourlyDue ? null : priceRun(storeId, latest, now);
        if (!hourlyDue && (price == null || price.isAfter(now))) {
            return;
        }
        if (agents.isUpdating(storeId) || !macros.canRun(storeId, AgentMacroKind.PENDING_LABELS)
                || pausedToday(storeId, now)) {
            return;
        }
        macros.pendingLabels(storeId, null, null);
    }

    /**
     * Zmiana cen w Mercalys (makro promocji, zmiana cen, makro promocji skopiowane do Schowka): odlicza do wysłania na
     * kasy. Tylko w sklepie z włączoną funkcją; kolejna zmiana przed wysyłką przesuwa start, ale nie dalej niż
     * {@link #PRICE_LIMIT} od pierwszej.
     */
    @Transactional
    public void priceChanged(UUID storeId, Instant at) {
        if (!enabled || !featureSwitches.isOn(storeId, AgentFeature.PENDING_LABELS_MACRO)) {
            return;
        }
        AgentMacroJob sent = lastTaken(storeId);
        AgentPriceChange change = priceChanges.findById(storeId).orElse(null);
        if (change == null) {
            priceChanges.save(new AgentPriceChange(storeId, at));
            return;
        }
        change.changed(at, !waiting(change, sent, at));
    }

    /**
     * Kiedy wysłać czekającą zmianę cen: {@link #PRICE_QUIET} po ostatniej, najpóźniej {@link #PRICE_LIMIT} po pierwszej;
     * po makrze, którego nikt nie podjął, nie wcześniej niż {@link #RETRY_AFTER} po nim. Pusty = nic nie czeka.
     */
    Instant priceRun(UUID storeId, AgentMacroJob latest, Instant now) {
        AgentPriceChange change = priceChanges.findById(storeId).orElse(null);
        if (change == null || !waiting(change, lastTaken(storeId), now)) {
            return null;
        }
        Instant quiet = change.getLastAt().plus(PRICE_QUIET);
        Instant limit = change.getFirstAt().plus(PRICE_LIMIT);
        Instant at = quiet.isBefore(limit) ? quiet : limit;
        if (latest != null && NOT_TAKEN.contains(latest.getStatus())
                && latest.getCreatedAt().plus(RETRY_AFTER).isAfter(at)) {
            at = latest.getCreatedAt().plus(RETRY_AFTER);
        }
        return at;
    }

    /** Zmiana po ostatnim makrze, które komputer podjął (z automatu albo „Wywołaj teraz”), i nie za stara. */
    private static boolean waiting(AgentPriceChange change, AgentMacroJob sent, Instant now) {
        return !change.getLastAt().isBefore(now.minus(PRICE_STALE))
                && (sent == null || change.getLastAt().isAfter(sent.getCreatedAt()));
    }

    private AgentMacroJob lastTaken(UUID storeId) {
        return jobs.findFirstByStoreIdAndKindAndStatusNotInOrderByCreatedAtDesc(storeId,
                AgentMacroKind.PENDING_LABELS, NOT_TAKEN).orElse(null);
    }

    /** Udane makro promocji albo zmiany cen: odliczanie do wydruku oczekujących etykiet i wysłania na kasy. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterPriceMacro(AgentMacroService.MacroEnded event) {
        if (!PRICE_MACROS.contains(event.kind()) || event.status() != AgentMacroStatus.DONE) {
            return;
        }
        Thread.ofVirtual().name("price-change-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> priceChanged(event.storeId(), Instant.now()));
            } catch (RuntimeException e) {
                log.warn("Zmiana cen po makrze {} w sklepie {}", event.jobId(), event.storeId(), e);
            }
        });
    }

    /** „Wywołaj teraz” z przeglądarki: makro od razu, bez zmiany harmonogramu automatu. */
    public AgentMacroApi.Job runNow(UUID storeId, UUID agentId, UUID userId) {
        if (active(jobs.findFirstByStoreIdAndKindOrderByCreatedAtDesc(storeId, AgentMacroKind.PENDING_LABELS)
                .orElse(null))) {
            throw ApiException.conflict("Etykiety i wysłanie cen na kasy już trwają");
        }
        return macros.pendingLabels(storeId, agentId, userId);
    }

    /**
     * Etykiety i ceny na kasy po założeniu artykułu, w transakcji zlecającego: makro czekające w kolejce wyśle też ten
     * artykuł, a trwające mogło już przejść etap etykiet, więc nowe czeka na jego koniec. Zwraca id makra.
     */
    public UUID runForNewArticle(UUID storeId, UUID userId) {
        return jobs.findFirstByStoreIdAndKindOrderByCreatedAtDesc(storeId, AgentMacroKind.PENDING_LABELS)
                .filter(job -> job.getStatus() == AgentMacroStatus.QUEUED).map(AgentMacroJob::getId)
                .orElseGet(() -> macros.pendingLabels(storeId, null, userId).id());
    }

    /**
     * Stan dla przypiętego wiersza w powiadomieniach: czy funkcja jest włączona, czy makro trwa i kiedy automat ruszy
     * następnym razem (może później, gdy komputer będzie zajęty).
     */
    public AgentMacroApi.PendingLabelsStatus status(UUID storeId) {
        Instant now = Instant.now();
        boolean on = featureSwitches.isOn(storeId, AgentFeature.PENDING_LABELS_MACRO);
        AgentMacroJob latest = jobs.findFirstByStoreIdAndKindOrderByCreatedAtDesc(storeId,
                AgentMacroKind.PENDING_LABELS).orElse(null);
        boolean paused = on && pausedToday(storeId, now);
        Instant next = !on || !enabled ? null : nextRun(lastAutomatic(storeId), now, shift(storeId), paused);
        Instant price = next == null || paused ? null : priceRun(storeId, latest, now);
        if (price != null && price.isBefore(next)) {
            next = price.isBefore(now) ? now : price;
        }
        return new AgentMacroApi.PendingLabelsStatus(on, active(latest), next, paused,
                latest == null ? null : latest.getStatus().name(),
                latest == null ? null : latest.getFinishedAt());
    }

    /**
     * Kiedy automat ruszy: pierwsze makro dnia na start godzin sklepu, potem odstęp od ostatniego makra z automatu
     * (jak {@link #due}); poza godzinami albo po {@link #MAX_FAILURES} błędach w dniu start następnego dnia.
     */
    Instant nextRun(AgentMacroJob last, Instant now, int shiftMinutes, boolean pausedToday) {
        LocalDate today = ZonedDateTime.ofInstant(now, StoreTime.ZONE).toLocalDate();
        LocalTime start = from.plusMinutes(shiftMinutes + SPREAD_MINUTES);
        Instant todayStart = today.atTime(start).atZone(StoreTime.ZONE).toInstant();
        Instant todayEnd = today.atTime(to).atZone(StoreTime.ZONE).toInstant();
        Instant tomorrowStart = today.plusDays(1).atTime(start).atZone(StoreTime.ZONE).toInstant();
        if (pausedToday) {
            return tomorrowStart;
        }
        Instant next = last == null || last.getCreatedAt().isBefore(startOfDay(now)) ? todayStart
                : last.getCreatedAt().plus(NOT_TAKEN.contains(last.getStatus()) ? RETRY_AFTER
                        : EVERY.plusMinutes(shiftMinutes));
        if (next.isBefore(todayStart)) {
            next = todayStart;
        }
        if (next.isBefore(now)) {
            next = now;
        }
        return next.isBefore(todayEnd) ? next : tomorrowStart;
    }

    private AgentMacroJob lastAutomatic(UUID storeId) {
        return jobs.findFirstByStoreIdAndKindAndCreatedByIsNullOrderByCreatedAtDesc(storeId,
                AgentMacroKind.PENDING_LABELS).orElse(null);
    }

    /** Błędy automatu liczą się od początku dnia albo od ostatniego udanego „Wywołaj teraz”, jeśli było później. */
    private boolean pausedToday(UUID storeId, Instant now) {
        Instant since = startOfDay(now);
        Instant manualDone = jobs.findFirstByStoreIdAndKindAndStatusAndCreatedByIsNotNullOrderByCreatedAtDesc(storeId,
                AgentMacroKind.PENDING_LABELS, AgentMacroStatus.DONE).map(AgentMacroJob::getCreatedAt).orElse(null);
        if (manualDone != null && manualDone.isAfter(since)) {
            since = manualDone;
        }
        return jobs.countByStoreIdAndKindAndStatusAndCreatedByIsNullAndCreatedAtAfter(storeId,
                AgentMacroKind.PENDING_LABELS, AgentMacroStatus.FAILED, since) >= MAX_FAILURES;
    }

    private static boolean active(AgentMacroJob job) {
        return job != null && (job.getStatus() == AgentMacroStatus.OFFERED
                || job.getStatus() == AgentMacroStatus.RUNNING || job.getStatus() == AgentMacroStatus.QUEUED);
    }

    /**
     * Czy minął odstęp od ostatniego makra z automatu: godzina ± przesunięcie sklepu; makro, którego nikt nie podjął,
     * ponawia się wcześniej. Pierwsze makro dnia (poprzednie wczoraj albo wcale) rusza od razu.
     */
    static boolean due(AgentMacroJob last, Instant now, int shiftMinutes) {
        if (last == null) {
            return true;
        }
        if (active(last)) {
            return false;
        }
        if (last.getCreatedAt().isBefore(startOfDay(now))) {
            return true;
        }
        Duration wait = NOT_TAKEN.contains(last.getStatus()) ? RETRY_AFTER : EVERY.plusMinutes(shiftMinutes);
        return !last.getCreatedAt().plus(wait).isAfter(now);
    }

    /** Stałe przesunięcie sklepu w minutach, od -{@value #SPREAD_MINUTES} do +{@value #SPREAD_MINUTES}. */
    static int shift(UUID storeId) {
        return Math.floorMod(storeId.hashCode(), 2 * SPREAD_MINUTES + 1) - SPREAD_MINUTES;
    }

    private static Instant startOfDay(Instant now) {
        LocalDate today = ZonedDateTime.ofInstant(now, StoreTime.ZONE).toLocalDate();
        return today.atStartOfDay(StoreTime.ZONE).toInstant();
    }

    /** Błąd makra: od razu powiadomienie, żeby ktoś go naprawił. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PENDING_LABELS || event.status() != AgentMacroStatus.FAILED) {
            return;
        }
        Thread.ofVirtual().name("pending-labels-failed-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> notifyFailure(event));
            } catch (RuntimeException e) {
                log.warn("Powiadomienie o błędzie makra oczekujących etykiet {}", event.jobId(), e);
            }
        });
    }

    private void notifyFailure(AgentMacroService.MacroEnded event) {
        AgentMacroJob job = jobs.findByIdAndStoreId(event.jobId(), event.storeId()).orElseThrow();
        Set<UUID> recipients = new LinkedHashSet<>(users.findActiveOwnerIds());
        storeRoles.findActiveInStore(event.storeId()).stream()
                .filter(assignment -> assignment.getRole().effectivePermissions()
                        .get(PermissionCategory.STORE_AGENT) == PermissionLevel.EDIT)
                .forEach(assignment -> recipients.add(assignment.getUser().getId()));
        Store store = job.getStore();
        String message = job.getResultMessage() == null ? "Makro zatrzymało się bez opisu."
                : job.getResultMessage().strip();
        if (message.length() > MESSAGE_LENGTH) {
            message = message.substring(0, MESSAGE_LENGTH) + "…";
        }
        push.notify(recipients, "Błąd makra oczekujących etykiet · sklep " + store.getNumber(),
                store.getName() + ": " + message + "\nTrzeba sprawdzić Mercalys i poprawić makro.", Map.of());
    }
}
