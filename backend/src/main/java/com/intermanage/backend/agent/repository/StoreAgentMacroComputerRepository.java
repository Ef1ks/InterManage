package com.intermanage.backend.agent.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.StoreAgentMacroComputer;

public interface StoreAgentMacroComputerRepository extends JpaRepository<StoreAgentMacroComputer, UUID> {

    List<StoreAgentMacroComputer> findByStoreId(UUID storeId);

    Optional<StoreAgentMacroComputer> findByStoreIdAndKind(UUID storeId, AgentMacroKind kind);
}
