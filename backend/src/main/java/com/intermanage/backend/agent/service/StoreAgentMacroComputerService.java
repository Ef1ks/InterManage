package com.intermanage.backend.agent.service;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.dto.AgentMacroComputerResponse;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.StoreAgentMacroComputer;
import com.intermanage.backend.agent.repository.StoreAgentMacroComputerRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Na którym komputerze sklep chce mieć dany rodzaj makra (Ustawienia sklepu → Agent sklepu). Wybrany komputer dostaje
 * każde makro tego rodzaju, które nie ma komputera wybranego przy zleceniu, także makra zlecane przez serwer; bez
 * wyboru komputer wybiera serwer (najpierw preferowany). Usunięty komputer przestaje się liczyć, a wyłączony
 * na jakiś czas zostaje w ustawieniach i znów dostaje swoje makra po włączeniu.
 */
@Service
public class StoreAgentMacroComputerService {

    private final StoreAgentMacroComputerRepository computers;
    private final StoreAgentRepository agents;
    private final AppUserRepository users;
    private final LiveEvents live;

    public StoreAgentMacroComputerService(StoreAgentMacroComputerRepository computers, StoreAgentRepository agents,
            AppUserRepository users, LiveEvents live) {
        this.computers = computers;
        this.agents = agents;
        this.users = users;
        this.live = live;
    }

    /** Wszystkie rodzaje makr z wybranym komputerem albo bez. */
    @Transactional(readOnly = true)
    public List<AgentMacroComputerResponse> list(UUID storeId) {
        Map<AgentMacroKind, UUID> chosen = new HashMap<>();
        computers.findByStoreId(storeId).forEach(item -> {
            if (item.getAgentId() != null && active(storeId, item.getAgentId())) {
                chosen.put(item.getKind(), item.getAgentId());
            }
        });
        return Arrays.stream(AgentMacroKind.values())
                .map(kind -> new AgentMacroComputerResponse(kind, chosen.get(kind))).toList();
    }

    /** Komputer wybrany dla rodzaju makra, o ile nie został usunięty ani wyłączony na jakiś czas. */
    @Transactional(readOnly = true)
    public Optional<UUID> chosen(UUID storeId, AgentMacroKind kind) {
        return computers.findByStoreIdAndKind(storeId, kind).map(StoreAgentMacroComputer::getAgentId)
                .filter(agentId -> active(storeId, agentId))
                .filter(agentId -> agents.findById(agentId).filter(agent -> !agent.isPaused()).isPresent());
    }

    @Transactional
    public List<AgentMacroComputerResponse> set(UUID storeId, AgentMacroKind kind, UUID agentId, UUID userId) {
        if (agentId != null && !active(storeId, agentId)) {
            throw ApiException.notFound("Nie znaleziono komputera sklepu");
        }
        StoreAgentMacroComputer value = computers.findByStoreIdAndKind(storeId, kind)
                .orElseGet(() -> new StoreAgentMacroComputer(storeId, kind));
        value.update(agentId, users.getReferenceById(userId));
        computers.saveAndFlush(value);
        live.publish(storeId, "agent", Map.of("action", "settings"));
        return list(storeId);
    }

    private boolean active(UUID storeId, UUID agentId) {
        return agents.findById(agentId)
                .filter(agent -> agent.getDeletedAt() == null && agent.getStore().getId().equals(storeId))
                .isPresent();
    }
}
