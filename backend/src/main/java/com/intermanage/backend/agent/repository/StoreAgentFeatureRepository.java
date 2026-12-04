package com.intermanage.backend.agent.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.StoreAgentFeature;

public interface StoreAgentFeatureRepository extends JpaRepository<StoreAgentFeature, UUID> {

    List<StoreAgentFeature> findByStoreId(UUID storeId);

    Optional<StoreAgentFeature> findByStoreIdAndFeature(UUID storeId, AgentFeature feature);

    /** Sklepy, które same włączyły funkcję (dla funkcji wyłączonych bez zapisanego wyboru). */
    @Query("select f.storeId from StoreAgentFeature f where f.feature = :feature and f.enabled = true")
    List<UUID> findStoreIdsSwitchedOn(AgentFeature feature);
}
