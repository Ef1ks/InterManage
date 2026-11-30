package com.intermanage.backend.promotion.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.promotion.dto.EndingPromotions;
import com.intermanage.backend.promotion.dto.PromotionImportResponse;
import com.intermanage.backend.promotion.entity.PromotionImport;
import com.intermanage.backend.promotion.entity.PromotionRemoval;

@Mapper
public interface PromotionMapper {

    @Mapping(target = "importedBy", source = "importedBy.displayName")
    PromotionImportResponse toResponse(PromotionImport promotionImport);

    @Mapping(target = "removedBy", source = "removedBy.displayName")
    EndingPromotions.Removal toRemoval(PromotionRemoval removal);
}
