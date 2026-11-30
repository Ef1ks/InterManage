package com.intermanage.backend.butcher.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.butcher.dto.ButcherCardResponse;
import com.intermanage.backend.butcher.dto.ButcherCardSummary;
import com.intermanage.backend.butcher.entity.ButcherCard;
import com.intermanage.backend.butcher.entity.ButcherCardItem;
import com.intermanage.backend.butcher.entity.ButcherCardLine;

@Mapper
public interface ButcherMapper {

    @Mapping(target = "missingBatches", expression = "java(card.missingBatches())")
    @Mapping(target = "createdBy", source = "createdBy.displayName")
    @Mapping(target = "updatedBy", source = "updatedBy.displayName")
    ButcherCardResponse toResponse(ButcherCard card);

    @Mapping(target = "meatQuantity", expression = "java(line.meatQuantity())")
    @Mapping(target = "missingBatches", expression = "java(line.missingBatches())")
    ButcherCardResponse.Line toLine(ButcherCardLine line);

    @Mapping(target = "itm8", source = "product.itm8")
    @Mapping(target = "productName", source = "product.name")
    ButcherCardResponse.Item toItem(ButcherCardItem item);

    @Mapping(target = "lineCount", expression = "java(card.getLines().size())")
    @Mapping(target = "productQuantity", expression = "java(card.productQuantity())")
    @Mapping(target = "missingBatches", expression = "java(card.missingBatches())")
    @Mapping(target = "createdBy", source = "createdBy.displayName")
    ButcherCardSummary toSummary(ButcherCard card);

    List<ButcherCardSummary> toSummaries(List<ButcherCard> cards);
}
