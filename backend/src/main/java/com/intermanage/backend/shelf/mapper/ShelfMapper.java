package com.intermanage.backend.shelf.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.entity.AisleSegment;
import com.intermanage.backend.shelf.entity.AlertRule;
import com.intermanage.backend.shelf.entity.MapElement;
import com.intermanage.backend.shelf.entity.ShelfRound;
import com.intermanage.backend.shelf.repository.BatchMovementRepository.MovementRow;
import com.intermanage.backend.shelf.repository.ShelfProductRepository.ShelfItemRow;

@Mapper
public interface ShelfMapper {

    @Mapping(target = "id", source = "element.id")
    @Mapping(target = "shelves", source = "shelves")
    ShelfDtos.ElementResponse toElement(MapElement element, List<ShelfDtos.ShelfSummary> shelves);

    ShelfDtos.SegmentDto toSegment(AisleSegment segment);

    @Mapping(target = "id", source = "rule.id")
    @Mapping(target = "name", source = "name")
    ShelfDtos.AlertRuleResponse toRule(AlertRule rule, String name);

    ShelfDtos.Movement toMovement(MovementRow row);

    @Mapping(target = "openBatches", expression = "java(row.getOpenBatches() == null ? 0 : row.getOpenBatches())")
    @Mapping(target = "risk", ignore = true)
    ShelfDtos.ShelfItem toShelfItem(ShelfItemRow row);

    @Mapping(target = "id", source = "round.id")
    @Mapping(target = "collectorId", source = "round.collectorId")
    @Mapping(target = "name", source = "round.name")
    @Mapping(target = "createdAt", source = "round.createdAt")
    @Mapping(target = "downloadedAt", source = "round.downloadedAt")
    @Mapping(target = "finishedAt", source = "round.finishedAt")
    @Mapping(target = "cancelledAt", source = "round.cancelledAt")
    @Mapping(target = "collectorName", source = "collectorName")
    @Mapping(target = "parts", source = "partLabels")
    @Mapping(target = "createdBy", source = "createdByName")
    ShelfDtos.RoundResponse toRound(ShelfRound round, String collectorName, List<String> partLabels,
            String createdByName);
}
