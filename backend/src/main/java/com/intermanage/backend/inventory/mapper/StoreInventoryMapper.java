package com.intermanage.backend.inventory.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.inventory.component.InventoryComparison;
import com.intermanage.backend.inventory.dto.InventoryDtos;
import com.intermanage.backend.inventory.entity.InventoryCorrection;
import com.intermanage.backend.inventory.entity.StoreInventory;

@Mapper
public interface StoreInventoryMapper {

    @Mapping(target = "closedBy", source = "closedBy.displayName")
    @Mapping(target = "createdBy", source = "createdBy.displayName")
    @Mapping(target = "stockFrozenAt", source = "snapshot.reportAt")
    InventoryDtos.Inventory toResponse(StoreInventory inventory);

    InventoryDtos.Article toArticle(InventoryComparison.Row row, List<InventoryDtos.Part> parts,
            List<InventoryDtos.Correction> corrections);

    @Mapping(target = "before", source = "quantityBefore")
    @Mapping(target = "after", source = "quantityAfter")
    @Mapping(target = "createdBy", source = "createdBy.displayName")
    InventoryDtos.Correction toCorrection(InventoryCorrection correction);
}
