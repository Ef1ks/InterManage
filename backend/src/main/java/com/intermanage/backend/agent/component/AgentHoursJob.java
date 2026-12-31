package com.intermanage.backend.agent.component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.entity.StoreAgent;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.common.component.LiveEvents;

/**
 * Początek i koniec godzin pracy agentów ({@link AgentHours}): otwarte strony dowiadują się, czy pliki zapisuje agent
 * czy przeglądarka, a rano ruszają automaty, które czekają na wolny komputer (włączony całą noc sam by ich nie obudził).
 */
@Component
public class AgentHoursJob {

    private final AgentHours hours;
    private final StoreAgentRepository agents;
    private final LiveEvents live;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    private Boolean open;

    public AgentHoursJob(AgentHours hours, StoreAgentRepository agents, LiveEvents live,
            ApplicationEventPublisher events, TransactionTemplate transaction) {
        this.hours = hours;
        this.agents = agents;
        this.live = live;
        this.events = events;
        this.transaction = transaction;
    }

    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT1M")
    public void tick() {
        boolean now = hours.open(Instant.now());
        Boolean before = open;
        open = now;
        if (before == null || before == now) {
            return;
        }
        transaction.executeWithoutResult(status -> agents.findAll().stream()
                .filter(agent -> agent.getDeletedAt() == null).map(StoreAgent::getStore)
                .map(store -> store.getId()).distinct().forEach(storeId -> changed(storeId, now)));
    }

    private void changed(UUID storeId, boolean opened) {
        live.publish(storeId, "agent", Map.of("action", "settings"));
        if (opened) {
            events.publishEvent(new AgentMacroService.ComputerFree(storeId));
        }
    }
}
