package com.intermanage.backend.sales.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.sales.dto.PlacedOrderImportResponse;
import com.intermanage.backend.sales.entity.PlacedOrderImport;

@Mapper
public interface PlacedOrderMapper {

    @Mapping(target = "importedBy", source = "importedBy.displayName")
    PlacedOrderImportResponse toResponse(PlacedOrderImport orderImport);
}
