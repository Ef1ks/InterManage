package com.intermanage.backend.mea.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.mea.dto.MeaEmeaImportResponse;
import com.intermanage.backend.mea.entity.MeaEmeaImport;

@Mapper
public interface MeaEmeaImportMapper {

    @Mapping(target = "importedBy", source = "importedBy.displayName")
    MeaEmeaImportResponse toResponse(MeaEmeaImport emeaImport);
}
