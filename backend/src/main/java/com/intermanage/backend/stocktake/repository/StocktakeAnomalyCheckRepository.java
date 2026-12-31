package com.intermanage.backend.stocktake.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.stocktake.entity.StocktakeAnomalyCheck;

public interface StocktakeAnomalyCheckRepository extends JpaRepository<StocktakeAnomalyCheck, UUID> {

    @EntityGraph(attributePaths = "checkedBy")
    List<StocktakeAnomalyCheck> findBySourceIdAndUndoneAtIsNull(UUID sourceId);

    Optional<StocktakeAnomalyCheck> findBySourceIdAndItemKeyAndUndoneAtIsNull(UUID sourceId, String itemKey);
}
