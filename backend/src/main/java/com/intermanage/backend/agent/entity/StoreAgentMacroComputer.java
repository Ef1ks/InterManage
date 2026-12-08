package com.intermanage.backend.agent.entity;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Komputer wybrany przez sklep dla rodzaju makra (wiersz nadpisywany). Pusty {@code agentId} albo brak wiersza: komputer
 * wybiera serwer, najpierw preferowany.
 */
@Entity
@Table(name = "store_agent_macro_computers")
public class StoreAgentMacroComputer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private AgentMacroKind kind;

    @Column(name = "agent_id")
    private UUID agentId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected StoreAgentMacroComputer() {
    }

    public StoreAgentMacroComputer(UUID storeId, AgentMacroKind kind) {
        this.storeId = storeId;
        this.kind = kind;
    }

    public void update(UUID agent, AppUser by) {
        agentId = agent;
        updatedBy = by;
        updatedAt = Instant.now();
    }

    public AgentMacroKind getKind() {
        return kind;
    }

    public UUID getAgentId() {
        return agentId;
    }
}
