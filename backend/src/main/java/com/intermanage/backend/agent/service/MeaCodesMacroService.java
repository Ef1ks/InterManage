package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.basedelivery.component.MeaCodeMacro;
import com.intermanage.backend.basedelivery.dto.MeaOverview;
import com.intermanage.backend.basedelivery.service.MeaCodeService;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Kody MEA na komputerze sklepu bez „Potwierdź wpisanie”:
 * <ul>
 * <li>koniec każdego makra kodów MEA (z przeglądarki i z automatu) potwierdza kody, które makro wpisało
 * ({@link MeaCodeMacro#entered}), w imieniu osoby, która je zleciła; kod bez pliku w Mercalys zostaje na liście;</li>
 * <li>nowe kody przychodzą tylko z bonem z bazy albo gazetką, więc automat nie sprawdza sklepów co chwilę: po wgraniu
 * dokumentu ({@link MeaCodeService.NewDocument}), po końcu innego makra w sklepie (kod bez pliku mógł go już dostać)
 * i gdy komputer sklepu się włączył albo zwolnił ({@link AgentMacroService.ComputerFree}: bon przychodzi w nocy, a przy
 * jednym komputerze na koniec makra jest on jeszcze zajęty), gdy sklep ma niepotwierdzone kody i włączony {@link AgentFeature#MEA_CODES_MACRO}
 * (domyślnie włączony), zleca ich wpisanie na wolnym komputerze, bez osoby. Kod, który makro już sprawdziło
 * (udane makro albo krok skończony przed błędem, w ostatnich {@link #TRIED_WINDOW}) i nie miał pliku w Mercalys,
 * automat pomija: zostaje na liście do wpisania ręcznie (wcześniej próbował go co 3 godziny, 59 kodów w 06713
 * w nocy 17/18.12.2026). Rano automat czeka na codzienną aktualizację danych ({@link DailyDataUpdateService#due}).
 * Po zleceniu z automatu (także
 * anulowanym przy komputerze) kolejne nie wcześniej niż po {@link #RETRY_AFTER}, a po {@link #MAX_FAILURES} błędach
 * makra automat czeka do następnego dnia.</li>
 * </ul>
 */
@Service
public class MeaCodesMacroService {

    private static final Logger log = LoggerFactory.getLogger(MeaCodesMacroService.class);
    /** Tak długo wstecz automat pamięta kody sprawdzone przez makra (lista kodów do wpisania jest krótsza). */
    static final Duration TRIED_WINDOW = Duration.ofDays(60);
    static final Duration RETRY_AFTER = Duration.ofMinutes(20);
    static final int MAX_FAILURES = 2;
    /** Wolny komputer najpierw biorą makra, które na niego czekały (np. kolejny etap dostawy z bazy). */
    static final Duration AFTER_FREE = Duration.ofSeconds(5);
    /** Najwięcej kodów w jednym makrze (jak limit zlecenia z przeglądarki). */
    static final int MAX_CODES = 200;

    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentFeatureService features;
    private final MeaCodeService meaCodes;
    private final DailyDataUpdateService dailyUpdate;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    /** Nie {@code final}: testy włączają automat tylko na swój czas. */
    private volatile boolean enabled;

    public MeaCodesMacroService(AgentMacroService macros, AgentMacroJobRepository jobs, StoreAgentFeatureService features, MeaCodeService meaCodes,
            DailyDataUpdateService dailyUpdate, LiveEvents live,
            TransactionTemplate transaction, @Value("${app.agent.mea-codes-macro.enabled:true}") boolean enabled) {
        this.macros = macros;
        this.jobs = jobs;
        this.features = features;
        this.meaCodes = meaCodes;
        this.dailyUpdate = dailyUpdate;
        this.live = live;
        this.transaction = transaction;
        this.enabled = enabled;
    }

    /** Nowy bon albo gazetka: mogą mieć nowe kody. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNewDocument(MeaCodeService.NewDocument event) {
        dispatchLater(event.storeId());
    }

    /** Koniec innego makra: komputer jest wolny, a kody, które czekały (zajęty komputer, brak pliku), mogą ruszyć. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterOtherMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.MEA_CODES) {
            dispatchLater(event.storeId());
        }
    }

    /** Komputer się włączył, odblokował albo skończył makro: kody, które na niego czekały, mogą ruszyć. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onComputerFree(AgentMacroService.ComputerFree event) {
        if (enabled) {
            Thread.ofVirtual().name("mea-codes-" + event.storeId()).start(() -> {
                try {
                    Thread.sleep(AFTER_FREE);
                    tryDispatch(event.storeId());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    private void dispatchLater(UUID storeId) {
        if (enabled) {
            Thread.ofVirtual().name("mea-codes-" + storeId).start(() -> tryDispatch(storeId));
        }
    }

    /** Próba zlecenia w jednym sklepie (publiczna dla testów). */
    public void tryDispatch(UUID storeId) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId));
        } catch (ApiException e) {
            // W sklepie trwa inne makro: następna próba po jego końcu.
            log.debug("Kody MEA w sklepie {} jeszcze nie ruszyły: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Kody MEA w sklepie {}", storeId, e);
        }
    }

    private void dispatch(UUID storeId) {
        Instant now = Instant.now();
        if (!features.isOn(storeId, AgentFeature.MEA_CODES_MACRO) || jobs.existsActive(storeId, AgentMacroKind.MEA_CODES)
                || jobs.findFirstByStoreIdAndKindAndCreatedByIsNullOrderByCreatedAtDesc(storeId, AgentMacroKind.MEA_CODES)
                        .filter(last -> last.getCreatedAt().isAfter(now.minus(RETRY_AFTER)))
                        // Zlecenie, którego żaden komputer nie zobaczył (zajęty w ostatniej chwili), nie wstrzymuje.
                        .filter(last -> last.getStatus() != AgentMacroStatus.NO_COMPUTER
                                || !last.getDeclinedAgentIds().isEmpty()).isPresent()
                || jobs.countByStoreIdAndKindAndStatusAndCreatedByIsNullAndCreatedAtAfter(storeId,
                        AgentMacroKind.MEA_CODES, AgentMacroStatus.FAILED,
                        LocalDate.now(StoreTime.ZONE).atStartOfDay(StoreTime.ZONE).toInstant()) >= MAX_FAILURES) {
            return;
        }
        Set<String> tried = new HashSet<>();
        jobs.findByStoreIdAndKindAndStatusInAndCreatedAtAfter(storeId, AgentMacroKind.MEA_CODES,
                List.of(AgentMacroStatus.DONE, AgentMacroStatus.FAILED), now.minus(TRIED_WINDOW))
                .forEach(job -> tried.addAll(tried(job)));
        List<String> codes = meaCodes.overview(storeId).pending().stream().map(MeaOverview.PendingCode::code)
                .filter(MeaCodeMacro::isCode).filter(code -> !tried.contains(code)).limit(MAX_CODES).toList();
        if (codes.isEmpty() || !macros.canRun(storeId, AgentMacroKind.MEA_CODES) || dailyUpdate.due(storeId)) {
            return;
        }
        macros.meaCodes(storeId, new AgentMacroApi.MeaCodesRequest(codes, null), null);
    }

    /** Kody, które makro sprawdziło: udane wszystkie, przerwane te z kroków skończonych przed błędem. */
    private static List<String> tried(AgentMacroJob job) {
        List<String> codes = MeaCodeMacro.codes(job.getMacro());
        if (job.getStatus() == AgentMacroStatus.DONE) {
            return codes;
        }
        int done = job.getStepsDone() == null ? 0 : Math.min(job.getStepsDone(), codes.size());
        return codes.subList(0, done);
    }

    /** Koniec makra kodów MEA: wpisane kody są potwierdzone. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.MEA_CODES
                || event.status() != AgentMacroStatus.DONE && event.status() != AgentMacroStatus.FAILED) {
            return;
        }
        Thread.ofVirtual().name("mea-codes-" + event.jobId()).start(() -> {
            try {
                Integer confirmed = transaction.execute(status -> confirm(event));
                if (confirmed != null && confirmed > 0) {
                    live.publish(event.storeId(), "mea-codes", Map.of("id", event.jobId()));
                }
            } catch (RuntimeException e) {
                log.warn("Potwierdzenie kodów MEA po makrze {}", event.jobId(), e);
            }
        });
    }

    private int confirm(AgentMacroService.MacroEnded event) {
        AgentMacroJob job = jobs.findByIdAndStoreId(event.jobId(), event.storeId()).orElseThrow();
        List<String> entered = MeaCodeMacro.entered(MeaCodeMacro.codes(job.getMacro()),
                event.status() == AgentMacroStatus.DONE, job.getStepsDone(), job.getResultMessage());
        if (entered.isEmpty()) {
            return 0;
        }
        UUID by = job.getCreatedBy() == null ? null : job.getCreatedBy().getId();
        return meaCodes.confirmEntered(event.storeId(), entered, by);
    }
}
