package com.intermanage.backend.sales.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.sales.dto.TurnoverCategoryResponse;
import com.intermanage.backend.sales.dto.TurnoverRuleResponse;
import com.intermanage.backend.sales.entity.TurnoverCategory;
import com.intermanage.backend.sales.entity.TurnoverRule;

@Mapper
public interface TurnoverCategoryMapper {

    TurnoverCategoryResponse toResponse(TurnoverCategory category);

    @Mapping(target = "categoryId", source = "category.id")
    TurnoverRuleResponse toResponse(TurnoverRule rule);
}
