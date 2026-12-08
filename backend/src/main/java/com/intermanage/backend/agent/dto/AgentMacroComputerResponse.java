package com.intermanage.backend.agent.dto;

import java.util.UUID;

import com.intermanage.backend.agent.entity.AgentMacroKind;

/** Rodzaj makra i komputer wybrany dla niego w sklepie ({@code agentId} pusty: wybiera serwer, najpierw preferowany). */
public record AgentMacroComputerResponse(AgentMacroKind kind, UUID agentId) {
}
