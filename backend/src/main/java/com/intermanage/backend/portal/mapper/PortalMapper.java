package com.intermanage.backend.portal.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.portal.dto.PortalTaskResponse;
import com.intermanage.backend.portal.entity.PortalTask;

@Mapper
public interface PortalMapper {

    PortalTaskResponse toResponse(PortalTask task);
}
