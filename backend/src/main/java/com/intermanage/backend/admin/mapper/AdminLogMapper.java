package com.intermanage.backend.admin.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.admin.component.RequestDescriptions;
import com.intermanage.backend.admin.dto.LoginLogResponse;
import com.intermanage.backend.admin.dto.RequestLogResponse;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.RequestLogEntry;

@Mapper(uses = RequestDescriptions.class)
public interface AdminLogMapper {

    @Mapping(target = "description", source = "entry")
    RequestLogResponse toResponse(RequestLogEntry entry);

    LoginLogResponse toResponse(LoginLogEntry entry);
}
