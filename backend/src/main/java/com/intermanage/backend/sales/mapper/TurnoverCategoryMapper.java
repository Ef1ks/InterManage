package com.intermanage.backend.sales.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.sales.dto.TurnoverCategoryResponse;
import com.intermanage.backend.sales.entity.TurnoverCategory;

@Mapper
public interface TurnoverCategoryMapper {

    TurnoverCategoryResponse toResponse(TurnoverCategory category);
}
