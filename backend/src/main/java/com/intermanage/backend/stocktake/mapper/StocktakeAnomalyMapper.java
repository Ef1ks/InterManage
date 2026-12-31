package com.intermanage.backend.stocktake.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.stocktake.dto.AnomalyDtos;
import com.intermanage.backend.stocktake.entity.StocktakeAnomalyCheck;
import com.intermanage.backend.stocktake.entity.StocktakeAnomalyReport;

@Mapper
public interface StocktakeAnomalyMapper {

    @Mapping(target = "createdBy", source = "report.createdBy.displayName")
    AnomalyDtos.Latest toLatest(StocktakeAnomalyReport report, boolean outdated);

    @Mapping(target = "key", source = "itemKey")
    @Mapping(target = "checkedBy", source = "checkedBy.displayName")
    AnomalyDtos.Check toCheck(StocktakeAnomalyCheck check);
}
