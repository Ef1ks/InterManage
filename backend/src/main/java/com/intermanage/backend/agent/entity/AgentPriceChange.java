package com.intermanage.backend.agent.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Zmiany cen w Mercalys czekające na oczekujące etykiety i wysłanie na kasy: pierwsza od ostatniej wysyłki i ostatnia.
 * Jeden wiersz na sklep, nadpisywany.
 */
@Entity
@Table(name = "agent_price_changes")
public class AgentPriceChange {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "first_at", nullable = false)
    private Instant firstAt;

    @Column(name = "last_at", nullable = false)
    private Instant lastAt;

    protected AgentPriceChange() {
    }

    public AgentPriceChange(UUID storeId, Instant at) {
        this.storeId = storeId;
        this.firstAt = at;
        this.lastAt = at;
    }

    /** Kolejna zmiana; {@code fresh}: poprzednie już wysłane, więc odliczanie limitu zaczyna się od tej. */
    public void changed(Instant at, boolean fresh) {
        if (fresh) {
            firstAt = at;
        }
        lastAt = at;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public Instant getFirstAt() {
        return firstAt;
    }

    public Instant getLastAt() {
        return lastAt;
    }
}
