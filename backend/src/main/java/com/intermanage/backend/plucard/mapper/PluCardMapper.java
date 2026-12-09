package com.intermanage.backend.plucard.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.ai.dto.AiUsageSummary;
import com.intermanage.backend.plucard.dto.PluCardResponse;
import com.intermanage.backend.plucard.entity.PluCardRequest;
import com.intermanage.backend.product.entity.Product;

@Mapper
public interface PluCardMapper {

    @Mapping(target = "id", source = "request.id")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "certain", source = "certain")
    @Mapping(target = "article", source = "request.product")
    @Mapping(target = "pluCode", source = "pluCode")
    @Mapping(target = "candidates", source = "candidates")
    @Mapping(target = "macro", source = "macro")
    @Mapping(target = "labels", source = "labels")
    @Mapping(target = "usage", source = "usage")
    @Mapping(target = "createdBy", source = "request.createdBy.displayName")
    PluCardResponse toResponse(PluCardRequest request, String status, boolean certain, String pluCode,
            List<PluCardResponse.PluCardArticle> candidates, PluCardResponse.MacroState macro,
            PluCardResponse.MacroState labels, AiUsageSummary usage);

    PluCardResponse.PluCardArticle toArticle(Product product);
}
