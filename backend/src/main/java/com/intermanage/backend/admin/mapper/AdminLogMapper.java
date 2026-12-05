package com.intermanage.backend.admin.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.admin.dto.LoginLogResponse;
import com.intermanage.backend.admin.dto.RequestLogResponse;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.RequestLogEntry;

@Mapper
public interface AdminLogMapper {

    RequestLogResponse toResponse(RequestLogEntry entry);

    LoginLogResponse toResponse(LoginLogEntry entry);
}
