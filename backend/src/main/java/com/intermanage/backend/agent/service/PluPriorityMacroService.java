package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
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
import com.intermanage.backend.agent.repository.StoreAgentFeatureRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.PluPriorityMacro;
import com.intermanage.backend.plucard.dto.PluPriorityReport;
import com.intermanage.backend.plucard.dto.PluPriorityRequest;
import com.intermanage.backend.plucard.service.PluPriorityService;

/**
 * PLU na kodzie priorytetowym na komputerze sklepu: zlecone z listy albo, gdy sklep to włączył
 * ({@link AgentFeature#PLU_PRIORITY_MACRO}, domyślnie wyłączone), samo po aktualizacji danych. Automat rusza po
 * dzisiejszym raporcie kartoteki, gdy żaden komputer nie prowadzi już aktualizacji, na preferowanym komputerze, po
 * {@link #BATCH} artykułów. Partię anulowaną przy komputerze ponawia po {@link #RETRY_AFTER}, a po
 * {@link #MAX_FAILURES} błędach makra czeka do następnego dnia.
 */
@Service
public class PluPriorityMacroService {

    private static final Logger log = LoggerFactory.getLogger(PluPriorityMacroService.class);
    static final int BATCH = 30;
    static final int MAX_FAILURES = 2;
    static final Duration RETRY_AFTER = Duration.ofMinutes(20);

    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentRepository agents;
    private final StoreAgentFeatureRepository featureChoices;
    private final StoreAgentFeatureService features;
    private final PluPriorityService priorities;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    /** Sklep, w którym nikt nie podjął makra: kolejna próba nie wcześniej niż wtedy. */
    private final Map<UUID, Instant> retryAt = new ConcurrentHashMap<>();

    public PluPriorityMacroService(AgentMacroService macros, AgentMacroJobRepository jobs,
            StoreAgentRepository agents, StoreAgentFeatureRepository featureChoices,
            StoreAgentFeatureService features, PluPriorityService priorities, LiveEvents live,
            TransactionTemplate transaction, @Value("${app.agent.plu-priority-macro.enabled:true}") boolean enabled) {
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.featureChoices = featureChoices;
        this.features = features;
        this.priorities = priorities;
        this.live = live;
        this.transaction = transaction;
        this.enabled = enabled;
    }

    /** Zaznaczone artykuły z listy na komputer sklepu. */
    public AgentMacroApi.Job run(UUID storeId, PluPriorityRequest.Remote request, UUID userId) {
        return transaction.execute(status -> run(storeId,
                priorities.chosenForComputer(storeId, request.chosen()), request.agentId(), userId));
    }

    /** Wznowienie od artykułu, na którym makro stanęło: on i dalsze znów czekają na wynik (już nowego makra). */
    public AgentMacroApi.Job resume(UUID storeId, UUID jobId, UUID userId) {
        return transaction.execute(status -> {
            AgentMacroApi.Job job = macros.resume(storeId, jobId, userId);
            priorities.resumed(jobId, job.id(), userId);
            return job;
        });
    }

    private AgentMacroApi.Job run(UUID storeId, List<PluPriorityReport.Item> chosen, UUID agentId, UUID userId) {
        AgentMacroApi.Job job = macros.pluPriorities(storeId, priorities.macro(chosen), chosen.size(), agentId,
                userId);
        if (job.status().equals(AgentMacroStatus.OFFERED.name())) {
            priorities.assignToJob(storeId, chosen, job.id(), userId);
        }
        return job;
    }

    @Scheduled(fixedDelayString = "${app.agent.plu-priority-macro.check-interval:PT1M}", initialDelayString = "PT2M")
    public void dispatchAfterUpdate() {
        if (enabled) {
            featureChoices.findStoreIdsSwitchedOn(AgentFeature.PLU_PRIORITY_MACRO).forEach(this::tryDispatch);
        }
    }

    private void tryDispatch(UUID storeId) {
        try {
            transaction.executeWithoutResult(status -> dispatch(storeId));
        } catch (ApiException e) {
            // W sklepie trwa inne makro: następna próba za chwilę.
            log.debug("PLU na kodach priorytetowych w sklepie {} jeszcze nie ruszyło: {}", storeId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("PLU na kodach priorytetowych w sklepie {}", storeId, e);
        }
    }

    private void dispatch(UUID storeId) {
        Instant retry = retryAt.get(storeId);
        if ((retry != null && retry.isAfter(Instant.now()))
                || !features.isOn(storeId, AgentFeature.PLU_PRIORITY_MACRO)
                || !macros.canRun(storeId, AgentMacroKind.PLU_PRIORITY) || agents.isUpdating(storeId)
                || jobs.countByStoreIdAndKindAndStatusAndCreatedByIsNullAndCreatedAtAfter(storeId,
                        AgentMacroKind.PLU_PRIORITY, AgentMacroStatus.FAILED,
                        LocalDate.now(StoreTime.ZONE).atStartOfDay(StoreTime.ZONE).toInstant()) >= MAX_FAILURES) {
            return;
        }
        priorities.automaticItems(storeId, BATCH).ifPresent(chosen -> run(storeId, chosen, null, null));
    }

    /** Koniec makra: zlecenia artykułów dostają wynik. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PLU_PRIORITY) {
            return;
        }
        Thread.ofVirtual().name("plu-priority-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> settle(event));
                live.publish(event.storeId(), "plu-priority", Map.of("id", event.jobId()));
            } catch (RuntimeException e) {
                log.warn("Wynik makra PLU na kodach priorytetowych {}", event.jobId(), e);
            }
        });
    }

    private void settle(AgentMacroService.MacroEnded event) {
        AgentMacroJob job = jobs.findByIdAndStoreId(event.jobId(), event.storeId()).orElseThrow();
        boolean done = event.status() == AgentMacroStatus.DONE;
        boolean ran = done || event.status() == AgentMacroStatus.FAILED;
        if (!ran && job.getCreatedBy() == null) {
            retryAt.put(event.storeId(), Instant.now().plus(RETRY_AFTER));
        }
        priorities.settle(job.getId(), done,
                ran ? PluPriorityMacro.completed(job.getMacro(), job.getResultMessage()) : Set.of(),
                ran ? PluPriorityMacro.skipped(job.getResultMessage()) : Map.of());
    }
}
