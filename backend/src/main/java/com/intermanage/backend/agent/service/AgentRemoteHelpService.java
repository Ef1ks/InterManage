package com.intermanage.backend.agent.service;

import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.component.AgentRemoteHelp;
import com.intermanage.backend.agent.dto.RemoteHelpResponse;
import com.intermanage.backend.agent.entity.StoreAgent;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.common.exception.ApiException;

/**
 * „Połącz zdalnie”: prośba do komputera sklepu o uruchomienie IntermanageDesk ({@link AgentRemoteHelp}). Połączenie
 * otwiera AnyDesk na komputerze osoby, która kliknęła, po ID z odpowiedzi; bez hasła dostępu bez nadzoru ktoś w sklepie
 * musi je jeszcze przyjąć.
 */
@Service
public class AgentRemoteHelpService {

    private static final Logger log = LoggerFactory.getLogger(AgentRemoteHelpService.class);

    private final StoreAgentRepository agents;
    private final AgentRemoteHelp remoteHelp;
    private final ApplicationEventPublisher events;

    public AgentRemoteHelpService(StoreAgentRepository agents, AgentRemoteHelp remoteHelp,
            ApplicationEventPublisher events) {
        this.agents = agents;
        this.remoteHelp = remoteHelp;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public RemoteHelpResponse start(UUID storeId, UUID agentId, String requestedBy) {
        StoreAgent agent = agents.findById(agentId)
                .filter(found -> found.getDeletedAt() == null && found.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono agenta"));
        Instant now = Instant.now();
        if (!StoreAgentService.online(agent, now)) {
            throw ApiException.conflict("Komputer „" + agent.getName() + "” jest wyłączony albo bez sieci");
        }
        AgentRemoteHelp.Info info = remoteHelp.get(agentId).orElse(null);
        if (info == null || !info.ready()) {
            throw ApiException.conflict("Na komputerze „" + agent.getName() + "” nie działa AutoJob 0.91 (albo agent "
                    + "jest starszy niż 1.16.0), więc nie uruchomi IntermanageDesk");
        }
        remoteHelp.request(agentId, now);
        events.publishEvent(new AgentMacroWaitService.RemoteHelpRequested(agentId));
        log.info("Pomoc zdalna: {} prosi komputer {} ({}) o uruchomienie IntermanageDesk", requestedBy, agent.getName(),
                agent.getMachineName());
        return new RemoteHelpResponse(info.anydeskId());
    }
}
