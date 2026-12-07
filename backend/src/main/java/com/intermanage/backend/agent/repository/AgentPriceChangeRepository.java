package com.intermanage.backend.agent.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.agent.entity.AgentPriceChange;

public interface AgentPriceChangeRepository extends JpaRepository<AgentPriceChange, UUID> {
}
