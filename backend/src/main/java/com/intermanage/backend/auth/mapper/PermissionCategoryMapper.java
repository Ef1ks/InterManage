package com.intermanage.backend.auth.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.auth.dto.PermissionCategoryResponse;
import com.intermanage.backend.auth.entity.PermissionCategory;

@Mapper
public interface PermissionCategoryMapper {

    @Mapping(target = "code", source = "category")
    @Mapping(target = "label", expression = "java(category.label())")
    @Mapping(target = "description", expression = "java(category.description())")
    @Mapping(target = "group", expression = "java(category.group())")
    @Mapping(target = "groupLabel", expression = "java(category.group().label())")
    @Mapping(target = "manageable", expression = "java(category.manageable())")
    @Mapping(target = "pending", source = "pending")
    PermissionCategoryResponse toResponse(PermissionCategory category, boolean pending);
}
