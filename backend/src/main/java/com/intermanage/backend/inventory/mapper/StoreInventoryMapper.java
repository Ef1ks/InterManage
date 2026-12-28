package com.intermanage.backend.inventory.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.inventory.dto.InventoryDtos;
import com.intermanage.backend.inventory.entity.StoreInventory;

@Mapper
public interface StoreInventoryMapper {

    @Mapping(target = "closedBy", source = "closedBy.displayName")
    @Mapping(target = "createdBy", source = "createdBy.displayName")
    InventoryDtos.Inventory toResponse(StoreInventory inventory);
}
