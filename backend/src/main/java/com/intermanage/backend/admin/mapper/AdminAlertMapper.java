package com.intermanage.backend.admin.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.admin.dto.AdminAlertResponse;
import com.intermanage.backend.admin.entity.AdminAlert;

@Mapper
public interface AdminAlertMapper {

    @Mapping(target = "ruleLabel", expression = "java(alert.getRule().label())")
    AdminAlertResponse toResponse(AdminAlert alert, String resolvedByName);
}
